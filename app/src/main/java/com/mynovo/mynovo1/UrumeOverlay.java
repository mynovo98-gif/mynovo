package com.mynovo.mynovo1;

import android.content.Context;
import android.graphics.*;
import android.os.Build;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;

/** ใช้ res/drawable-nodpi/urume.png + assets/urume.json */
public class UrumeOverlay extends View {
    private static final float W = 612, H = 354;
    protected static final int MOUSE = -1;

    protected final LinkedHashSet<Integer> held = new LinkedHashSet<>();
    protected float mouseX, mouseY; // -45..45, -22..22
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final ArrayList<int[]> sprites = new ArrayList<>(); // {sx, sy, w, h, dx, dy}
    private final ArrayList<Integer> codes = new ArrayList<>(); // scan code ของแต่ละปุ่ม
    private final Path desk = new Path();
    private final Runnable recenter = () -> { mouseX = 0; mouseY = 0; OverlayRelay.mouse(0, 0); invalidate(); };
    private Bitmap sheet;
    private WindowManager wm;

    public UrumeOverlay(Context c) {
        super(c);
        desk.moveTo(0, 156); desk.lineTo(W, 267); desk.lineTo(W, H); desk.lineTo(0, H); desk.close();
        try (InputStream in = c.getAssets().open("urume.json")) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inScaled = false;
            sheet = BitmapFactory.decodeResource(c.getResources(),
                    c.getResources().getIdentifier("urume", "drawable", c.getPackageName()), o);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            JSONObject json = new JSONObject(out.toString("UTF-8"));
            JSONArray k = json.getJSONArray("keys"), s = json.getJSONArray("sprites");
            for (int i = 0; i < k.length(); i++) codes.add(k.getInt(i));
            for (int i = 0; i < s.length(); i++) {
                int[] v = new int[6];
                for (int j = 0; j < 6; j++) v[j] = s.getJSONArray(i).getInt(j);
                sprites.add(v);
            }
        } catch (Exception e) {
            Log.e("URUME", "load failed", e);
        }
    }

    public void attach(WindowManager target, int overlayType, float density) {
        if (wm == target && getParent() != null) return;
        detach();
        int width = Math.round(220 * density); // ปรับขนาดตรงนี้
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                width, Math.round(width * H / W), overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM | Gravity.START; // END = มุมขวา
        if (Build.VERSION.SDK_INT >= 31) lp.alpha = 0.79f;
        target.addView(this, lp);
        wm = target;
    }

    public void detach() {
        held.clear();
        OverlayRelay.clear();
        removeCallbacks(recenter);
        mouseX = mouseY = 0;
        try { if (wm != null && getParent() != null) wm.removeView(this); } catch (Exception ignored) {}
        wm = null;
    }

    public void onKey(int scan, boolean down) {
        if (down ? held.add(scan) : held.remove(scan)) {
            OverlayRelay.key(scan, down);
            invalidate();
        }
    }

    public void onMouse(boolean down) { onKey(MOUSE, down); }

    // ปุ่มเมาส์อื่นๆ (60002 ขวา, 60003 กลาง, 60004/60005 ข้าง)
    public void onButton(int code, boolean down) { onKey(code, down); }

    // ปุ่มที่ไม่มีจังหวะปล่อย: สว่างแวบเดียว
    public void flash(int code) {
        onKey(code, true);
        postDelayed(() -> onKey(code, false), 120);
    }

    public void onMouseMove(float dx, float dy) {
        final float speed = 0.3f;
        mouseX = Math.max(-45, Math.min(45, mouseX + dx * speed));
        mouseY = Math.max(-22, Math.min(22, mouseY + dy * speed));
        OverlayRelay.mouse(mouseX, mouseY);
        removeCallbacks(recenter);
        postDelayed(recenter, 600);
        postInvalidateOnAnimation();
    }

    // ปุ่มฝั่งขวาที่ใช้รูปร่วมกับฝั่งซ้าย
    private static int sameKey(int scan) {
        switch (scan) {
            case 54: return 42;
            case 97: return 29;
            case 100: return 56;
            case 126: return 125;
            case 96: return 28;
            default: return scan;
        }
    }

    private void layer(Canvas c, int i) {
        int[] s = sprites.get(i);
        c.drawBitmap(sheet, new Rect(s[0], s[1], s[0] + s[2], s[1] + s[3]),
                new Rect(s[4], s[5], s[4] + s[2], s[5] + s[3]), paint);
    }

    @Override
    protected void onDraw(Canvas c) {
        if (sheet == null || sprites.size() < 61 + codes.size()) return;
        c.scale(getWidth() / W, getHeight() / H);
        layer(c, 0); // หัว
        layer(c, 1); // โต๊ะ

        int last = -1;
        for (int scan : held) {
            int i = codes.indexOf(sameKey(scan));
            if (i < 0) continue;
            layer(c, 11 + i); // ปุ่มสว่าง
            last = i;
        }
        layer(c, last < 0 ? 2 : 61 + last); // มือ: ท่าพัก หรือท่าของปุ่มล่าสุด

        float px = mouseX / 45, py = mouseY / 22;
        float mx = 124 + 56 * px - 22 * py, my = 239 + 12 * px + 15 * py;
        c.save();
        c.translate(mx - 55, my - 47);
        layer(c, 3);                               // เมาส์
        if (held.contains(MOUSE)) layer(c, 4);     // คลิกซ้าย
        if (held.contains(60002)) layer(c, 5);     // คลิกขวา
        if (held.contains(60004) || held.contains(60005)) layer(c, 9);
        c.restore();

        c.save(); // แขนฝั่งเมาส์
        c.clipPath(desk);
        float vx = mx - 211, vy = my - 177;
        c.translate(211, 177);
        c.rotate((float) Math.toDegrees(Math.atan2(vy, vx)));
        c.scale((float) Math.hypot(vx, vy) / 82.735f, 1);
        c.rotate(-153.435f);
        c.translate(-94, -19);
        layer(c, 10);
        c.restore();
    }
}