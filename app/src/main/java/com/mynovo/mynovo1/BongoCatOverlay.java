package com.mynovo.mynovo1;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;

/**
 * Bongo Cat: อุ้งมือเลื่อนไปกดตรงปุ่มจริงบนคีย์บอร์ดที่วาดไว้ (ใช้ scancode แบบ Linux evdev
 * ซึ่งตรงกับที่ kbListener.onKey ส่งมา)
 *
 * ไฟล์ภาพใน res/drawable/ :
 *   bongo_desk.webp    ฉากโต๊ะ + คีย์บอร์ด + ทัชแพด (ภาพ 7006.webp ที่ส่งมา ใส่ไว้ใน drawable-nodpi)
 *   bongo_cat.png      ตัวแมว (ไม่มีอุ้งมือ) ขนาดเท่า desk หรือโปร่งใสรอบตัว
 *   bongo_paw_up.png   อุ้งมือยกขึ้น  (ปลายนิ้วอยู่ล่างกลางภาพ)
 *   bongo_paw_down.png อุ้งมือกดลง    (ไม่ใส่ก็ได้ จะใช้การย่อขนาดแทน)
 *
 */
public class BongoCatOverlay {

    // ====== ค่าที่วัดจาก bongo_desk (7006.webp) แล้ว ======
    // มุมของ "พื้นที่ปุ่ม" ในภาพ (สัดส่วน 0..1) คีย์บอร์ดในภาพหมุนกลับหัว 180 องศา + เอียง perspective
    // ตามลำดับ: ซ้ายบนของภาพ, ขวาบน, ขวาล่าง, ซ้ายล่าง
    private static final float[] Q_TL = {0.5032f, 0.6087f};
    private static final float[] Q_TR = {0.9019f, 0.7213f};
    private static final float[] Q_BR = {0.8480f, 0.9330f};
    private static final float[] Q_BL = {0.3850f, 0.7740f};
    // ทัชแพดในภาพ
    // มุมทัชแพดในภาพ (ซ้ายบน, ขวาบน, ขวาล่าง, ซ้ายล่าง) ใช้ bilinear
    private static final float[] PAD_TL = {0.12f, 0.50f}, PAD_TR = {0.43f, 0.61f};
    private static final float[] PAD_BR = {0.29f, 0.85f}, PAD_BL = {0.02f, 0.69f};
    private static final float MOVE_PX_PER_PAD = 1200f; // เมาส์ขยับกี่พิกเซลถึงจะข้ามทัชแพดทั้งแผ่น
    private static final long MOVE_IDLE_MS = 350;       // หยุดขยับเมาส์นานเท่านี้แล้วยกมือกลับ
    // ตำแหน่งพักของอุ้งมือ: มือซ้ายของแมวอยู่ฝั่งขวาของภาพ (แมวหันหน้าเข้าหาเรา)
    private static final float REST_LX = 0.80f, REST_RX = 0.56f, REST_Y = 0.54f;
    private static final float PAW_W_FRAC = 0.12f;  // ความกว้างอุ้งมือเทียบกับภาพ
    private static final float TIP_Y = 0.85f;       // ปลายนิ้วอยู่ที่กี่ % ของความสูงอุ้งมือ

    private static final float KB_UNITS_W = 12.5f;  // คีย์บอร์ดในภาพกว้าง 12.5 หน่วยปุ่ม
    private static final float KB_ROWS = 5f;        // 5 แถว (เลข, QWERTY, ASDF, ZXCV, ล่าง)
    private static final long RELEASE_DELAY_MS = 60;

    private final Context ctx;
    private final WindowManager wm;
    private final int overlayType;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private FrameLayout root;
    private final ImageView[] paw = new ImageView[2]; // 0 = ซ้าย, 1 = ขวา
    private final int[] pawKey = {-1, -1};            // scancode ที่แต่ละมือกำลังกดอยู่
    private final Runnable[] releaseR = new Runnable[2];
    private int widthDp = 260;
    private int W, H, pawW, pawH;
    private int resPawUp, resPawDown;

