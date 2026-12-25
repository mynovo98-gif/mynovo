package com.mynovo.mynovo1;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

public class FpsOverlay {

    private final Context ctx;
    private final WindowManager wm;
    private LinearLayout box;
    private TextView title; // คำว่า FPS (ชิดซ้าย)
    private TextView tv;    // ตัวเลข (ชิดขวา)
    private WindowManager.LayoutParams lp;
    private boolean showing = false;

    // ขนาดกล่องที่ 100% (dp)
    private static final int BOX_W = 84;
    private static final int BOX_H = 22;

    // ===== [FAKE FPS] ตัวเลขจำลอง ไม่ใช่ค่าที่วัดได้จริง (0 = ปิด) =====
    private static final int[] FAKE_VALUES = {0, 60, 90, 120, 144};
    private final android.os.Handler fakeHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final java.util.Random random = new java.util.Random();
    private final Runnable fakeTick = new Runnable() {
        @Override public void run() {
            int target = getFake();
            if (tv == null || target == 0) return;
            tv.setText(String.valueOf(Math.max(1, target - random.nextInt(3)))); // แกว่งเล็กน้อย
            fakeHandler.postDelayed(this, 700);
        }
    };

    public int getFake() {
        return ctx.getSharedPreferences("MynovoCore", Context.MODE_PRIVATE).getInt("fake_fps", 0);
    }

    public static final int FAKE_MAX = 360;

    /** ตั้งค่า FPS จำลองเอง (0 = ปิด) */
    public void setFake(int value) {
        int v = Math.max(0, Math.min(FAKE_MAX, value));
        ctx.getSharedPreferences("MynovoCore", Context.MODE_PRIVATE).edit().putInt("fake_fps", v).apply();
        fakeHandler.removeCallbacks(fakeTick);
        if (tv != null && v == 0) tv.setText("--");
        fakeTick.run();
    }

    /** กดแต่ละครั้งวนไป: ปิด -> 60 -> 90 -> 120 -> 144 -> ปิด */
    public void nextFake() {
        int cur = getFake(), next = 0;
        for (int i = 0; i < FAKE_VALUES.length; i++) {
            if (FAKE_VALUES[i] == cur) next = FAKE_VALUES[(i + 1) % FAKE_VALUES.length];
        }
        setFake(next);
    }

    // ===== [FPS SIZE] ขนาดกล่อง FPS เป็นเปอร์เซ็นต์ =====
    public static final int SIZE_MIN = 50;
    public static final int SIZE_MAX = 300;

    public int getSize() {
        return ctx.getSharedPreferences("MynovoCore", Context.MODE_PRIVATE).getInt("fps_size", 100);
    }

    public void setSize(int percent) {
        int v = Math.max(SIZE_MIN, Math.min(SIZE_MAX, percent));
        ctx.getSharedPreferences("MynovoCore", Context.MODE_PRIVATE).edit().putInt("fps_size", v).apply();
        if (tv == null || lp == null || !showing) return;
        applySize();
        try { wm.updateViewLayout(box, lp); } catch (Exception ignored) {}
    }

    private void applySize() {
        float k = getSize() / 100f;
        lp.width = dp(BOX_W * k);
        lp.height = dp(BOX_H * k);
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12 * k);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12 * k);
        box.setPadding(dp(5 * k), 0, dp(5 * k), 0);
    }

    public FpsOverlay(Context ctx, WindowManager wm) {
        this.ctx = ctx;
        this.wm = wm;
    }

    public boolean isShowing() {
        return showing;
    }

    private int dp(float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private TextView makeText(String text, int gravity) {
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        t.setLetterSpacing(0.2f);
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        t.setGravity(gravity | Gravity.CENTER_VERTICAL);
        return t;
    }

    public void show() {
        if (showing || wm == null) return;
        try {
            // กล่องดำทึบ มุมเหลี่ยม วาดด้วยโค้ด ไม่ใช้รูป
            box = new LinearLayout(ctx);
            box.setOrientation(LinearLayout.HORIZONTAL);
            box.setBackgroundColor(Color.BLACK);
            title = makeText("FPS", Gravity.START);
            tv = makeText("--", Gravity.END);
            box.addView(title, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT));
            box.addView(tv, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));

            lp = new WindowManager.LayoutParams(
                    dp(BOX_W),
                    dp(BOX_H),
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            // ชิดมุมซ้ายล่างของจอเลย
            lp.gravity = Gravity.BOTTOM | Gravity.START;
            lp.x = 0;
            lp.y = 0;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                lp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            }
            // ไม่ให้ระบบหักพื้นที่แถบสถานะ/แถบปุ่มออก (Android 11+)
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    lp.setFitInsetsTypes(0);
                    lp.setFitInsetsSides(0);
                } catch (Throwable ignored) {}
            }

            applySize(); // [FPS SIZE]
            wm.addView(box, lp);
            showing = true;
            fakeHandler.removeCallbacks(fakeTick);
            fakeTick.run();
        } catch (Exception e) {
            showing = false;
            box = null;
            title = null;
            tv = null;
        }
    }

    public void hide() {
        fakeHandler.removeCallbacks(fakeTick);
        try {
            if (box != null && box.getParent() != null && wm != null) wm.removeView(box);
        } catch (Exception ignored) {}
        box = null;
        title = null;
        tv = null;
        showing = false;
    }

    public void toggle() {
        if (showing) hide(); else show();
    }

    // เรียกจากเธรดหลักเท่านั้น
    public void updateValue(int fps, String source) {
        if (tv == null || getFake() != 0) return; // โหมดจำลองไม่ให้ค่าจริงมาเขียนทับ
        String text = "surface".equals(source) && fps >= 0 ? String.valueOf(fps) : "--";
        // เปลี่ยนข้อความเฉพาะตอนค่าเปลี่ยน
        if (!text.contentEquals(tv.getText())) tv.setText(text);
        // [LAG FIX] ไม่เขียน log ทุกรอบ
    }
}