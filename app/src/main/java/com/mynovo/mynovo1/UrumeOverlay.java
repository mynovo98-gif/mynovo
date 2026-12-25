package com.mynovo.mynovo1;

import android.content.Context;
import android.graphics.*;
import android.os.Build;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

import java.util.LinkedHashSet;

/** ตัวการ์ตูนที่ขยับมือตามปุ่มที่กด ใช้ภาพ res/drawable-nodpi/urume.png */
public class UrumeOverlay extends View {
    // พิกัดทั้งหมดอยู่บนผืนภาพขนาด 612x355
    private static final float W = 612, H = 355;
    protected static final int MOUSE = -1;

    private final Bitmap sheet;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Matrix matrix = new Matrix();
    protected final LinkedHashSet<Integer> held = new LinkedHashSet<>(); // scan code ที่กดค้าง
    private final SparseArray<PointF> keys = new SparseArray<>();
    private WindowManager wm;
    protected float mouseX, mouseY; // ระยะมือเมาส์จากกลางแผ่นรอง
    private final Runnable recenter = () -> { mouseX = 0; mouseY = 0; invalidate(); };

    public UrumeOverlay(Context c) {
        super(c);
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inScaled = false;
        sheet = BitmapFactory.decodeResource(getResources(),
                getResources().getIdentifier("urume", "drawable", c.getPackageName()), o);

        // ตำแหน่งปุ่ม (วัดเป็น 2 เท่า แล้วหาร 2 ใน key())
        key(1, 995,695);                                   // Esc
        key(41, 1005,665);                                 // ~
        int[] num = {960,652, 915,641, 866,630, 823,620, 780,609, 737,600, 695,591, 650,582, 608,573, 570,564};
        row(2, num);                                       // 1..0
        key(14, 520,553);                                  // Back
        key(15, 1022,628);                                 // Tab
        row(16, new int[]{970,614, 928,603, 886,593, 845,584, 805,575, 765,566, 727,557, 690,549, 653,542, 618,535});
        key(111, 545,521);                                 // Del
        key(58, 1040,592);                                 // Caps
        row(30, new int[]{960,575, 915,564, 878,556, 842,548, 806,540, 772,533, 738,527, 705,521, 672,514});
        key(28, 580,494);                                  // Enter
        key(42, 1040,558);                                 // Shift ซ้าย
        row(44, new int[]{955,540, 915,532, 880,525, 848,518, 815,511, 784,505, 752,499, 720,493});
        key(53, 688,486);  key(54, 615,472);
        key(29, 1065,528); key(125, 998,519); key(56, 960,510);
        key(57, 845,486);  key(100, 715,462); key(97, 645,450);
    }

    private void key(int scan, float x, float y) { keys.put(scan, new PointF(x / 2, y / 2)); }

    private void row(int firstScan, int[] xy) {
        for (int i = 0; i < xy.length; i += 2) key(firstScan + i / 2, xy[i], xy[i + 1]);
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
        lp.gravity = Gravity.BOTTOM | Gravity.END; // ปรับตำแหน่งตรงนี้
        if (Build.VERSION.SDK_INT >= 31) lp.alpha = 0.79f; // ไม่ให้บังการแตะ
        target.addView(this, lp);
        wm = target;
    }

    public void detach() {
        held.clear();
        removeCallbacks(recenter);
        mouseX = mouseY = 0;
        try { if (wm != null && getParent() != null) wm.removeView(this); } catch (Exception ignored) {}
        wm = null;
    }

    public void onKey(int scan, boolean down) {
        if (keys.get(scan) == null) return;
        if (down ? held.add(scan) : held.remove(scan)) invalidate();
    }

    public void onMouse(boolean down) {
        if (down ? held.add(MOUSE) : held.remove(MOUSE)) invalidate();
    }

    public void onMouseMove(float dx, float dy) {
        final float speed = 0.3f; // เพิ่มค่า = มือขยับไวขึ้น
        mouseX = Math.max(-45, Math.min(45, mouseX + dx * speed));
        mouseY = Math.max(-22, Math.min(22, mouseY + dy * speed));
        removeCallbacks(recenter);
        postDelayed(recenter, 600); // หยุดขยับแล้วมือกลับกลาง
        postInvalidateOnAnimation();
    }

    // ปุ่มเมาส์อื่นๆ (60002 ขวา, 60003 กลาง, 60004/60005 ข้าง)
    public void onButton(int code, boolean down) {
        if (down ? held.add(code) : held.remove(code)) invalidate();
    }

    // ปุ่มที่ไม่มีจังหวะปล่อย: สว่างแวบเดียว
    public void flash(int code) {
        onButton(code, true);
        postDelayed(() -> onButton(code, false), 120);
    }

    @Override
    protected void onDraw(Canvas c) {
        c.scale(getWidth() / W, getHeight() / H);
        c.drawBitmap(sheet, new Rect(285, 0, 897, 355), new RectF(0, 0, W, H), paint);   // โต๊ะ
        c.drawBitmap(sheet, new Rect(0, 0, 283, 192), new RectF(194, 62, 406, 206), paint); // หัว

        PointF hand = null;
        paint.setColor(0xC840F0FF);
        for (int scan : held) {
            PointF p = keys.get(scan);
            if (p == null) continue;
            c.drawCircle(p.x, p.y, 7, paint); // ไฮไลต์ปุ่ม
            hand = p;                         // มือไปที่ปุ่มล่าสุด
        }
        paint.setColor(Color.BLACK);

        boolean click = held.contains(MOUSE);
        float mx = 125 + mouseX, my = 240 + mouseY + (click ? 4 : 0);
        c.drawBitmap(sheet, new Rect(0, 358, 84, 434), new RectF(mx - 42, my - 38, mx + 42, my + 38), paint); // เมาส์
        arm(c, 190, 188, mx - 6, my + 3);                       // มือจับเมาส์
        if (hand != null) arm(c, 360, 185, hand.x, hand.y);
        else c.drawBitmap(sheet, new Rect(900, 0, 948, 122), new Rect(391, 120, 439, 242), paint); // ท่าพัก: ยกมือ
    }

    // ยืดและหมุนรูปแขนจากไหล่ (sx,sy) ไปยังเป้าหมาย (tx,ty)
    private void arm(Canvas c, float sx, float sy, float tx, float ty) {
        float length = (float) Math.hypot(tx - sx, ty - sy);
        matrix.reset();
        matrix.postTranslate(-21, -114);
        matrix.postScale(1f, length / 104f);
        matrix.postRotate((float) Math.toDegrees(Math.atan2(tx - sx, sy - ty)));
        matrix.postTranslate(sx, sy);
        c.save();
        c.concat(matrix);
        c.drawBitmap(sheet, new Rect(900, 0, 948, 122), new Rect(0, 0, 48, 122), paint);
        c.restore();
    }
}