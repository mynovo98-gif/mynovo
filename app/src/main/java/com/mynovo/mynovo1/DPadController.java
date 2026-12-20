package com.mynovo.mynovo1;

import android.os.Handler;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ImageView;

import java.util.Random;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * ควบคุม D-pad (W/A/S/D) โดยแปลงเป็นการแตะ+ลากบนจอผ่าน TouchSimulator
 * ใช้ pointer logical id = 1 (ปุ่มแตะธรรมดาใช้ 0)
 *
 * รองรับโหมด Flash Tap (Snap Tap): กดปุ่มสวนทางกัน (A+D หรือ W+S)
 * ปุ่มที่กดทีหลังจะชนะทันที และเมื่อปล่อยปุ่มนั้น ถ้าปุ่มเดิมยังค้างอยู่จะกลับไปทางเดิม
 *
 * จังหวะ/การเคลื่อนไหวทำตามโปรไฟล์ default ของ ZJX:
 *  - แตะลงใกล้กึ่งกลาง (สุ่มเล็กน้อย) แล้วลากไปขอบเป็น RAMP_STEPS สเต็ป ห่างกัน RAMP_INTERVAL_MS
 *  - เปลี่ยนทิศระหว่างค้างอยู่ = ลากต่อจากตำแหน่งนิ้วปัจจุบันไปทิศใหม่ (ไม่กระโดด)
 *  - ปล่อยแล้วกดใหม่ ต้องห่างกันอย่างน้อย REPRESS_GAP_MS
 *  - สั่งนิ้วทั้งหมดผ่านเธรดเดียว (single worker) ไม่มี race ระหว่างปุ่มกับ timer
 *
 * ต้องเรียก shutdown() ตอน service ถูกทำลาย
 */
public class DPadController {

    /** ตัวเชื่อมกลับไปหา FloatingService (กันต้องใช้ inner class) */
    public interface Host {
        int getDpadSize();
        boolean isDestroyed();
    }

    private static final String TAG = "DPAD_DBG";
    private static final boolean DEBUG = false;

    private static final int POINTER_ID = 1;

    // ---------------- ขนาด ----------------

    /** ค่าเริ่มต้นของระยะลากจากกึ่งกลาง เป็นสัดส่วนของขนาด D-pad (ปรับได้ด้วย setRadiusRatio) */
    public static final float DEFAULT_RADIUS_RATIO = 0.38f;

    /** ระยะลากขั้นต่ำ (px) กันเล็กจนเกมมองว่าไม่ได้ขยับ (deadzone) */
    private static final int MIN_RADIUS_PX = 14;

    // ---------------- จังหวะ (ค่า default ของซอต) ----------------

    /** จำนวนสเต็ปที่ลากจากกลางไปขอบ */
    private static final int RAMP_STEPS = 4;

    /** เวลาระหว่างสเต็ป (ms) ลากเต็มทางใช้ (RAMP_STEPS-1) * ค่านี้ */
    private static final long RAMP_INTERVAL_MS = 8L;

    /** ห่างจากตอนปล่อยครั้งก่อน ถึงจะแตะลงใหม่ได้ (ms) */
    private static final long REPRESS_GAP_MS = 20L;

    /** หน่วงหลังแตะลง ก่อนเริ่มลากสเต็ปแรก (ms) */
    private static final long FIRST_MOVE_DELAY_MS = 0L;

    // ---------------- สุ่มเล็กน้อยให้เหมือนมือจริง ----------------

    /** สุ่มจุดแตะลงรอบกึ่งกลาง ± px */
    private static final float START_JITTER_PX = 13f;

    /** สุ่มจุดระหว่างทาง ± px (จุดสุดท้ายตรงเป๊ะ) */
    private static final float STEP_JITTER_PX = 3f;

    /** สุ่มรัศมีปลายทาง ± px */
    private static final float RADIUS_JITTER_PX = 10f;

    /** ค่าเริ่มต้นของการสุ่มมุมปลายทาง 0..ค่านี้ องศา (เครื่องหมายสุ่ม) ปรับได้ด้วย setAngleJitterDeg */
    public static final float DEFAULT_ANGLE_JITTER_DEG = 3f;

    // ---------------- ของเดิมคุณ ----------------

    /**
     * ถ้าปล่อยปุ่มระหว่างยังลากไม่ถึงขอบ ให้ลากจนสุดก่อนแล้วค้างไว้ให้ครบ MIN_HOLD_MS ค่อยปล่อย
     * (กันกดสั้นๆ แล้วเกมไม่เห็นการขยับ) ปิดได้ถ้าอยากให้ปล่อยทันทีเหมือนซอต
     */
    private static final boolean FINISH_RAMP_ON_RELEASE = true;

