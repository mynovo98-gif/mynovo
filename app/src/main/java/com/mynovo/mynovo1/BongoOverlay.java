package com.mynovo.mynovo1;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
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
    // สีปุ่มเมาส์ตอนคลิก
    private static final int CLICK_COLOR = 0xFF36C6D0;
    // ความไวและระยะลากของมือเมาส์
    private static final float SENS = 0.6f, MIN_X = -35, MAX_X = 25, MIN_Y = -25, MAX_Y = 22;
    // ลำดับรูปใน sprites: ฉาก, มือเมาส์, อุ้งเท้าพัก, หยดน้ำ (ไม่ใช้แล้ว) แล้วตามด้วย {แขน, ปุ่มสว่าง} ของแต่ละปุ่ม
    private static final int BASE = 0, MOUSE_PAW = 1, IDLE_PAW = 2, FIRST_KEY = 4;

    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final ArrayList<int[]> parts = new ArrayList<>(); // {sx, sy, w, h, dx, dy}
    private final ArrayList<Integer> scans = new ArrayList<>();
    private final Rect src = new Rect(), dst = new Rect();
    private Bitmap image;
    // แขนฝั่งเมาส์ใช้รูปต้นฉบับ ดัดด้วยตาข่าย: โคนแขนอยู่กับที่ ปลายมือขยับ
    private static final int MESH = 12;
    private final float[] verts = new float[(MESH + 1) * (MESH + 1) * 2];
    private Bitmap paw, pawClick;

    // ก๊อปรูปมือ แล้วเทสีเฉพาะพื้นขาวของปุ่มเมาส์ (เส้นขอบดำกั้นไม่ให้สีล้นไปที่แขน)
    private static Bitmap tintMouse(Bitmap source) {
        Bitmap out = source.copy(Bitmap.Config.ARGB_8888, true);
        int w = out.getWidth(), h = out.getHeight();
        int[] px = new int[w * h];
        out.getPixels(px, 0, w, 0, 0, w, h);
        boolean[] seen = new boolean[w * h];
        int[] stack = new int[w * h];
        int top = 0;
        // จุดเริ่มเทสี: ปุ่มบน (20,125) และปุ่มล่าง (40,150) ในรูปมือ
        for (int seed : new int[]{125 * w + 20, 150 * w + 40}) {
            if (!seen[seed]) { seen[seed] = true; stack[top++] = seed; }
        }
        while (top > 0) {
            int p = stack[--top];
            int light = (px[p] >> 16) & 0xFF;
            if ((px[p] >>> 24) < 200 || light < 80) continue; // เส้นขอบหรือพื้นโปร่งใส
            int r = ((CLICK_COLOR >> 16) & 0xFF) * light / 255;
            int g = ((CLICK_COLOR >> 8) & 0xFF) * light / 255;
            int b = (CLICK_COLOR & 0xFF) * light / 255;
            px[p] = (px[p] & 0xFF000000) | (r << 16) | (g << 8) | b;
            int x = p % w;
            int[] next = {x > 0 ? p - 1 : -1, x < w - 1 ? p + 1 : -1, p - w, p + w};
            for (int q : next) {
                if (q >= 0 && q < w * h && !seen[q]) { seen[q] = true; stack[top++] = q; }
            }
        }
        out.setPixels(px, 0, w, 0, 0, w, h);
        return out;
    }

    private void drawPaw(Canvas c, float ox, float oy, boolean click) {
        int[] s = parts.get(MOUSE_PAW);
        if (paw == null) paw = Bitmap.createBitmap(image, s[0], s[1], s[2], s[3]);
        if (click && pawClick == null) pawClick = tintMouse(paw);
        int n = 0;
        for (int j = 0; j <= MESH; j++) {
            for (int i = 0; i <= MESH; i++) {
                float x = s[4] + s[2] * i / (float) MESH, y = s[5] + s[3] * j / (float) MESH;
                // 0 = โคนแขน (207,136), 1 = มือ (112,232)
                float t = ((207 - x) * 95 + (y - 136) * 96) / (95f * 95 + 96 * 96);
                float w = Math.max(0f, Math.min(1f, (t - 0.15f) / 0.7f));
                w = w * w * (3 - 2 * w);
                verts[n++] = x + ox * w;
                verts[n++] = y + oy * w;
            }
        }
        c.drawBitmapMesh(click ? pawClick : paw, MESH, MESH, verts, 0, null, 0, paint);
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
        float ox = Math.max(MIN_X, Math.min(MAX_X, mouseX * SENS));
        float oy = Math.max(MIN_Y, Math.min(MAX_Y, -mouseY * SENS)) + (click ? 4 : 0);
        drawPaw(c, ox, oy, click || held.contains(60006) || held.contains(60007));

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