package com.mynovo.mynovo1;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;

/** แบบ Bongo Cat: ใช้ res/drawable-nodpi/bongo.png + assets/bongo.json */
public class BongoOverlay extends UrumeOverlay {
    private static final float W = 612, H = 354;
    // ลำดับรูปใน sprites: ฉาก, มือเมาส์, อุ้งเท้าพัก, หยดน้ำตอนคลิก แล้วตามด้วย {แขน, ปุ่มสว่าง} ของแต่ละปุ่ม
    private static final int BASE = 0, MOUSE_PAW = 1, IDLE_PAW = 2, CLICK = 3, FIRST_KEY = 4;

    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final ArrayList<int[]> parts = new ArrayList<>(); // {sx, sy, w, h, dx, dy}
    private final ArrayList<Integer> scans = new ArrayList<>();
    private final Rect src = new Rect(), dst = new Rect();
    private Bitmap image;
    // ไหล่สองจุด (ตรึงไว้) และปลายมือฝั่งเมาส์ (ขยับได้)
    private static final float[] ARM = {195, 95, 220, 178, 112, 232};
    private final float[] armTo = ARM.clone();
    private final Matrix armMatrix = new Matrix();

    public BongoOverlay(Context c) {
        super(c);
        try (InputStream in = c.getAssets().open("bongo.json")) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inScaled = false;
            image = BitmapFactory.decodeResource(c.getResources(), R.drawable.bongo, o);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            JSONObject json = new JSONObject(out.toString("UTF-8"));
            JSONArray k = json.getJSONArray("keys"), s = json.getJSONArray("sprites");
            for (int i = 0; i < k.length(); i++) scans.add(k.getInt(i));
            for (int i = 0; i < s.length(); i++) {
                int[] v = new int[6];
                for (int j = 0; j < 6; j++) v[j] = s.getJSONArray(i).getInt(j);
                parts.add(v);
            }
        } catch (Exception e) {
            Log.e("BONGO", "load failed", e);
        }
    }

    private int indexOfScan(int scan) {
        if (scan == 126) scan = 125; // Windows ขวา
        if (scan == 96) scan = 28;   // Enter บนแป้นตัวเลข
        return scans.indexOf(scan);
    }

    private void part(Canvas c, int i, int ox, int oy) {
        int[] s = parts.get(i);
        src.set(s[0], s[1], s[0] + s[2], s[1] + s[3]);
        dst.set(s[4] + ox, s[5] + oy, s[4] + ox + s[2], s[5] + oy + s[3]);
        c.drawBitmap(image, src, dst, paint);
    }

    @Override
    protected void onDraw(Canvas c) {
        if (image == null || parts.size() < FIRST_KEY + 2 * scans.size()) return;
        c.scale(getWidth() / W, getHeight() / H);
        part(c, BASE, 0, 0);

        // มือฝั่งเมาส์
        boolean click = held.contains(MOUSE) || held.contains(60002) || held.contains(60003);
        int ox = Math.round(mouseX * 0.3f), oy = Math.round(mouseY * 0.3f);
        armTo[4] = ARM[4] + ox;
        armTo[5] = ARM[5] + oy + (click ? 4 : 0);
        armMatrix.setPolyToPoly(ARM, 0, armTo, 0, 3);
        c.save();
        c.concat(armMatrix); // ยืด/เอียงแขน โดยไหล่ไม่หลุด
        part(c, MOUSE_PAW, 0, 0);
        // เอฟเฟกต์คลิกใช้การยืด/เอียงเดียวกับมือ จึงตรงกับเมาส์เสมอ
        if (click || held.contains(60006) || held.contains(60007)) part(c, CLICK, 0, 0);
        c.restore();

        // ปุ่มสว่างทุกปุ่มที่กดค้าง แขนชี้ปุ่มล่าสุด
        int last = -1;
        for (int scan : held) {
            int i = indexOfScan(scan);
            if (i < 0) continue;
            part(c, FIRST_KEY + 2 * i + 1, 0, 0);
            last = i;
        }
        part(c, last < 0 ? IDLE_PAW : FIRST_KEY + 2 * last, 0, 0);
    }
}