    /** เวลาถือนิ้วขั้นต่ำนับจากแตะลง ก่อนปล่อย */
    private static final long MIN_HOLD_MS = (RAMP_STEPS - 1) * RAMP_INTERVAL_MS + 25L;

    // =====================================================================

    private final View containerView;
    private final Host host;
    private final Random rnd = new Random();

    /** เธรดเดียวสำหรับสั่ง TouchSimulator ทุกอย่าง */
    private final ThreadPoolExecutor worker;
    /** เพิ่มทุกครั้งที่มีคำสั่งใหม่ งานเก่าที่ค้างอยู่จะเห็นว่าโดนยกเลิก */
    private final AtomicInteger generation = new AtomicInteger(0);
    private final Object lock = new Object();

    // ---- สถานะปุ่ม (guard ด้วย this) ----
    private boolean isW, isA, isS, isD;
    private int lastH = 0;  // -1 = A, +1 = D (ปุ่มที่กดล่าสุดในแกนนอน)
    private int lastV = 0;  // -1 = W, +1 = S (ปุ่มที่กดล่าสุดในแกนตั้ง)
    private boolean visualActive = false;
    private volatile boolean flashTap = true;

    // ---- ค่าที่ปรับจากหน้าตั้งค่า (อ่านจาก worker thread จึงเป็น volatile) ----
    private volatile float radiusRatio = DEFAULT_RADIUS_RATIO;
    private volatile float angleJitterDeg = DEFAULT_ANGLE_JITTER_DEG;
    private volatile float angleOffsetDeg = 0f;

    // ---- สถานะนิ้ว (แตะเฉพาะใน worker thread) ----
    private boolean touching = false;
    private long token = 0;
    private float curX, curY;
    private long downTime = 0;
    private long lastUpTime = 0;
    private boolean execValid = false;  // ลากถึงทิศ execDx/execDy เรียบร้อยแล้ว
    private int execDx = 0, execDy = 0;

    private volatile boolean rampRunning = false;

