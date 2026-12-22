package com.mynovo.mynovo1;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.TextView;

/**
 * กล่อง FPS เล็ก ๆ พื้นดำเข้ม ตัวอักษรขาว เช่น "FPS 90" ชิดมุมซ้ายล่างของจอพอดี (ไม่มีช่องว่างจากขอบ)
 * - แตะทะลุได้ (ไม่รับทัช/โฟกัส) จึงไม่รบกวนเกมและ TouchSimulator
 * - แสดงตัวเลขเฉพาะเมื่อ source == "surface" (วัดจากเฟรมจริง) ไม่เช่นนั้นแสดง "FPS --"
 */
public class FpsOverlay {

    private final Context ctx;
    private final WindowManager wm;
    private TextView tv;
    private WindowManager.LayoutParams lp;
    private boolean showing = false;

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
            tv = new TextView(ctx);
            tv.setText("--\nFPS");
            tv.setGravity(Gravity.CENTER);
            tv.setTextColor(Color.WHITE);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            tv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            tv.setIncludeFontPadding(false);
            tv.setPadding(0, 0, 0, 0);

            GradientDrawable bg = new GradientDrawable();
            // พื้นดำเข้มเกือบทึบ (เดิม 0xCC000000) ปรับความเข้มได้ที่ตัวเลข FF ด้านหน้า
            bg.setColor(0xF2050507);
            // กล่องสี่เหลี่ยมมุมฉาก มีเส้นขอบบาง ๆ
            bg.setStroke(dp(1), 0x99FFFFFF);
            tv.setBackground(bg);

            lp = new WindowManager.LayoutParams(
                    dp(44),
                    dp(44),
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
            // ไม่ให้ระบบหักพื้นที่แถบสถานะ/แถบปุ่มออก จะได้ชิดขอบจอจริง (Android 11+)
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    lp.setFitInsetsTypes(0);
                    lp.setFitInsetsSides(0);
                } catch (Throwable ignored) {}
            }

            wm.addView(tv, lp);
            showing = true;
        } catch (Exception e) {
            showing = false;
            tv = null;
        }
    }

    public void hide() {
        try {
            if (tv != null && tv.getParent() != null && wm != null) wm.removeView(tv);
        } catch (Exception ignored) {}
        tv = null;
        showing = false;
    }

    public void toggle() {
        if (showing) hide(); else show();
    }

    // เรียกจากเธรดหลักเท่านั้น (RealFpsMonitor ส่งผ่าน handler ของ service อยู่แล้ว)
    public void updateValue(int fps, String source) {
        if (tv == null) return;
        String text = ("surface".equals(source) && fps >= 0 ? String.valueOf(fps) : "--") + "\nFPS";
        // เปลี่ยนข้อความเฉพาะตอนค่าเปลี่ยน จะได้ไม่วาดใหม่โดยไม่จำเป็น
        if (!text.contentEquals(tv.getText())) tv.setText(text);
        // กล่องเล็กใส่ข้อความ debug ไม่พอ จึงเขียนสาเหตุที่วัดไม่ได้ลง Logcat แทน
        if (!"surface".equals(source)) Log.d("FpsOverlay", "fps=" + fps + " source=" + source);
    }
}