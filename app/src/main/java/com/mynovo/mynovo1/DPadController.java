package com.mynovo.mynovo1;

import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ImageView;

/**
 * ควบคุม D-pad (W/A/S/D) โดยแปลงเป็นการแตะ+ลากบนจอผ่าน TouchSimulator
 * ใช้ pointer logical id = 1 (ปุ่มแตะธรรมดาใช้ 0)
 *
 * รองรับโหมด Flash Tap (Snap Tap): กดปุ่มสวนทางกัน (A+D หรือ W+S)
 * ปุ่มที่กดทีหลังจะชนะทันที และเมื่อปล่อยปุ่มนั้น ถ้าปุ่มเดิมยังค้างอยู่จะกลับไปทางเดิม
 */
public class DPadController {

    /** ตัวเชื่อมกลับไปหา FloatingService (กันต้องใช้ inner class) */
    public interface Host {
        int getDpadSize();
        boolean isDestroyed();
    }

    private static final int POINTER_ID = 1;

    /**
     * ระยะลากจากกึ่งกลาง เป็นสัดส่วนของขนาด D-pad
     * ยิ่งน้อยยิ่งลากสั้น (เดิม 0.38) — ถ้าเกมไม่ยอมวิ่งเต็มสปีดให้ปรับขึ้น
     */
    private static final float DEFAULT_RADIUS_RATIO = 0.38f;

    /** ระยะลากขั้นต่ำ (px) กันเล็กจนเกมมองว่าไม่ได้ขยับ (deadzone) */
    private static final int MIN_RADIUS_PX = 14;

    /** ความไวตอนลากจากกลางไปขอบ: ยิ่งสเต็ปน้อย/หน่วงน้อย ยิ่งไว (เดิม 4 สเต็ป, 50+25*i ms) */
    private static final int DEFAULT_RAMP_STEPS = 1;
    private static final long DEFAULT_RAMP_START_MS = 5L;
    private static final long DEFAULT_RAMP_STEP_MS = 10L;

    /** บัฟเฟอร์เพิ่มจากเวลาลากทั้งหมด ก่อนยอมให้ปล่อยนิ้ว */
    private static final long HOLD_BUFFER_MS = 25L;

    private final View containerView;
    private final Handler handler;
    private final Host host;

    private boolean isW = false, isA = false, isS = false, isD = false;
    private boolean isTouching = false;
    private long dpadToken = 0;
    private int lastTx = 0, lastTy = 0;
    // กัน postDelayed ของการกดรอบเก่ามาแทรกรอบใหม่
    private int generation = 0;
    private long downTime = 0;

    // ---- Flash Tap ----
    private boolean flashTap = true;   // เปิด/ปิดโหมดได้
    private int lastH = 0;  // -1 = A, +1 = D (ปุ่มที่กดล่าสุดในแกนนอน)
    private int lastV = 0;  // -1 = W, +1 = S (ปุ่มที่กดล่าสุดในแกนตั้ง)

    public DPadController(View containerView, Handler handler, Host host) {
        this.containerView = containerView;
        this.handler = handler;
        this.host = host;
    }

    // ---- ความเร็วในการลากจากกลางไปขอบ (กำหนดได้) ----
    private int rampSteps = DEFAULT_RAMP_STEPS;
    private long rampStartMs = DEFAULT_RAMP_START_MS;
    private long rampStepMs = DEFAULT_RAMP_STEP_MS;

    /**
     * กำหนดความเร็วแบบละเอียด
     * @param steps   จำนวนสเต็ปที่ลากจากกลางไปขอบ (1 = กระโดดไปขอบเลย, มาก = ค่อย ๆ ไหล)
     * @param startMs หน่วงก่อนเริ่มลาก (ms)
     * @param stepMs  เวลาต่อสเต็ป (ms)
     */
    public void setRamp(int steps, long startMs, long stepMs) {
        rampSteps = Math.max(1, steps);
        rampStartMs = Math.max(0L, startMs);
        rampStepMs = Math.max(0L, stepMs);
    }

    /**
     * กำหนดความเร็วแบบง่าย: เวลารวมที่ใช้ลากจากกลางไปขอบ (ms)
     * 0 = ไปขอบทันที, ค่ามาก = ช้าและนุ่ม (ใช้ 4 สเต็ป)
     */
    public void setRampTotalMs(long totalMs) {
        if (totalMs <= 0) {
            setRamp(1, 0L, 0L);
        } else {
            setRamp(4, 0L, Math.max(1L, totalMs / 4));
        }
    }

    /** เวลาถือนิ้วขั้นต่ำก่อนปล่อย — กันกดสั้น ๆ แล้วปล่อยก่อนลากถึงขอบ */
    private long getMinHoldMs() {
        return rampStartMs + rampStepMs * rampSteps + HOLD_BUFFER_MS;
    }

    // ---- รัศมีที่กำหนดได้ ----
    private float radiusRatio = DEFAULT_RADIUS_RATIO; // สัดส่วนของขนาด D-pad
    private int radiusPx = 0;                          // ถ้า > 0 จะใช้ค่านี้แทนสัดส่วน

    public void setFlashTap(boolean on) {
        flashTap = on;
    }

    /** กำหนดรัศมีเป็นสัดส่วนของขนาด D-pad (0.1 – 1.0) และเลิกใช้ค่า px */
    public void setRadiusRatio(float ratio) {
        radiusRatio = Math.max(0.1f, Math.min(1.0f, ratio));
        radiusPx = 0;
    }

