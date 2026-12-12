package com.mynovo.mynovo1;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ImageView;

/** ควบคุม D-pad (W/A/S/D) โดยแปลงเป็นการแตะ+ลากผ่าน TouchSimulator (pointer id = 1) */
public class DPadController {

    public interface Host {
        int getDpadSize();
        boolean isDestroyed();
    }

    // ===== ค่าที่ปรับได้จากหน้าตั้งค่าปุ่มเดิน =====
    public static volatile boolean flashTap = false; // กดทิศตรงข้าม: ปุ่มที่กดล่าสุดชนะ
    public static volatile int radiusPct = 38;       // รัศมีลาก เป็น % ของขนาด D-pad
    public static volatile int rampMs = 15;          // เวลาลากจากกลางไปขอบ (ms) ยิ่งน้อยยิ่งเร็ว

    public static void load(Context c) {
        SharedPreferences p = c.getSharedPreferences("MynovoCore", Context.MODE_PRIVATE);
        flashTap = p.getBoolean("dpad_flash_tap", false);
        radiusPct = Math.max(10, Math.min(80, p.getInt("dpad_radius_pct", 38)));
        rampMs = Math.max(1, Math.min(300, p.getInt("dpad_ramp_ms", 15)));
    }

    public static void save(Context c) {
        c.getSharedPreferences("MynovoCore", Context.MODE_PRIVATE).edit()
                .putBoolean("dpad_flash_tap", flashTap)
                .putInt("dpad_radius_pct", radiusPct)
                .putInt("dpad_ramp_ms", rampMs)
                .apply();
    }

    private static final int POINTER_ID = 1;
    private static final int MIN_RADIUS_PX = 14;
    private static final long MIN_HOLD_MS = 40L;
    private static final long RAMP_STEP_MS = 8L;

    private final View containerView;
    private final Handler handler;
    private final Host host;

    private boolean isW, isA, isS, isD;
    private int lastH, lastV; // ปุ่มที่กดล่าสุดของแต่ละแกน
    private boolean isTouching = false;
    private long dpadToken = 0;
    private int lastTx, lastTy;
    private int generation = 0;
    private long downTime = 0;

    // การลากจากกลางไปขอบ (ramp)
    private int rampToken = 0;
    private boolean rampActive = false;

    public DPadController(View containerView, Handler handler, Host host) {
        this.containerView = containerView;
        this.handler = handler;
        this.host = host;
        try { load(containerView.getContext()); } catch (Exception ignored) {}
    }

    private void setActiveVisual(boolean active) {
        View img = containerView.findViewWithTag("DPAD_IMG");
        if (!(img instanceof ImageView)) return;
        if (active) ((ImageView) img).setColorFilter(0x66FFFF00, android.graphics.PorterDuff.Mode.SRC_ATOP);
        else ((ImageView) img).clearColorFilter();
    }

    private int[] getCenterAndRadius() {
        View target = containerView;
        View img = containerView.findViewWithTag("DPAD_IMG");
        if (img != null && img.getWidth() > 0 && img.getHeight() > 0) target = img;
        int[] loc = new int[2];
        target.getLocationOnScreen(loc);
        int radius = Math.max(MIN_RADIUS_PX, host.getDpadSize() * radiusPct / 100);
        return new int[]{loc[0] + target.getWidth() / 2, loc[1] + target.getHeight() / 2, radius};
    }

    private void doUp(int cx, int cy) {
        if (isTouching && dpadToken != 0) {
            boolean has = lastTx != 0 || lastTy != 0;
            TouchSimulator.simulateUp(dpadToken, POINTER_ID, has ? lastTx : cx, has ? lastTy : cy);
        }
        dpadToken = 0;
        isTouching = false;
        lastTx = lastTy = 0;
    }

    public void release() {
        generation++;
        rampToken++;
        rampActive = false;
        if (isTouching) {
            int[] cr = getCenterAndRadius();
            doUp(cr[0], cr[1]);
        }
        isW = isA = isS = isD = false;
        lastH = lastV = 0;
        setActiveVisual(false);
    }

