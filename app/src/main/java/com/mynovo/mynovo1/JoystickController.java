package com.mynovo.mynovo1;

import android.os.Handler;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;

public class JoystickController {

    private static final String TAG = "JoystickController";

    public interface Host {
        int getJoystickSize();
        boolean isDestroyed();
    }

    private static final int POINTER_ID = 3;
    private static final float DEAD_ZONE_PX = 6f;

    // 0 = ส่ง MOVE ทันทีหลัง DOWN (ไวที่สุด)
    // ถ้าเกมไม่จับทิศตอนแตะแรก ลองปรับเป็น 8 หรือ 16
    private static final long DOWN_TO_MOVE_DELAY_MS = 0L;

    private final View containerView;
    private final ImageView knobView;
    private final Handler handler;
    private final Host host;

    private final int targetCx;
    private final int targetCy;
    private final int targetRadius;

    private boolean isTouching = false;
    private long joystickToken = 0;
    private int generation = 0;

    // ตำแหน่งล่าสุดที่ส่งไป ใช้กันส่ง MOVE ซ้ำที่เดิม
    private int lastX = Integer.MIN_VALUE;
    private int lastY = Integer.MIN_VALUE;

    public JoystickController(View containerView, ImageView knobView, Handler handler, Host host,
                              int targetCx, int targetCy, int targetRadius) {
        this.containerView = containerView;
        this.knobView = knobView;
        this.handler = handler;
        this.host = host;
        this.targetCx = targetCx;
        this.targetCy = targetCy;
        this.targetRadius = targetRadius;

        containerView.setOnTouchListener(this::onTouch);
    }

    private boolean onTouch(View v, MotionEvent event) {
        if (host.isDestroyed()) return false;

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                // กัน parent แย่ง touch แล้วยิง CANCEL กลางคัน
                if (v.getParent() != null) {
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                }
                handleMove(event.getX(), event.getY(), true);
                return true;

            case MotionEvent.ACTION_MOVE:
                handleMove(event.getX(), event.getY(), false);
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                release();
                return true;
        }
        return false;
    }

    private void handleMove(float touchX, float touchY, boolean isDown) {
        float baseCx = containerView.getWidth() / 2f;
        float baseCy = containerView.getHeight() / 2f;
        float maxDrag = Math.min(baseCx, baseCy);

        float dx = touchX - baseCx;
        float dy = touchY - baseCy;
        float dist = (float) Math.hypot(dx, dy);

        if (dist < DEAD_ZONE_PX) {
            dx = 0f;
            dy = 0f;
            dist = 0f;
        }

        float clampedDx = dx;
        float clampedDy = dy;
        if (dist > maxDrag && dist > 0f) {
            float scale = maxDrag / dist;
            clampedDx = dx * scale;
            clampedDy = dy * scale;
        }

        if (knobView != null) {
            knobView.setTranslationX(clampedDx);
            knobView.setTranslationY(clampedDy);
        }

        float ratio = (maxDrag > 0f) ? (targetRadius / maxDrag) : 1f;
        final int finalX = targetCx + Math.round(clampedDx * ratio);
        final int finalY = targetCy + Math.round(clampedDy * ratio);

        final int gen = ++generation;

        boolean needDown = isDown
                || !isTouching
                || joystickToken == 0
                || !TouchSimulator.isPointerDown(POINTER_ID);

        if (needDown) {
            joystickToken = TouchSimulator.simulateDown(POINTER_ID, targetCx, targetCy);
            isTouching = joystickToken != 0;
            lastX = targetCx;
            lastY = targetCy;
            if (!isTouching) return;

            if (finalX == targetCx && finalY == targetCy) return;

            if (DOWN_TO_MOVE_DELAY_MS <= 0L) {
                sendMove(finalX, finalY);
            } else {
                handler.postDelayed(() -> {
                    if (host.isDestroyed() || gen != generation) return;
                    if (isTouching && TouchSimulator.isPointerDown(POINTER_ID)) {
                        sendMove(finalX, finalY);
                    }
                }, DOWN_TO_MOVE_DELAY_MS);
            }
        } else if (finalX != lastX || finalY != lastY) {
            sendMove(finalX, finalY);
        }
    }

    private void sendMove(int x, int y) {
        lastX = x;
        lastY = y;
        TouchSimulator.simulateMove(joystickToken, POINTER_ID, x, y);
    }

    private void release() {
        generation++; // ยกเลิก MOVE ที่ค้างรออยู่
        lastX = Integer.MIN_VALUE;
        lastY = Integer.MIN_VALUE;

        if (knobView != null) {
            knobView.setTranslationX(0f);
            knobView.setTranslationY(0f);
        }

        if (!isTouching) return;

        final long token = joystickToken;
        joystickToken = 0;
        isTouching = false;

        // ปล่อยทันที ไม่หน่วง
        TouchSimulator.simulateUp(token, POINTER_ID, targetCx, targetCy);
    }

    public void releaseImmediately() {
        try {
            release();
        } catch (Exception e) {
            Log.w(TAG, "releaseImmediately failed", e);
        }
    }
}