    /** กำหนดรัศมีเป็นพิกเซลตรง ๆ (ส่ง 0 เพื่อกลับไปใช้สัดส่วน) */
    public void setRadiusPx(int px) {
        radiusPx = Math.max(0, px);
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
        } catch (Exception ignored) {}
    }

    private int[] getCenterAndRadius() {
        // คิดกึ่งกลางจากรูป D-pad จริง (ถ้าหาไม่เจอหรือยังไม่ได้วัดขนาด ค่อยใช้ container แทน)
        View target = containerView;
        try {
            View img = containerView.findViewWithTag("DPAD_IMG");
            if (img != null && img.getWidth() > 0 && img.getHeight() > 0) {
                target = img;
            }
        } catch (Exception ignored) {}

        int[] loc = new int[2];
        target.getLocationOnScreen(loc);
        int centerX = loc[0] + (target.getWidth() / 2);
        int centerY = loc[1] + (target.getHeight() / 2);
        int base = (radiusPx > 0) ? radiusPx : (int) (host.getDpadSize() * radiusRatio);
        int radius = Math.max(MIN_RADIUS_PX, base);
        return new int[]{centerX, centerY, radius};
    }

    /** ปล่อยนิ้วที่ตำแหน่งล่าสุดที่ลากไป (ถ้าไม่มีให้ใช้กึ่งกลาง) */
    private void doUp(int cx, int cy) {
        if (isTouching && dpadToken != 0) {
            int ux = (lastTx != 0 || lastTy != 0) ? lastTx : cx;
            int uy = (lastTx != 0 || lastTy != 0) ? lastTy : cy;
            TouchSimulator.simulateUp(dpadToken, POINTER_ID, ux, uy);
        }
        dpadToken = 0;
        isTouching = false;
        lastTx = 0;
        lastTy = 0;
    }

    public void release() {
        generation++; // ยกเลิก MOVE ที่ค้างตั้งเวลาไว้
        if (isTouching) {
            int[] cr = getCenterAndRadius();
            doUp(cr[0], cr[1]);
        }
        isW = isA = isS = isD = false;
        lastH = lastV = 0;
        setActiveVisual(false);
    }

    public void onKeyEvent(int keyCode, boolean isDown) {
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

        boolean active = (isW || isA || isS || isD);
        setActiveVisual(active);
        Log.d("DPAD_DBG", "onKeyEvent key=" + keyCode + " down=" + isDown + " active=" + active + " touching=" + isTouching);

        int[] cr = getCenterAndRadius();
        final int cx = cr[0], cy = cr[1], r = cr[2];

        if (active) {
            // Flash Tap: ถ้ากดสวนทางพร้อมกัน ให้ปุ่มที่กดทีหลังชนะ (ปิดโหมด = หักล้างเป็น 0)
            int dx, dy;
            if (isA && isD) dx = flashTap ? lastH : 0;
            else dx = isD ? 1 : (isA ? -1 : 0);

            if (isW && isS) dy = flashTap ? lastV : 0;
            else dy = isS ? 1 : (isW ? -1 : 0);

            int targetX = cx;
            int targetY = cy;
            if (dx != 0 || dy != 0) {
                double length = Math.sqrt(dx * dx + dy * dy);
                targetX = cx + (int) ((dx / length) * r);
                targetY = cy + (int) ((dy / length) * r);
            }

            lastTx = targetX;
            lastTy = targetY;

            if (!isTouching || dpadToken == 0 || !TouchSimulator.isPointerDown(POINTER_ID)) {
                final int gen = ++generation;
                // แตะลงที่กลางจอยก่อน แล้วค่อยลากไปขอบ
                dpadToken = TouchSimulator.simulateDown(POINTER_ID, cx, cy);
                isTouching = dpadToken != 0;
                downTime = SystemClock.uptimeMillis();
                if (isTouching) {
                    final int steps = rampSteps;
                    for (int i = 1; i <= steps; i++) {
                        final float t = i / (float) steps;
                        final long delayMs = rampStartMs + rampStepMs * i;
                        handler.postDelayed(() -> {
                            if (host.isDestroyed() || gen != generation) return;
                            if (isTouching && TouchSimulator.isPointerDown(POINTER_ID)) {
                                // ใช้ lastTx/lastTy ล่าสุด เผื่อเปลี่ยนทิศระหว่างรอ
                                TouchSimulator.simulateMove(dpadToken, POINTER_ID,
                                        (int) (cx + (lastTx - cx) * t),
                                        (int) (cy + (lastTy - cy) * t));
                            }
                        }, delayMs);
                    }
                }
            } else {
                generation++; // ยกเลิก MOVE/UP ที่ค้างจากรอบก่อน (กรณีกดซ้ำเร็ว ๆ)
                TouchSimulator.simulateMove(dpadToken, POINTER_ID, targetX, targetY);
            }
        } else {
            generation++; // ปล่อยปุ่มแล้ว ยกเลิก MOVE ที่ค้าง
            if (isTouching) {
                long elapsed = SystemClock.uptimeMillis() - downTime;
                final long minHold = getMinHoldMs();
                if (elapsed < minHold && dpadToken != 0
                        && (lastTx != 0 || lastTy != 0)) {
                    // ยังลากไม่ถึงขอบ: กระโดดไปขอบทันที แล้วค้างไว้ให้เกมเห็นก่อนปล่อย
                    TouchSimulator.simulateMove(dpadToken, POINTER_ID, lastTx, lastTy);
                    final int gen = generation;
                    handler.postDelayed(() -> {
                        if (host.isDestroyed() || gen != generation) return;
                        doUp(cx, cy);
                    }, minHold - elapsed);
                } else {
                    doUp(cx, cy);
                }
            }
        }
    }
}