    public BongoCatOverlay(Context ctx, WindowManager wm, int overlayType) {
        this.ctx = ctx;
        this.wm = wm;
        this.overlayType = overlayType;
    }

    private int res(String n) { return ctx.getResources().getIdentifier(n, "drawable", ctx.getPackageName()); }
    private int dp(int v) { return Math.round(v * ctx.getResources().getDisplayMetrics().density); }

    public boolean isShowing() { return root != null; }

    public void show() {
        if (root != null) return;
        int resDesk = res("bongo_desk"), resCat = res("bongo_cat");
        resPawUp = res("bongo_paw_up");
        resPawDown = res("bongo_paw_down");
        if (resDesk == 0 || resPawUp == 0) return;
        try {
            Drawable d = ctx.getDrawable(resDesk);
            float aspect = d.getIntrinsicHeight() / (float) d.getIntrinsicWidth();
            W = dp(widthDp);
            H = Math.round(W * aspect);
            pawW = Math.round(W * PAW_W_FRAC);
            Drawable p = ctx.getDrawable(resPawUp);
            pawH = Math.round(pawW * p.getIntrinsicHeight() / (float) p.getIntrinsicWidth());

            root = new FrameLayout(ctx);
            root.addView(img(resDesk, W, H));
            if (resCat != 0) root.addView(img(resCat, W, H));
            for (int i = 0; i < 2; i++) {
                paw[i] = img(resPawUp, pawW, pawH);
                root.addView(paw[i]);
                moveTo(i, i == 0 ? REST_LX : REST_RX, REST_Y, 0, true);
            }

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    W, H, overlayType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.BOTTOM | Gravity.END;
            lp.x = dp(8);
            lp.y = dp(8);
            wm.addView(root, lp);
        } catch (Throwable t) {
            root = null;
        }
    }

    public void hide() {
        handler.removeCallbacksAndMessages(null);
        try { if (root != null) wm.removeView(root); } catch (Throwable ignored) {}
        root = null;
        pawKey[0] = pawKey[1] = -1;
    }

    private ImageView img(int resId, int w, int h) {
        ImageView iv = new ImageView(ctx);
        iv.setImageResource(resId);
        iv.setScaleType(ImageView.ScaleType.FIT_XY);
        iv.setLayoutParams(new FrameLayout.LayoutParams(w, h, Gravity.TOP | Gravity.START));
        return iv;
    }

    // ย้ายอุ้งมือให้ "ปลายนิ้ว" ไปอยู่ที่จุด (fx, fy) เป็นสัดส่วนของภาพ
    private void moveTo(int side, float fx, float fy, long ms, boolean instant) {
        float tx = fx * W - pawW / 2f;
        float ty = fy * H - pawH * TIP_Y;
        if (instant || ms <= 0) { paw[side].setX(tx); paw[side].setY(ty); }
        else paw[side].animate().x(tx).y(ty).setDuration(ms).start();
    }

    private void pressVisual(int side, boolean down) {
        if (resPawDown != 0) paw[side].setImageResource(down ? resPawDown : resPawUp);
        else { paw[side].setScaleX(down ? 0.9f : 1f); paw[side].setScaleY(down ? 0.9f : 1f); }
    }

