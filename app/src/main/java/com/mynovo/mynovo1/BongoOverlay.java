package com.mynovo.mynovo1;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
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
    private static final int BASE = 0, IDLE_PAW = 2, CLICK = 3, FIRST_KEY = 4;

    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final ArrayList<int[]> parts = new ArrayList<>(); // {sx, sy, w, h, dx, dy}
    private final ArrayList<Integer> scans = new ArrayList<>();
    private final Rect src = new Rect(), dst = new Rect();
    private Bitmap image;
    // วาดแขนฝั่งเมาส์ด้วยเส้นโค้ง: โคนแขนตรึงกับตัว จึงไม่แหว่งตอนขยับ
    private final Path arm = new Path(), toes = new Path();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
    {
        fill.setColor(Color.WHITE);
        line.setColor(Color.BLACK);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(5f);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
    }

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
        // แกน Y กลับทิศ และจำกัดระยะไม่ให้มือหลุดแผ่นรองเมาส์
        float ox = Math.max(-15, Math.min(12, mouseX * 0.3f));
        float oy = Math.max(-14, Math.min(14, -mouseY * 0.3f)) + (click ? 4 : 0);
        arm.reset();
        arm.moveTo(190, 93);
        arm.cubicTo(150, 122, 98 + ox, 172 + oy, 82 + ox, 212 + oy);
        arm.cubicTo(68 + ox, 250 + oy, 122 + ox, 260 + oy, 140 + ox, 228 + oy);
        arm.cubicTo(158 + ox * 0.6f, 224 + oy * 0.6f, 200, 208, 222, 179);
        c.drawPath(arm, fill); // ถมก่อน แล้วค่อยตัดเส้น (ไม่ปิดเส้นตรงโคนแขน)
        c.drawPath(arm, line);
        toes.reset();
        toes.moveTo(84 + ox, 214 + oy);
        toes.quadTo(108 + ox, 200 + oy, 140 + ox, 228 + oy);
        toes.moveTo(96 + ox, 243 + oy);
        toes.lineTo(108 + ox, 229 + oy);
        c.drawPath(toes, line);

        // เอฟเฟกต์คลิกสีฟ้าขยับตามมือ ด้วยระยะเดียวกัน
        if (click || held.contains(60006) || held.contains(60007))
            part(c, CLICK, Math.round(ox), Math.round(oy));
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