package com.mynovo.mynovo1;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.TextView;

public class FpsOverlay {

    private final Context ctx;
    private final WindowManager wm;
    private TextView tv;
    private WindowManager.LayoutParams lp;
    private boolean showing = false;
    private boolean useImage = false;

    // ขนาดกล่องตอนใช้รูป (dp) ประมาณ 3.5:1
    private static final int IMG_W = 76;
    private static final int IMG_H = 22;
    private static final int IMG_NUMBER_LEFT = 35; // ตัวเลขเริ่มหลังคำว่า FPS

    // ===== [FAKE FPS] ตัวเลขจำลอง ไม่ใช่ค่าที่วัดได้จริง (0 = ปิด) =====
    private static final int[] FAKE_VALUES = {0, 60, 90, 120, 144};
    private final android.os.Handler fakeHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final java.util.Random random = new java.util.Random();
    private final Runnable fakeTick = new Runnable() {
        @Override public void run() {
            int target = getFake();
            if (tv == null || target == 0) return;
            tv.setText(label(String.valueOf(Math.max(1, target - random.nextInt(3))))); // แกว่งเล็กน้อย
            fakeHandler.postDelayed(this, 700);
        }
    };

    private CharSequence label(String value) {
        if (useImage) return value;
        android.text.SpannableString s = new android.text.SpannableString(value + "\nFPS");
        // ขยายเฉพาะตัวเลข คำว่า FPS ขนาดเท่าเดิม
        s.setSpan(new android.text.style.RelativeSizeSpan(1.3f), 0, value.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }

    public int getFake() {
        return ctx.getSharedPreferences("MynovoCore", Context.MODE_PRIVATE).getInt("fake_fps", 0);
    }

    public static final int FAKE_MAX = 360;

    /** ตั้งค่า FPS จำลองเอง (0 = ปิด) */
    public void setFake(int value) {
        int v = Math.max(0, Math.min(FAKE_MAX, value));
        ctx.getSharedPreferences("MynovoCore", Context.MODE_PRIVATE).edit().putInt("fake_fps", v).apply();
        fakeHandler.removeCallbacks(fakeTick);
        if (tv != null && v == 0) tv.setText(label("--"));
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
        try { wm.updateViewLayout(tv, lp); } catch (Exception ignored) {}
    }

    private void applySize() {
        float k = getSize() / 100f;
        lp.width = dp((useImage ? IMG_W : 44) * k);
        lp.height = dp((useImage ? IMG_H : 44) * k);
        if (useImage) {
            tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14 * k);
            tv.setPadding(dp(IMG_NUMBER_LEFT * k), 0, dp(4 * k), 0);
        } else {
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13 * k);
        }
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

    public void show() {
        if (showing || wm == null) return;
        try {
            int imageId = ctx.getResources().getIdentifier("fps_bg", "drawable", ctx.getPackageName());
            useImage = imageId != 0;

            tv = new TextView(ctx);
            tv.setText(label("--"));
            tv.setTextColor(Color.WHITE);
            tv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            tv.setIncludeFontPadding(false);

            if (useImage) {
                tv.setBackgroundResource(imageId);
                tv.setGravity(Gravity.CENTER);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14); // ใหญ่กว่าคำว่า FPS ในรูปเล็กน้อย
                tv.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
                tv.setTextScaleX(1.3f); // ตัวกว้างแบบเดียวกับตัวหนังสือ
                tv.setTextColor(0xFFFFFFFF); // สีตัวเลข
                tv.setPadding(dp(IMG_NUMBER_LEFT), 0, dp(4), 0);
            } else {
                tv.setGravity(Gravity.CENTER);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                tv.setPadding(0, 0, 0, 0);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0xF2050507);
                bg.setStroke(dp(1), 0x99FFFFFF);
                tv.setBackground(bg);
            }

            lp = new WindowManager.LayoutParams(
                    dp(useImage ? IMG_W : 44),
                    dp(useImage ? IMG_H : 44),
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
            wm.addView(tv, lp);
            showing = true;
            fakeHandler.removeCallbacks(fakeTick);
            fakeTick.run();
        } catch (Exception e) {
            showing = false;
            tv = null;
        }
    }

    public void hide() {
        fakeHandler.removeCallbacks(fakeTick);
        try {
            if (tv != null && tv.getParent() != null && wm != null) wm.removeView(tv);
        } catch (Exception ignored) {}
        tv = null;
        showing = false;
    }

    public void toggle() {
        if (showing) hide(); else show();
    }

    // เรียกจากเธรดหลักเท่านั้น
    public void updateValue(int fps, String source) {
        if (tv == null || getFake() != 0) return; // โหมดจำลองไม่ให้ค่าจริงมาเขียนทับ
        CharSequence text = label("surface".equals(source) && fps >= 0 ? String.valueOf(fps) : "--");
        // เปลี่ยนข้อความเฉพาะตอนค่าเปลี่ยน
        if (!text.toString().contentEquals(tv.getText())) tv.setText(text);
        // [LAG FIX] ไม่เขียน log ทุกรอบ
    }
}