    /**
     * พารามิเตอร์ handler คงไว้ให้ลายเซ็นเดิม (ไม่ต้องแก้ FloatingService)
     * ตอนนี้ไม่ได้ใช้แล้ว เพราะจับเวลาด้วย worker thread แทน
     */
    public DPadController(View containerView, Handler handler, Host host) {
        this.containerView = containerView;
        this.host = host;
        worker = new ThreadPoolExecutor(1, 1, 60L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<Runnable>(),
                r -> new Thread(() -> {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY);
                    r.run();
                }, "dpad-worker"));
        worker.allowCoreThreadTimeOut(true);
    }

    public void setFlashTap(boolean on) {
        flashTap = on;
    }

    /** ระยะลากจากกึ่งกลาง เป็นสัดส่วนของขนาด D-pad (0.10 - 1.50) */
    public void setRadiusRatio(float ratio) {
        radiusRatio = Math.max(0.05f, Math.min(2.0f, ratio));
    }

    /** สุ่มมุมปลายทางไม่เกินกี่องศา (0 = ไม่สุ่ม) */
    public void setAngleJitterDeg(float deg) {
        angleJitterDeg = Math.max(0f, Math.min(45f, deg));
    }

    /** หมุนทิศทั้งหมดกี่องศา (+ = ตามเข็มนาฬิกา) เช่น กด W แล้วลากเฉียงขวา */
    public void setAngleOffsetDeg(float deg) {
        angleOffsetDeg = Math.max(-90f, Math.min(90f, deg));
    }

    // =====================================================================
    //  ฝั่งรับปุ่ม (เรียกจากเธรดไหนก็ได้)
    // =====================================================================

    public void onKeyEvent(int keyCode, boolean isDown) {
        final boolean active;
        final boolean visualChanged;
        final int dx, dy;

        synchronized (this) {
            boolean wasW = isW, wasA = isA, wasS = isS, wasD = isD;

            if (keyCode == KeyEvent.KEYCODE_W) isW = isDown;
            else if (keyCode == KeyEvent.KEYCODE_A) isA = isDown;
            else if (keyCode == KeyEvent.KEYCODE_S) isS = isDown;
            else if (keyCode == KeyEvent.KEYCODE_D) isD = isDown;

            // จดปุ่มที่ "เพิ่งกดใหม่" เท่านั้น (กัน key repeat ตอนถือค้างมาตีกลับ)
            if (isW && !wasW) lastV = -1;
            if (isS && !wasS) lastV = +1;
            if (isA && !wasA) lastH = -1;
            if (isD && !wasD) lastH = +1;

            active = (isW || isA || isS || isD);

            // Flash Tap: ถ้ากดสวนทางพร้อมกัน ให้ปุ่มที่กดทีหลังชนะ (ปิดโหมด = หักล้างเป็น 0)
            int h, v;
            if (isA && isD) h = flashTap ? lastH : 0;
            else h = isD ? 1 : (isA ? -1 : 0);

            if (isW && isS) v = flashTap ? lastV : 0;
            else v = isS ? 1 : (isW ? -1 : 0);

            dx = h;
            dy = v;

            visualChanged = (active != visualActive);
            visualActive = active;
        }

        if (visualChanged) postVisual(active);
        if (DEBUG) {
            Log.d(TAG, "key=" + keyCode + " down=" + isDown + " active=" + active
                    + " dx=" + dx + " dy=" + dy);
        }

        if (active) {
            int[] cr = getCenterAndRadius();
            submitMove(cr[0], cr[1], cr[2], dx, dy);
        } else {
            submitRelease();
        }
    }

    /** ปล่อยนิ้วทันที ไม่รอ hold (ใช้ตอนปิด/ซ่อน D-pad) */
    public void release() {
        synchronized (this) {
            isW = isA = isS = isD = false;
            lastH = lastV = 0;
            if (visualActive) {
                visualActive = false;
                postVisual(false);
            }
        }
        generation.incrementAndGet();
        wake();
        submit(() -> {
            if (touching) up();
        });
    }

    /** เรียกตอน service ถูกทำลาย */
    public void shutdown() {
        release();
        worker.shutdown();
    }

    // =====================================================================
    //  ส่งคำสั่งเข้า worker
    // =====================================================================

    private void submitMove(final int cx, final int cy, final int r, final int dx, final int dy) {
        final int gen = generation.incrementAndGet();
        wake();
        submit(() -> runMove(gen, cx, cy, r, dx, dy));
    }

    private void submitRelease() {
        final int gen;
        if (FINISH_RAMP_ON_RELEASE && rampRunning) {
            // ปล่อยให้ลากจนสุดก่อน ไม่ยกเลิกงานที่กำลังวิ่ง
            gen = generation.get();
        } else {
            gen = generation.incrementAndGet();
            wake();
        }
        submit(() -> runRelease(gen));
    }

    private void submit(Runnable r) {
        try {
            worker.execute(r);
        } catch (RejectedExecutionException ignored) {
        }
    }

    // =====================================================================
    //  งานใน worker thread
    // =====================================================================

    private void runMove(int gen, int cx, int cy, int r, int dx, int dy) {
        if (cancelled(gen) || host.isDestroyed()) return;

        // นิ้วโดนระบบ/แอปอื่นตัดไปแล้ว ให้เริ่มแตะใหม่
        if (touching && !TouchSimulator.isPointerDown(POINTER_ID)) {
            touching = false;
            token = 0;
            execValid = false;
        }

        // ทิศเดิมและลากถึงแล้ว (เช่น key repeat) ไม่ต้องทำอะไร
        if (touching && execValid && dx == execDx && dy == execDy) return;

        execValid = false;

        if (!touching) {
            // ห่างจากการปล่อยครั้งก่อนให้พอ (delayResponseTime ของซอต)
            long wait = REPRESS_GAP_MS - (SystemClock.uptimeMillis() - lastUpTime);
            if (wait > 0 && !sleepUnlessCancelled(wait, gen)) return;
            if (cancelled(gen)) return;

            float sx = cx + jitter(START_JITTER_PX);
            float sy = cy + jitter(START_JITTER_PX);
            long t = TouchSimulator.simulateDown(POINTER_ID, Math.round(sx), Math.round(sy));
            if (t == 0) return;

            token = t;
            touching = true;
            curX = sx;
            curY = sy;
            downTime = SystemClock.uptimeMillis();

            if (FIRST_MOVE_DELAY_MS > 0 && !sleepUnlessCancelled(FIRST_MOVE_DELAY_MS, gen)) return;
        }

        // ปลายทาง: มุมจากทิศที่กด (0° = ขึ้น, ตามเข็มนาฬิกา) + สุ่มมุม/รัศมีเล็กน้อย
        float tx = cx, ty = cy;
        if (dx != 0 || dy != 0) {
            double base = Math.toDegrees(Math.atan2(dx, -dy)) + angleOffsetDeg;
            double sign = rnd.nextBoolean() ? 1 : -1;
            double ang = Math.toRadians(base + sign * rnd.nextFloat() * angleJitterDeg);
            float rad = Math.max(MIN_RADIUS_PX, r + jitter(RADIUS_JITTER_PX));
            tx = cx + (float) (Math.sin(ang) * rad);
            ty = cy - (float) (Math.cos(ang) * rad);
        }

        // ลากจาก "ตำแหน่งนิ้วตอนนี้" ไปปลายทาง เป็นสเต็ปๆ
        final float sx = curX, sy = curY;
        rampRunning = true;
        try {
            for (int i = 1; i <= RAMP_STEPS; i++) {
                if (cancelled(gen) || host.isDestroyed()) return;

                float f = i / (float) RAMP_STEPS;
                float x = sx + (tx - sx) * f;
                float y = sy + (ty - sy) * f;
                if (i < RAMP_STEPS) {
                    x += jitter(STEP_JITTER_PX);
                    y += jitter(STEP_JITTER_PX);
                }
                TouchSimulator.simulateMove(token, POINTER_ID, Math.round(x), Math.round(y));
                curX = x;
                curY = y;

                if (i < RAMP_STEPS && !sleepUnlessCancelled(RAMP_INTERVAL_MS, gen)) return;
            }
            execDx = dx;
            execDy = dy;
            execValid = true;
        } finally {
            rampRunning = false;
        }
    }

    private void runRelease(int gen) {
        if (!touching || cancelled(gen)) return;

        // ค้างให้ครบเวลาขั้นต่ำก่อนปล่อย
        long wait = MIN_HOLD_MS - (SystemClock.uptimeMillis() - downTime);
        if (wait > 0 && !sleepUnlessCancelled(wait, gen)) return;
        if (cancelled(gen)) return;

        up();
    }

    /** ปล่อยนิ้วที่ตำแหน่งล่าสุดที่ลากไป */
    private void up() {
        if (touching && token != 0) {
            TouchSimulator.simulateUp(token, POINTER_ID, Math.round(curX), Math.round(curY));
        }
        token = 0;
        touching = false;
        execValid = false;
        lastUpTime = SystemClock.uptimeMillis();
    }

    // =====================================================================
    //  ตัวช่วย
    // =====================================================================

    private boolean cancelled(int gen) {
        return generation.get() != gen;
    }

    private void wake() {
        synchronized (lock) {
            lock.notifyAll();
        }
    }

    /** หลับ ms แต่ตื่นทันทีถ้ามีคำสั่งใหม่เข้ามา คืน false ถ้าโดนยกเลิก */
    private boolean sleepUnlessCancelled(long ms, int gen) {
        final long end = SystemClock.uptimeMillis() + ms;
        synchronized (lock) {
            while (!cancelled(gen)) {
                long left = end - SystemClock.uptimeMillis();
                if (left <= 0) return true;
                try {
                    lock.wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return false;
    }

    private float jitter(float amplitude) {
        return (rnd.nextFloat() * 2f - 1f) * amplitude;
    }

    private void postVisual(final boolean active) {
        containerView.post(() -> setActiveVisual(active));
    }

    private void setActiveVisual(boolean active) {
        try {
            View img = containerView.findViewWithTag("DPAD_IMG");
            if (img instanceof ImageView) {
                if (active) {
                    ((ImageView) img).setColorFilter(0x66FFFF00, android.graphics.PorterDuff.Mode.SRC_ATOP);
                } else {
                    ((ImageView) img).clearColorFilter();
                }
            }
        } catch (Exception ignored) {
        }
    }

    private int[] getCenterAndRadius() {
        // คิดกึ่งกลางจากรูป D-pad จริง (ถ้าหาไม่เจอหรือยังไม่ได้วัดขนาด ค่อยใช้ container แทน)
        View target = containerView;
        try {
            View img = containerView.findViewWithTag("DPAD_IMG");
            if (img != null && img.getWidth() > 0 && img.getHeight() > 0) {
                target = img;
            }
        } catch (Exception ignored) {
        }

        int[] loc = new int[2];
        target.getLocationOnScreen(loc);
        int centerX = loc[0] + (target.getWidth() / 2);
        int centerY = loc[1] + (target.getHeight() / 2);
        int radius = Math.max(MIN_RADIUS_PX, (int) (host.getDpadSize() * radiusRatio));
        return new int[]{centerX, centerY, radius};
    }
}