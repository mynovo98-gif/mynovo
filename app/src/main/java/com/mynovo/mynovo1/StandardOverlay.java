package com.mynovo.mynovo1;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

/** แบบ Standar: คีย์บอร์ด + เมาส์ วาดด้วยโค้ด ไม่ใช้รูป (พิกัดอิงภาพขนาด 2576x1406) */
public class StandardOverlay extends UrumeOverlay {
    private static final int BG = 0xD9141A20, LINE = 0xFFFFFFFF, LIT = 0xFF00E5C0;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    // {ชื่อ, scan code, ซ้าย, บน, ขวา}  ทุกปุ่มสูง 210
    private static final Object[][] KEYS = {
        {"ESC",1,52,124,264}, {"1",2,293,124,504}, {"2",3,533,124,745}, {"3",4,773,124,985},
        {"4",5,1013,124,1225}, {"5",6,1253,124,1466},
        {"TAB",15,52,365,384}, {"Q",16,412,365,625}, {"W",17,652,365,865}, {"E",18,892,365,1105},
        {"R",19,1132,365,1345}, {"T",20,1372,365,1586},
        {"CAPS",58,52,604,444}, {"A",30,473,604,685}, {"S",31,712,604,926}, {"D",32,953,604,1166},
        {"F",33,1193,604,1406}, {"G",34,1433,604,1646},
        {"SHIFT",42,52,844,565}, {"Z",44,593,844,805}, {"X",45,833,844,1045}, {"C",46,1073,844,1286},
        {"V",47,1313,844,1526}, {"B",48,1554,844,1767},
        {"CTRL",29,52,1084,384}, {"ALT",56,412,1084,745}, {"SPACE",57,773,1084,1827},
    };

    public StandardOverlay(Context c) {
        super(c);
        p.setTextAlign(Paint.Align.CENTER);
        p.setFakeBoldText(true);
    }

    @Override
    protected void onDraw(Canvas c) {
        float s = getWidth() / 2576f;
        c.translate(0, (getHeight() - 1406 * s) / 2);
        c.scale(s, s);
        fill(c, 0, 0, 2576, 1406, 60, BG);

        for (Object[] k : KEYS) {
            float l = (Integer) k[2], t = (Integer) k[3], right = (Integer) k[4];
            boolean on = held.contains((Integer) k[1]);
            if (on) fill(c, l, t, right, t + 210, 40, LIT);
            line(c, l, t, right, t + 210, 40);
            String name = (String) k[0];
            p.setStyle(Paint.Style.FILL);
            p.setColor(on ? BG | 0xFF000000 : LINE);
            p.setTextSize(name.equals("CAPS") || name.equals("SHIFT") || name.equals("CTRL")
                    || name.equals("SPACE") ? 46 : 68);
            c.drawText(name, (l + right) / 2, t + 105 - (p.ascent() + p.descent()) / 2, p);
        }
        drawMouse(c);
    }

    private void drawMouse(Canvas c) {
        // คลิกซ้าย / ขวา
        half(c, 2012, 2256, MOUSE);
        half(c, 2256, 2502, 60002);
        line(c, 2012, 315, 2502, 1103, 245);
        c.drawLine(2256, 315, 2256, 646, p);
        c.drawLine(2042, 646, 2472, 646, p);

        // ล้อ (สว่างตอนกดกลางหรือเลื่อน)
        boolean wheel = held.contains(60003) || held.contains(60006) || held.contains(60007);
        if (wheel) fill(c, 2218, 394, 2296, 528, 39, LIT);
        line(c, 2218, 394, 2296, 528, 39);

        // ปุ่มข้าง
        side(c, 708, 60005);
        side(c, 812, 60004);

        // วงกลมล่าง: จุดขยับตามเมาส์
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(8);
        p.setColor(0xFF6B7178);
        c.drawCircle(2256, 882, 108, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(LINE);
        c.drawCircle(2256 + mouseX * 1.8f, 882 + mouseY * 3.6f, 23, p);
    }

    private void half(Canvas c, float from, float to, int code) {
        if (!held.contains(code)) return;
        c.save();
        c.clipRect(from, 315, to, 646);
        fill(c, 2012, 315, 2502, 1103, 245, LIT);
        c.restore();
    }

    private void side(Canvas c, float top, int code) {
        if (held.contains(code)) fill(c, 1993, top, 2022, top + 80, 14, LIT);
        line(c, 1993, top, 2022, top + 80, 14);
    }

    private void fill(Canvas c, float l, float t, float right, float b, float radius, int color) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        r.set(l, t, right, b);
        c.drawRoundRect(r, radius, radius, p);
    }

    private void line(Canvas c, float l, float t, float right, float b, float radius) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(8);
        p.setColor(LINE);
        r.set(l, t, right, b);
        c.drawRoundRect(r, radius, radius, p);
    }
}