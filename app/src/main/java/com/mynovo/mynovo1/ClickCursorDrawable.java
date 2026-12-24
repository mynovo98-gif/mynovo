package com.mynovo.mynovo1;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;

// Black cursor with a click animation, drawn from icons8-cursor.json (30x30, 24 fps, 28 frames)
final class ClickCursorDrawable extends Drawable {
    static final int SIZE = 30;
    static final float TIP_X = 8.5f, TIP_Y = 3f;
    private static final float FPS = 24f, END = 28f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow = buildArrow();
    private long startMs = 0;

    void play() {
        startMs = SystemClock.uptimeMillis();
        invalidateSelf();
    }

    private static Path buildArrow() {
        Path p = new Path();
        p.moveTo(21.662f, 15.263f);
        p.cubicTo(21.662f, 15.263f, 21.664f, 15.257f, 21.664f, 15.257f);
        p.cubicTo(21.664f, 15.257f, 9.724f, 3.319f, 9.724f, 3.319f);
        p.cubicTo(9.710f, 3.304f, 9.697f, 3.289f, 9.682f, 3.276f);
        p.cubicTo(9.682f, 3.276f, 9.631f, 3.224f, 9.631f, 3.224f);
        p.cubicTo(9.631f, 3.224f, 9.617f, 3.231f, 9.617f, 3.231f);
        p.cubicTo(9.445f, 3.094f, 9.237f, 3.000f, 9.000f, 3.000f);
        p.cubicTo(8.448f, 3.000f, 8.000f, 3.448f, 8.000f, 4.000f);
        p.cubicTo(8.000f, 4.000f, 8.000f, 21.000f, 8.000f, 21.000f);
        p.cubicTo(8.000f, 21.552f, 8.448f, 22.000f, 9.000f, 22.000f);
        p.cubicTo(9.295f, 22.000f, 9.554f, 21.866f, 9.737f, 21.662f);
        p.cubicTo(9.737f, 21.662f, 9.743f, 21.666f, 9.743f, 21.666f);
        p.cubicTo(9.743f, 21.666f, 12.920f, 18.121f, 12.920f, 18.121f);
        p.cubicTo(12.920f, 18.121f, 16.383f, 26.117f, 16.383f, 26.117f);
        p.cubicTo(16.702f, 26.855f, 17.566f, 27.189f, 18.298f, 26.856f);
        p.cubicTo(19.019f, 26.528f, 19.340f, 25.678f, 19.013f, 24.955f);
        p.cubicTo(19.013f, 24.955f, 15.440f, 17.041f, 15.440f, 17.041f);
        p.cubicTo(15.440f, 17.041f, 21.000f, 17.000f, 21.000f, 17.000f);
        p.cubicTo(21.553f, 17.000f, 22.000f, 16.552f, 22.000f, 16.000f);
        p.cubicTo(22.000f, 15.704f, 21.866f, 15.446f, 21.662f, 15.263f);
        p.close();
        return p;
    }

    // 0..1 progress of frame t between frames a and b
    private static float ramp(float t, float a, float b) {
        return Math.max(0f, Math.min(1f, (t - a) / (b - a)));
    }

    @Override
    public void draw(Canvas c) {
        float t = startMs == 0 ? 0f : (SystemClock.uptimeMillis() - startMs) * FPS / 1000f;
        boolean running = startMs != 0 && t < END;
        if (!running) { t = 0f; startMs = 0; }

        Rect b = getBounds();
        c.save();
        c.translate(b.left, b.top);
        c.scale(b.width() / (float) SIZE, b.height() / (float) SIZE);

        // ring at the click point
        if (t >= 11f) {
            float g = ramp(t, 11f, 24f);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.8f);
            paint.setColor(Color.BLACK);
            paint.setAlpha(Math.round(255 * (1f - ramp(t, 12f, 23f))));
            c.drawCircle(5.86f, 5.57f, 4.46f * g * g * (3f - 2f * g), paint);
        }

        // arrow: nudges left and shrinks, then returns
        float dx = -4f * (ramp(t, 3f, 10f) - ramp(t, 14f, 24f));
        float s = 1f - 0.2f * (ramp(t, 7f, 12f) - ramp(t, 12f, 18f));
        c.translate(dx, 0f);
        c.scale(s, s, 15f, 15f);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.6f);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(Color.WHITE); // thin outline so it stays visible on dark games
        c.drawPath(arrow, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.BLACK);
        c.drawPath(arrow, paint);
        c.restore();

        if (running) invalidateSelf();
    }

    @Override public void setAlpha(int alpha) {}
    @Override public void setColorFilter(ColorFilter filter) {}
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}