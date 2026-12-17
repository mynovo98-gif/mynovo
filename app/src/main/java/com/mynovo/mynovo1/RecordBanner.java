package com.mynovo.mynovo1;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

/** แถบ "Bluemousepro" เลื่อนออกมาจากซ้ายบน ค้าง 1 วิ แล้วเลื่อนกลับ */
public final class RecordBanner {
    private static final long SLIDE_MS = 250;
    private static final long HOLD_MS = 1000;
    private static boolean showing = false;

    private RecordBanner() {}

    public static void show(Context context) {
        new Handler(Looper.getMainLooper()).post(() -> showOnMain(context.getApplicationContext()));
    }

    private static void showOnMain(Context ctx) {
        if (showing) return;
        WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        float d = ctx.getResources().getDisplayMetrics().density;

        TextView text = new TextView(ctx);
        text.setText("Bluemousepro");
        text.setTextColor(Color.WHITE);
        text.setTextSize(13);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setPadding((int) (12 * d), (int) (6 * d), (int) (14 * d), (int) (6 * d));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xCC1565C0); // น้ำเงินโปร่งนิดๆ
        float r = 14 * d;
        bg.setCornerRadii(new float[]{0, 0, r, r, r, r, 0, 0}); // มนเฉพาะด้านขวา
        text.setBackground(bg);
        text.setVisibility(TextView.INVISIBLE);

        FrameLayout root = new FrameLayout(ctx);
        root.addView(text, new FrameLayout.LayoutParams(-2, -2));

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                -2, -2, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = 0;
        lp.y = (int) (16 * d);
        // Android 12+ ต้องให้ alpha ไม่เกิน 0.8 ทัชถึงจะทะลุไปที่เกมได้
        lp.alpha = 0.8f;

        try {
            wm.addView(root, lp);
        } catch (Exception e) {
            return; // ยังไม่ได้สิทธิ์แสดงทับแอปอื่น
        }
        showing = true;

        text.post(() -> {
            text.setTranslationX(-text.getWidth());
            text.setVisibility(TextView.VISIBLE);
            text.animate().translationX(0).setDuration(SLIDE_MS).withEndAction(() ->
                    text.animate()
                            .translationX(-text.getWidth())
                            .setStartDelay(HOLD_MS)
                            .setDuration(SLIDE_MS)
                            .withEndAction(() -> {
                                try { wm.removeView(root); } catch (Exception ignored) {}
                                showing = false;
                            })
                            .start()
            ).start();
        });
    }
}