    /** เรียกจาก kbListener.onKey: scanCode = รหัสสแกน evdev, down = true ตอนกด / false ตอนปล่อย */
    public void onKey(int scanCode, boolean down) {
        if (root == null) return;
        if (down) {
            float[] pos = KEYS.get(scanCode);
            if (pos == null) pos = KEYS.get(57); // ปุ่มที่ไม่รู้จัก ให้กดแถวสเปซบาร์
            int side = pos[0] < KB_UNITS_W / 2f ? 0 : 1; // ซ้ายของคีย์บอร์ด = มือซ้ายแมว
            // ถ้ามือฝั่งนั้นยังค้างอยู่และอีกมือว่าง ให้ใช้อีกมือ
            if (pawKey[side] != -1 && pawKey[1 - side] == -1) side = 1 - side;
            cancelRelease(side);
            pawKey[side] = scanCode;
            float[] p = keyToImage(pos[0] / KB_UNITS_W, (pos[1] + 0.5f) / KB_ROWS);
            moveTo(side, p[0], p[1], 35, false);
            final int s = side;
            handler.postDelayed(() -> pressVisual(s, true), 35);
        } else {
            for (int s = 0; s < 2; s++) {
                if (pawKey[s] == scanCode) {
                    pawKey[s] = -1;
                    scheduleRelease(s);
                }
            }
        }
    }

    private float padU = 0.5f, padV = 0.5f;
    private long lastMoveAt = 0;

    private static float[] padToImage(float u, float v) {
        float tx = PAD_TL[0] + (PAD_TR[0] - PAD_TL[0]) * u, ty = PAD_TL[1] + (PAD_TR[1] - PAD_TL[1]) * u;
        float bx = PAD_BL[0] + (PAD_BR[0] - PAD_BL[0]) * u, by = PAD_BL[1] + (PAD_BR[1] - PAD_BL[1]) * u;
        return new float[]{tx + (bx - tx) * v, ty + (by - ty) * v};
    }

