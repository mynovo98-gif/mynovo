package com.mynovo.mynovo1;

import android.os.Handler;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ImageView;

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
 *  - แตะลงที่กึ่งกลางพอดี (ไม่สุ่ม) แล้วลากไปขอบเป็น rampSteps สเต็ป ห่างกัน rampIntervalMs (ตามระดับความเร็ว)
 *  - เปลี่ยนทิศระหว่างค้างอยู่ = ลากต่อจากตำแหน่งนิ้วปัจจุบันไปทิศใหม่ (ไม่กระโดด)
 *  - ปล่อยแล้วกดใหม่ ต้องห่างกันอย่างน้อย repressGapMs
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

    // ---------------- ความเร็วปุ่มเดิน (ปรับได้จากหน้าตั้งค่าปุ่มเดิน) ----------------
    // ระดับ 1 = ช้าสุด ... 10 = เร็วสุด (แตะแล้วกระโดดไปขอบทันที)
    // แต่ละระดับกำหนด: จำนวนสเต็ปที่ลากจากกลางไปขอบ / เวลาระหว่างสเต็ป (ms) /
    //                  ห่างจากตอนปล่อยครั้งก่อนถึงแตะใหม่ได้ (ms) / เวลาค้างนิ้วขั้นต่ำเพิ่มเติม (ms)
    public static final int MIN_SPEED_LEVEL = 1;
    public static final int MAX_SPEED_LEVEL = 10;
    /** ค่าเริ่มต้นใหม่ เร็วกว่าของเดิม (เดิม = ระดับ 4) */
    public static final int DEFAULT_SPEED_LEVEL = 7;

    //                                        L1  L2  L3  L4  L5  L6  L7  L8  L9  L10
    private static final int[]  SPEED_STEPS  = {6,  5,  5,  4,  4,  3,  3,  2,  2,  1};
    private static final long[] SPEED_INTERVAL = {14, 12, 10, 8,  6,  5,  4,  4,  2,  0};
    private static final long[] SPEED_GAP    = {24, 22, 20, 20, 14, 12, 10, 8,  6,  4};
    private static final long[] SPEED_HOLD   = {25, 25, 25, 25, 20, 18, 16, 14, 12, 10};

    /** [RE-PRESS] minimum time between lifting and touching again (ms) */
    private static final long MIN_REPRESS_GAP_MS = 10L;

    /** หน่วงหลังแตะลง ก่อนเริ่มลากสเต็ปแรก (ms) */
    private static final long FIRST_MOVE_DELAY_MS = 10L;

    // ---------------- ระบบสุ่มค่า: ถูกเอาออกแล้ว ----------------
    // จุดแตะ / จุดระหว่างทาง / รัศมี / มุม ใช้ค่าตรงเป๊ะทุกครั้ง

    /** คงค่าไว้กันไฟล์อื่นอ้างถึงแล้ว compile ไม่ผ่าน (ไม่มีผลแล้ว) */
    public static final float DEFAULT_ANGLE_JITTER_DEG = 0f;

    // ---------------- ของเดิมคุณ ----------------

    /**
     * ถ้าปล่อยปุ่มระหว่างยังลากไม่ถึงขอบ ให้ลากจนสุดก่อนแล้วค้างไว้ให้ครบ minHoldMs ค่อยปล่อย
     * (กันกดสั้นๆ แล้วเกมไม่เห็นการขยับ) ปิดได้ถ้าอยากให้ปล่อยทันทีเหมือนซอต
     */
    private static final boolean FINISH_RAMP_ON_RELEASE = true;

    /**
     * [GRACE] หน่วงก่อนยกนิ้วจริงหลังปล่อยปุ่มทิศทั้งหมด (ms) เผื่อเปลี่ยนทิศ เช่น ปล่อย W แล้วกด A ห่างกันไม่กี่ ms
     * ถ้ามีทิศใหม่เข้ามาทันเวลา นิ้วเดิมจะไหลไปทิศใหม่เลย ไม่ยกนิ้ว/แตะใหม่ที่กลางวง (ตัวการเดินสะดุดตอนเปลี่ยนทิศ)
     * แลกกับหยุดเดินช้าลงเท่าค่านี้ ตั้ง 0 = เหมือนเดิม  ลอง 20-50
     */
    private static final long RELEASE_GRACE_MS = 30L;


    // =====================================================================

    private final View containerView;
    private final Host host;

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
    private volatile float angleOffsetDeg = 0f;

    // ---- จังหวะการลาก (คำนวณจากระดับความเร็ว) ----
    private volatile int speedLevel = DEFAULT_SPEED_LEVEL;
    private volatile int rampSteps = SPEED_STEPS[DEFAULT_SPEED_LEVEL - 1];
    private volatile long rampIntervalMs = SPEED_INTERVAL[DEFAULT_SPEED_LEVEL - 1];
    private volatile long repressGapMs = SPEED_GAP[DEFAULT_SPEED_LEVEL - 1];
    private volatile long minHoldMs = (SPEED_STEPS[DEFAULT_SPEED_LEVEL - 1] - 1)
            * SPEED_INTERVAL[DEFAULT_SPEED_LEVEL - 1] + SPEED_HOLD[DEFAULT_SPEED_LEVEL - 1];

    // ---- สถานะนิ้ว (แตะเฉพาะใน worker thread) ----
    private boolean touching = false;
    private long token = 0;
    private float curX, curY;
    private long downTime = 0;
    private long lastUpTime = 0;
    private boolean execValid = false;  // ลากถึงทิศ execDx/execDy เรียบร้อยแล้ว
    private int execDx = 0, execDy = 0;

    private volatile boolean rampRunning = false;

    // [DIAGONAL RELEASE] letting go of W and D a few ms apart must not turn into a single direction at the end
    private static final long DIAGONAL_RELEASE_MS = 30L;
    private volatile boolean trimPending = false;
    private int lastDx = 0, lastDy = 0; // guarded by this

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

    /** ความเร็วปุ่มเดิน 1 (ช้า) - 10 (เร็วสุด) มีผลทันทีกับการกดครั้งถัดไป */
    public void setSpeedLevel(int level) {
        int l = Math.max(MIN_SPEED_LEVEL, Math.min(MAX_SPEED_LEVEL, level));
        int i = l - 1;
        speedLevel = l;
        rampSteps = SPEED_STEPS[i];
        rampIntervalMs = SPEED_INTERVAL[i];
        repressGapMs = SPEED_GAP[i];
        minHoldMs = (SPEED_STEPS[i] - 1) * SPEED_INTERVAL[i] + SPEED_HOLD[i];
    }

    public int getSpeedLevel() {
        return speedLevel;
    }

    /** ระยะลากจากกึ่งกลาง เป็นสัดส่วนของขนาด D-pad (0.10 - 1.50) */
    public void setRadiusRatio(float ratio) {
        radiusRatio = Math.max(0.05f, Math.min(2.0f, ratio));
    }

    /** [เลิกใช้] ระบบสุ่มมุมถูกเอาออกแล้ว เก็บเมธอดไว้กันโค้ดเก่าพัง (ไม่มีผล) */
    public void setAngleJitterDeg(float deg) {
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
        final boolean trim; // one key of a diagonal was just released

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
            trim = !isDown && lastDx != 0 && lastDy != 0 && (dx == 0 || dy == 0);
            lastDx = dx;
            lastDy = dy;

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
            submitMove(cr[0], cr[1], cr[2], dx, dy, trim ? DIAGONAL_RELEASE_MS : 0L);
        } else {
            submitRelease();
        }
    }

    /** ปล่อยนิ้วทันที ไม่รอ hold (ใช้ตอนปิด/ซ่อน D-pad) */
    public void release() {
        synchronized (this) {
            isW = isA = isS = isD = false;
            lastH = lastV = 0;
            lastDx = lastDy = 0;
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

    private void submitMove(final int cx, final int cy, final int r, final int dx, final int dy,
                            final long delayMs) {
        final int gen = generation.incrementAndGet();
        trimPending = delayMs > 0;
        wake();
        submit(() -> {
            if (delayMs > 0) {
                // wait: if the other key is released too, this turn is cancelled
                if (!sleepUnlessCancelled(delayMs, gen)) return;
                trimPending = false;
            }
            runMove(gen, cx, cy, r, dx, dy);
        });
    }

    private void submitRelease() {
        final int gen;
        if (FINISH_RAMP_ON_RELEASE && rampRunning && !trimPending) {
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
        final boolean turning = touching; // finger already down = changing direction

        if (!touching) {
            // ห่างจากการปล่อยครั้งก่อนให้พอ (delayResponseTime ของซอต)
            long wait = Math.max(MIN_REPRESS_GAP_MS, repressGapMs) - (SystemClock.uptimeMillis() - lastUpTime);
            if (wait > 0 && !sleepUnlessCancelled(wait, gen)) return;
            if (cancelled(gen)) return;

            float sx = cx;
            float sy = cy;
            long t = TouchSimulator.simulateDown(POINTER_ID, Math.round(sx), Math.round(sy));
            if (t == 0) return;

            token = t;
            touching = true;
            curX = sx;
            curY = sy;
            downTime = SystemClock.uptimeMillis();
        }

        // ปลายทาง: มุมจากทิศที่กด (0° = ขึ้น, ตามเข็มนาฬิกา) + สุ่มมุม/รัศมีเล็กน้อย
        float tx = cx, ty = cy;
        if (dx != 0 || dy != 0) {
            double base = Math.toDegrees(Math.atan2(dx, -dy)) + angleOffsetDeg;
            double ang = Math.toRadians(base);
            float rad = Math.max(MIN_RADIUS_PX, r);
            tx = cx + (float) (Math.sin(ang) * rad);
            ty = cy - (float) (Math.cos(ang) * rad);
        }

        // ลากจาก "ตำแหน่งนิ้วตอนนี้" ไปปลายทาง เป็นสเต็ปๆ
        final float sx = curX, sy = curY;
        // [DIRECT TURN] sliding from one edge to another passes through other directions, so jump straight there
        final int steps = turning ? 1 : rampSteps;
        final long interval = rampIntervalMs;
        rampRunning = true;
        try {
            // [RE-PRESS] counted from touch down, so a very quick tap still moves before it is released
            long settle = FIRST_MOVE_DELAY_MS - (SystemClock.uptimeMillis() - downTime);
            if (settle > 0 && !sleepUnlessCancelled(settle, gen)) return;
            for (int i = 1; i <= steps; i++) {
                if (cancelled(gen) || host.isDestroyed()) return;

                float f = i / (float) steps;
                float x = sx + (tx - sx) * f;
                float y = sy + (ty - sy) * f;
                TouchSimulator.simulateMove(token, POINTER_ID, Math.round(x), Math.round(y));
                curX = x;
                curY = y;

                if (i < steps && interval > 0 && !sleepUnlessCancelled(interval, gen)) return;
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
        long wait = minHoldMs - (SystemClock.uptimeMillis() - downTime);
        if (wait > 0 && !sleepUnlessCancelled(wait, gen)) return;
        if (cancelled(gen)) return;

        // [GRACE] รอเผื่อมีทิศใหม่เข้ามา (ถ้ามี งานปล่อยนี้ถูกยกเลิก นิ้วไม่หลุด)
        if (RELEASE_GRACE_MS > 0 && !sleepUnlessCancelled(RELEASE_GRACE_MS, gen)) return;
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