    private int axis(boolean neg, boolean pos, int last, int negKey) {
        if (neg && pos) return flashTap ? (last == negKey ? -1 : 1) : 0;
        return neg ? -1 : pos ? 1 : 0;
    }

    // ลากนิ้วจากจุดกลาง (cx,cy) ไปยังเป้าหมาย (lastTx,lastTy) ภายใน rampMs
    private void startRamp(final int cx, final int cy) {
        final int token = ++rampToken;
        rampActive = true;
        final long start = SystemClock.uptimeMillis();
        final long dur = Math.max(1, rampMs);
        final Runnable step = new Runnable() {
            @Override public void run() {
                if (host.isDestroyed() || token != rampToken) return;
                if (!isTouching || dpadToken == 0 || !TouchSimulator.isPointerDown(POINTER_ID)) {
                    rampActive = false;
                    return;
                }
                long el = SystemClock.uptimeMillis() - start;
                float f = Math.min(1f, el / (float) dur);
                int x = cx + Math.round((lastTx - cx) * f);
                int y = cy + Math.round((lastTy - cy) * f);
                TouchSimulator.simulateMove(dpadToken, POINTER_ID, x, y);
                if (f >= 1f) {
                    rampActive = false;
                    return;
                }
                handler.postDelayed(this, Math.max(1L, Math.min(RAMP_STEP_MS, dur - el)));
            }
        };
        handler.postDelayed(step, Math.max(1L, Math.min(RAMP_STEP_MS, dur)));
    }

    public void onKeyEvent(int keyCode, boolean isDown) {
        if (keyCode == KeyEvent.KEYCODE_W) isW = isDown;
        else if (keyCode == KeyEvent.KEYCODE_A) isA = isDown;
        else if (keyCode == KeyEvent.KEYCODE_S) isS = isDown;
        else if (keyCode == KeyEvent.KEYCODE_D) isD = isDown;

        if (isDown) {
            if (keyCode == KeyEvent.KEYCODE_A || keyCode == KeyEvent.KEYCODE_D) lastH = keyCode;
            else lastV = keyCode;
        }

        boolean active = isW || isA || isS || isD;
        setActiveVisual(active);

        int[] cr = getCenterAndRadius();
        final int cx = cr[0], cy = cr[1], r = cr[2];

        if (active) {
            int dx = axis(isA, isD, lastH, KeyEvent.KEYCODE_A);
            int dy = axis(isW, isS, lastV, KeyEvent.KEYCODE_W);
            double len = Math.max(1.0, Math.sqrt(dx * dx + dy * dy));
            lastTx = cx + (int) (dx / len * r);
            lastTy = cy + (int) (dy / len * r);

            if (!isTouching || dpadToken == 0 || !TouchSimulator.isPointerDown(POINTER_ID)) {
                generation++;
                dpadToken = TouchSimulator.simulateDown(POINTER_ID, cx, cy);
                isTouching = dpadToken != 0;
                downTime = SystemClock.uptimeMillis();
                if (isTouching) startRamp(cx, cy);
            } else {
                generation++; // ยกเลิกการปล่อยนิ้วที่ค้างรออยู่
                // ถ้ากำลังลากจากกลางไปขอบอยู่ ramp จะอ่านเป้าหมายใหม่เอง
                if (!rampActive) {
                    TouchSimulator.simulateMove(dpadToken, POINTER_ID, lastTx, lastTy);
                }
            }
        } else {
            generation++;
            rampToken++;
            rampActive = false;
            if (!isTouching) return;
            long elapsed = SystemClock.uptimeMillis() - downTime;
            if (elapsed < MIN_HOLD_MS && dpadToken != 0) {
                TouchSimulator.simulateMove(dpadToken, POINTER_ID, lastTx, lastTy);
                final int gen = generation;
                handler.postDelayed(() -> {
                    if (host.isDestroyed() || gen != generation) return;
                    doUp(cx, cy);
                }, MIN_HOLD_MS - elapsed);
            } else {
                doUp(cx, cy);
            }
        }
    }
}