    /** เรียกตอนเมาส์ขยับ: dx, dy = ระยะที่ขยับเป็นพิกเซลหน้าจอ (บวก = ขวา/ลง) */
    public void onMouseMove(float dx, float dy) {
        if (root == null || pawKey[1] != -1) return;
        padU = Math.max(0f, Math.min(1f, padU + dx / MOVE_PX_PER_PAD));
        padV = Math.max(0f, Math.min(1f, padV + dy / MOVE_PX_PER_PAD));
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastMoveAt >= 16) {   // จำกัดความถี่ ไม่ให้สั่งแอนิเมชันถี่เกินไป
            lastMoveAt = now;
            cancelRelease(1);
            float[] p = padToImage(padU, padV);
            pressVisual(1, true);
            moveTo(1, p[0], p[1], 30, false);
        }
        scheduleRelease(1, MOVE_IDLE_MS);
    }

    /** เรียกตอนคลิกเมาส์ / เลื่อนล้อ: มือขวากดลงบนทัชแพดตรงตำแหน่งปัจจุบัน */
    public void onMouse() {
        if (root == null || pawKey[1] != -1) return;
        cancelRelease(1);
        float[] p = padToImage(padU, padV);
        moveTo(1, p[0], p[1], 40, false);
        handler.postDelayed(() -> pressVisual(1, true), 40);
        scheduleRelease(1, 140);
    }

    private void scheduleRelease(int side) { scheduleRelease(side, RELEASE_DELAY_MS); }

    private void scheduleRelease(final int side, long delay) {
        cancelRelease(side);
        releaseR[side] = () -> {
            if (root == null || pawKey[side] != -1) return;
            pressVisual(side, false);
            moveTo(side, side == 0 ? REST_LX : REST_RX, REST_Y, 120, false);
        };
        handler.postDelayed(releaseR[side], delay);
    }

    private void cancelRelease(int side) {
        if (releaseR[side] != null) handler.removeCallbacks(releaseR[side]);
    }


    // ====== แปลงตำแหน่งปุ่ม (u,v: 0..1 ตามเลย์เอาต์ปกติ) -> ตำแหน่งในภาพ ======
    // เพราะภาพหมุน 180 องศา: ซ้ายบนของเลย์เอาต์ = ขวาล่างของภาพ ฯลฯ  แล้วใช้ projective mapping
    private static float hg, hh, ha, hb, hc, hd, he, hf;
    static {
        float x0 = Q_BR[0], y0 = Q_BR[1]; // (u=0,v=0)
        float x1 = Q_BL[0], y1 = Q_BL[1]; // (u=1,v=0)
        float x2 = Q_TL[0], y2 = Q_TL[1]; // (u=1,v=1)
        float x3 = Q_TR[0], y3 = Q_TR[1]; // (u=0,v=1)
        float dx1 = x1 - x2, dx2 = x3 - x2, dx3 = x0 - x1 + x2 - x3;
        float dy1 = y1 - y2, dy2 = y3 - y2, dy3 = y0 - y1 + y2 - y3;
        float den = dx1 * dy2 - dx2 * dy1;
        hg = (dx3 * dy2 - dx2 * dy3) / den;
        hh = (dx1 * dy3 - dx3 * dy1) / den;
        ha = x1 - x0 + hg * x1; hb = x3 - x0 + hh * x3; hc = x0;
        hd = y1 - y0 + hg * y1; he = y3 - y0 + hh * y3; hf = y0;
    }

    private static float[] keyToImage(float u, float v) {
        float w = hg * u + hh * v + 1f;
        return new float[]{(ha * u + hb * v + hc) / w, (hd * u + he * v + hf) / w};
    }

    // ====== ตาราง scancode -> {ตำแหน่งแกน x (หน่วยปุ่ม 0..15), แถว 0..4} (จุดกึ่งกลางปุ่ม) ======
    private static final SparseArray<float[]> KEYS = new SparseArray<>();
    private static void k(int sc, float x, float row) { KEYS.put(sc, new float[]{x, row}); }
    static {
        // เลย์เอาต์ในภาพ: ~ 1-0 Back / Tab Q-P Del / Cap A-L Enter / Shift Z-M / Shift / Ctrl Win Alt Space Alt Ctrl
        // แถว 0
        k(41, 0.5f, 0); k(1, 0.5f, 0);                       // ` และ Esc -> ปุ่ม ~
        for (int i = 0; i < 10; i++) k(2 + i, 1.5f + i, 0);  // 1..0
        k(12, 11.4f, 0); k(13, 11.75f, 0); k(14, 11.75f, 0); // - = Backspace -> ปุ่ม Back
        for (int i = 0; i < 10; i++) k(59 + i, 1.5f + i, 0); // F1..F10 -> แถวตัวเลข
        k(87, 10.5f, 0); k(88, 11.4f, 0);                    // F11 F12
        // แถว 1
        k(15, 0.75f, 1);
        for (int i = 0; i < 10; i++) k(16 + i, 2f + i, 1);   // Q..P
        k(26, 11.6f, 1); k(27, 12f, 1); k(43, 12f, 1); k(111, 12f, 1); // [ ] \ Del -> ปุ่ม Del
        // แถว 2
        k(58, 0.875f, 2);
        for (int i = 0; i < 9; i++) k(30 + i, 2.25f + i, 2); // A..L
        k(39, 11f, 2); k(40, 11.4f, 2); k(28, 11.625f, 2);   // ; ' Enter
        // แถว 3
        k(42, 1.125f, 3);
        for (int i = 0; i < 7; i++) k(44 + i, 2.75f + i, 3); // Z..M
        k(51, 9.2f, 3); k(52, 9.5f, 3); k(53, 9.75f, 3); k(54, 11.375f, 3); // , . / Shift ขวา
        k(103, 10.6f, 3);                                    // ลูกศรขึ้น
        // แถว 4
        k(29, 0.75f, 4); k(125, 2f, 4); k(56, 3f, 4);
        k(57, 6.5f, 4);
        k(100, 10f, 4); k(126, 10f, 4); k(127, 10.5f, 4); k(97, 11.6f, 4);
        k(105, 10f, 4); k(108, 10.8f, 4); k(106, 11.6f, 4);  // ลูกศร ซ้าย ล่าง ขวา
    }
}
