package com.mynovo.mynovo1;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;

public class MouseController {
    // ===== ระบบล็อคฟีเจอร์ VIP =====
    // true = ปลดล็อคแล้ว (เช็คผลจาก server ภายนอกแล้วเรียก setVipUnlocked(...) เข้ามา)
    // ฟีเจอร์ที่ถูกล็อค: ตัวกรองสมูท (setMouseFilter), Straight Line Correction
    // (setStraightCorrection / setStraightCorrectionXY), ระบบสบัดเมาส์ (setViewFlickAccel /
    // toggleViewFlickAccel / setBitParams / setLockMaxV)
    // ฟีเจอร์ที่ "ไม่ถูกล็อค" (ใช้ได้เสมอไม่ว่า VIP หรือไม่): ความไว X/Y (setViewSensitivity)
    // และความถี่ส่งตำแหน่ง Hz (setViewHz)
    // ไม่ใช่ VIP = ใช้ได้เฉพาะโหมดคงที่ (ระบบบิตถูกล็อค)
    private volatile boolean vipUnlocked = false;

    public boolean isVipUnlocked() {
        return vipUnlocked;
    }

    // เรียกจากภายนอกหลังเช็คสถานะ VIP กับ server แล้ว
    // true = ปลดล็อคฟีเจอร์ที่ล็อคไว้ทั้งหมด (ยังต้องเรียก setter ของฟีเจอร์นั้นๆ อีกทีเพื่อนำค่าที่ผู้ใช้ตั้งไว้มาใช้)
    // false = บังคับปิดฟีเจอร์ที่ล็อคไว้ทั้งหมดกลับเป็นค่าเริ่มต้นทันที (กัน VIP หมดอายุแล้วฟีเจอร์ยังค้างเปิดอยู่)
    public void setVipUnlocked(boolean unlocked) {
        this.vipUnlocked = unlocked;
        if (!unlocked) {
            // บังคับรีเซ็ตฟีเจอร์ที่ล็อคไว้กลับเป็นค่าเริ่มต้นทันทีที่ไม่ใช่ VIP
            filterEnabled = false;
            resetMouseFilter();
            slcXEnabled = false;
            slcYEnabled = false;
            viewFlickAccel = false; // ไม่ใช่ VIP = โหมดคงที่ (ระบบบิตล็อคไว้สำหรับ VIP)
            bitGain = 0f;          // ค่าเริ่มต้น (ไม่เร่งเพิ่ม)
            lockMaxV = 0.8f;       // ค่าเริ่มต้น
        }
    }

    // [แก้ข้อ 3] true = หน้าต่างล็อคเมาส์เป็นจุดเล็ก 1x1 px (pointer capture ต้องการแค่ focus ไม่ต้องเต็มจอ)
    // ลดชั้นโปร่งแสงเต็มจอที่ทำให้ระบบต้อง composite เพิ่ม / ถ้า capture ไม่ติดนานผิดปกติ จะขยายเต็มจออัตโนมัติ
    // false = เต็มจอเหมือนเดิม
    private static final boolean LOCK_WINDOW_TINY = true;
    private static final int LOCK_WINDOW_TINY_PX = 1;
    private static final int LOCK_WINDOW_FALLBACK_TRIES = 60;
    private boolean lockWindowEnlarged = false;

    // ความทึบของหน้าต่างล็อคเมาส์ (รับ input การขยับ/คลิก) - ถ้าเพิ่มแล้ว D-pad/ปุ่มแตะกลับมากดไม่ลง ให้ลดลง
    private static final float MOUSE_LOCK_ALPHA = 0.05f;
    // ความทึบของหน้าต่างเคอร์เซอร์ (ชั้นที่วาดไอคอนเมาส์)
    private static final float CURSOR_LAYER_ALPHA = 0.79f;

    // true = นิ้วเสมือนลากเลยขอบจอได้ (ใช้กับระบบบิตเท่านั้น) / false = จำกัดในจอแล้วยก-วางใหม่
    private static final boolean VIEW_ALLOW_OFFSCREEN = true;

    // true = บังคับโหมดโซนความเร็วคงที่ให้ "ระบบบิต" ด้วย (ปกติ false) ระบบคงที่ใช้โซนอยู่แล้วเสมอ
    private static final boolean VIEW_CONSTANT_ZONE = false;
    // ขอบเขตโซนแบบเดิม (ใช้เฉพาะตอน VIEW_X_FREE_IN_ZONE = false)
    private static final float ZONE_X_MIN = 0.12f;
    private static final float ZONE_X_MAX = 0.88f;
    // ZONE_Y_*, ZONE_RESTART ใช้เฉพาะตอน VIEW_Y_FREE_IN_ZONE = false
    private static final float ZONE_Y_MIN = 0.18f;
    private static final float ZONE_Y_MAX = 0.88f;
    private static final float ZONE_RESTART = 0.04f;

    // true = แกน Y ลากทะลุขอบจอได้ ไม่ยก-วางนิ้วใหม่
    private static final boolean VIEW_Y_FREE_IN_ZONE = true;
    // ลอยไกลสุดของแกน Y กี่เท่าของความสูงจอ
    // ห้ามตั้งต่ำ: เคยลองเป็น 0.15f แล้วตอนล็อคศัตรูลากขึ้นไม่ขึ้น (นิ้วเสมือนชนเพดานก่อนเกมจะยอมหมุนกล้อง)
    private static final float VIEW_Y_LIMIT_SCREENS = 50f;

    // true = แกน X ลากทะลุขอบจอได้ ไม่ยก-วางนิ้วใหม่
    private static final boolean VIEW_X_FREE_IN_ZONE = true;
    // ลอยไกลสุดของแกน X กี่เท่าของความกว้างจอ
    private static final float VIEW_X_LIMIT_SCREENS = 20f;


    // ความเร็วตอนนิ้วเสมือนอยู่นอกจอ (ระบบคงที่) 1.0 = ไม่ลด
    private static final float CONST_OFFSCREEN_GAIN_X = 0.30f; // ความเร็วแกน X เมื่อนิ้วอยู่ห่างขอบจอ >= CONST_OFFSCREEN_BAND จอ (1.0 = ไม่หน่วง) ใช้ร่วมกับ xDistFactor()
    private static final float CONST_OFFSCREEN_GAIN_Y = 1.0f;
    private static final float CONST_OFFSCREEN_BAND = 1.0f;

    // ตัวคูณความเร็วแกน X ทั้งหมดของระบบคงที่
    private static final float CONST_X_SPEED_SCALE = 0.52f;

    // ช่วงปลอดภัยตอนวางนิ้วใหม่ (ใช้เฉพาะเส้นทางโซนแบบเดิม)
    private static final float DOWN_SAFE_X_MIN = 0.22f;
    private static final float DOWN_SAFE_X_MAX = 0.94f;
    private static final int MAX_ZONE_WRAPS = 6;

    private static final float DOWN_SAFE_Y_MIN = 0.16f;
    private static final float DOWN_SAFE_Y_MAX = 0.88f;

    private static final float VIEW_RANGE_X = 0.10f;
    private static final float VIEW_RANGE_Y = 0.12f;

    // false = ปิดตัวชดเชยตอนนิ้วลากหลุดขอบจอ (ระบบบิต)
    private static final boolean OFFSCREEN_COMPENSATE = false;

    private static final float OFFSCREEN_GAIN_X = 0.25f;
    // [แก้] เดิมพิมพ์ผิดเป็น 025f (= 25.0) ตอนนี้เป็น 0.25f
    private static final float OFFSCREEN_MIN_X = 0.25f;
    private static final float OFFSCREEN_GAIN_Y = 1.0f;
    private static final float OFFSCREEN_BAND = 0.9f;
    private static final float OFFSCREEN_BAND_Y = 0.04f;
    private static final boolean OFFSCREEN_STACK_LEFT = false;

    // กันกล้องพุ่งตอน "ยกเมาส์แล้ววางใหม่" (เฉพาะระบบคงที่)
    private static final float POST_GAP_MS = 150f;
    private static final float POST_GAP_MAX_V = 0.8f;
    private static final float POST_GAP_CAP_DT_MS = 16f;

    // เพดานความเร็วดิบของระบบคงที่ (0 = ปิด)
    private static final float CONST_MAX_RAW_SPEED_X = 0f;
    private static final float CONST_MAX_RAW_SPEED_Y = 0f;
    private static final float CONST_CAP_DT_MIN_MS = 2f;
    private static final float CONST_CAP_DT_MAX_MS = 16f;

    // ความถี่ส่งตำแหน่งเริ่มต้น (Hz) ก่อนที่หน้าตั้งค่าจะเรียก setViewHz()
    // [แก้] เดิม 0 (ซิงค์เฟรมจอผ่าน Choreographer) -> เปลี่ยนเป็นความถี่คงที่ (ตอนนี้ตั้ง 240)
    // หมายเหตุ: ตอนนี้ VIEW_HZ_BYPASS = false ระบบ Hz ทำงานตามที่ setViewHz()/setViewHzAuto() ตั้ง
    // เหตุผล: การซิงค์กับเฟรมจอทำให้ถ้าเฟรมเรตจอ/เกมตกหรือไม่สม่ำเสมอ การส่งตำแหน่งเมาส์จะกระตุกตามไปด้วย
    // ความถี่คงที่จะเดินตามเวลาจริง ไม่ขึ้นกับเฟรมเรต ลดอาการกระตุกตอนเฟรมเรตต่ำ/ไม่คงที่
    // หมายเหตุ: ถ้าหน้าตั้งค่าเรียก setViewHz(...) ค่าที่ตั้งไว้ในนั้นจะทับค่านี้ ต้องไปแก้ที่หน้าตั้งค่าด้วย
    private static final int DEFAULT_VIEW_HZ = 240; // [PATCH A] was 1000

    // true = ข้ามระบบ Hz ทั้งหมด ส่งตำแหน่งทันทีทุก event เหมือนต้นฉบับ (po1 -> xc3 -> jua.m ไม่มีระบบ Hz)
    // ไม่สนค่าที่หน้าตั้งค่าส่งมาทาง setViewHz() (เช่นค่าเก่า 0 = ซิงค์เฟรมจอ หรือค่าต่ำๆ ที่ทำให้หน่วง)
    // false = กลับไปใช้ระบบ Hz ตามที่ตั้งไว้
    // [PATCH A] false = limit the injected touch rate to the Hz chosen in settings (default 240).
    // true = old behaviour: inject on every mouse event (up to ~1000/s, can make the game stutter).
    private static final boolean VIEW_HZ_BYPASS = false;

    // [ทดสอบ] true = ขอ unbuffered dispatch ทุก MOVE ของโหมดมุมมอง (พฤติกรรมเดิม)
    // false = ไม่ขอตอนกดยิงค้าง (pressing) -> ระบบส่ง event เป็นก้อนตามเฟรมจอเหมือนตอนไม่กดปุ่ม
    // ใช้ทดสอบอาการ "กดยิงแล้วลากหันไม่ลื่น" (เอกสาร Android: unbuffered ผูกกับสตรีมที่เริ่มด้วย ACTION_DOWN
    // จึงน่าจะมีผลเฉพาะตอนกดปุ่มค้าง ทำให้จังหวะ event ตอนยิงต่างจากตอนไม่ยิง)
    private static final boolean UNBUFFERED_WHILE_PRESSING = true;

    // [ลดอาการสั่นตอนหัน] true = (Android 12 / API 31 ขึ้นไป) ขอ unbuffered dispatch ระดับ "แหล่งอินพุต" ของเมาส์ที่ถูก capture
    // เหตุผล: requestUnbufferedDispatch(MotionEvent) ผูกกับสตรีม ACTION_DOWN จึงน่าจะมีผลเฉพาะตอนกดปุ่มค้าง
    // ตอนไม่กดปุ่ม event ถูกรวมเป็นก้อนตามเฟรมจอ -> ตำแหน่งที่ส่งให้เกมเก่าสุดได้ถึง 1 เฟรมจอและจังหวะไม่ตรงกับเฟรมเกม (สั่น)
    // แบบนี้ขอครั้งเดียวตอนได้ capture ใช้ได้ทั้งตอนกดและไม่กดปุ่ม / false = พฤติกรรมเดิม
    private static final boolean UNBUFFERED_SOURCE = true;
    private boolean unbufferedSourceOn = false;

    private void setUnbufferedSource(boolean on) {
        if (!UNBUFFERED_SOURCE || Build.VERSION.SDK_INT < 31 || mouseLockView == null) return;
        if (unbufferedSourceOn == on) return;
        try {
            mouseLockView.requestUnbufferedDispatch(on ? android.view.InputDevice.SOURCE_MOUSE_RELATIVE : 0);
            unbufferedSourceOn = on;
        } catch (Throwable ignored) {}
    }

    // [แก้ข้อ 2] ขอ unbuffered ต่อ event เฉพาะที่จำเป็น
    // - API 31+ และขอระดับ source ไว้แล้ว (unbufferedSourceOn) = ครอบคลุมตอนไม่กดปุ่ม ไม่ต้องขอซ้ำทุก MOVE
    // - ตอนกดปุ่มค้าง ยังขอตามสตรีมเหมือนเดิม (ตาม UNBUFFERED_WHILE_PRESSING)
    // - API ต่ำกว่า 31 ไม่มีระดับ source จึงขอต่อ event เหมือนเดิม (ระบบอาจยังรวม event ตามเฟรมจอ ซึ่งแก้ที่ฝั่งแอปไม่ได้)
    private void requestUnbufferedForEvent(MotionEvent e) {
        if (mouseLockView == null) return;
        if (pressing && !UNBUFFERED_WHILE_PRESSING) return;
        if (!pressing && unbufferedSourceOn) return;
        try {
            mouseLockView.requestUnbufferedDispatch(e);
        } catch (Exception ignored) {}
    }

    // [ใหม่] นิ้วเสมือนถูกล้างโดย TouchSimulator นานแค่ไหน (จำนวน MOVE ติดกัน) ถึงจะวางกลับ
    // วางกลับที่ "ตำแหน่งปัจจุบัน" ไม่ใช่จุดเริ่มต้น / ค่าสูง = ไม่ตื่นตูมกับการสะดุดชั่วคราว
    private static final int LOST_POINTER_STREAK_LIMIT = 30;

    // [ใหม่] ตัวเฝ้า pointer capture: ตรวจทุกกี่ ms ตอน capture ปกติ / ตอนหลุดลองซ้ำเร็ว-ช้า
    private static final long CAPTURE_WATCH_MS = 250L;
    private static final long CAPTURE_RETRY_FAST_MS = 16L;
    private static final long CAPTURE_RETRY_SLOW_MS = 100L;
    private static final int CAPTURE_RETRY_FAST_COUNT = 20;
    // บังคับ refocus ทุกกี่รอบที่ยังไม่ติด
    private static final int CAPTURE_FORCE_EVERY = 30;
    private static final long FORCE_REFOCUS_MIN_GAP_MS = 1500L;
    private static final int FORCE_REFOCUS_MAX_ATTEMPTS = 10;

    // ===== ตัวกรองสัญญาณเมาส์ (โหมดมุมมองเท่านั้น) =====
    // [แก้] บังคับปิดถาวร (ดู setMouseFilter ด้านล่าง) ตามที่ขอให้ปิดตัวกรองสมูท
    private volatile boolean filterEnabled = false;
    private volatile float filterSmooth = 0.35f;
    private volatile float filterDeadzonePx = 0.5f;

    private static final float FILTER_FAST_SPEED = 0.6f;
    private static final float FILTER_SPIKE_RATIO = 6f;
    private static final float FILTER_SPIKE_MIN_PX = 120f;
    private static final float FILTER_RESET_GAP_MS = 120f;

    private float fPrevX, fPrevY, fAccX, fAccY, fAvgMag;
    private final float[] fOut = new float[2];

    private void resetMouseFilter() {
        fPrevX = fPrevY = fAccX = fAccY = fAvgMag = 0f;
    }

    // ผลลัพธ์อยู่ใน fOut[0], fOut[1]
    private void applyMouseFilter(float dx, float dy, float dtMs) {
        final float dt = Math.max(1f, Math.min(32f, dtMs));
        if (dtMs > FILTER_RESET_GAP_MS) resetMouseFilter();

        // 1) กันสไปค์ (บีบ ไม่ทิ้ง)
        float mag = (float) Math.hypot(dx, dy);
        float cap = Math.max(FILTER_SPIKE_MIN_PX, fAvgMag * FILTER_SPIKE_RATIO);
        if (mag > cap && mag > 0f) {
            float s = cap / mag;
            dx *= s; dy *= s; mag = cap;
        }
        fAvgMag += 0.2f * (mag - fAvgMag);

        // 2) ปรับเรียบตามความเร็ว: ช้า = เรียบ, เร็ว = alpha 1 (ไม่หน่วง)
        float t = Math.max(0f, Math.min(1f, (mag / dt) / FILTER_FAST_SPEED));
        float minAlpha = 1f - 0.85f * Math.max(0f, Math.min(1f, filterSmooth));
        float alpha = minAlpha + (1f - minAlpha) * t;
        fPrevX += alpha * (dx - fPrevX);
        fPrevY += alpha * (dy - fPrevY);
        float ox = fPrevX, oy = fPrevY;

        // 3) เดดโซนแบบสะสม
        float dz = filterDeadzonePx;
        if (dz > 0f) {
            fAccX += ox; fAccY += oy;
            if (Math.hypot(fAccX, fAccY) < dz) {
                ox = 0f; oy = 0f;
            } else {
                ox = fAccX; oy = fAccY;
                fAccX = 0f; fAccY = 0f;
            }
        }
        fOut[0] = ox;
        fOut[1] = oy;
    }

    // [แก้] ตัวกรองสมูทถูกปิดถาวรตามที่ขอ และเป็นฟีเจอร์ล็อค VIP ด้วย:
    // ถึง VIP จะปลดล็อคแล้ว ก็ยังคงบังคับ filterEnabled = false เสมอ (ปิดถาวรไม่ว่า VIP หรือไม่)
    public void setMouseFilter(boolean enabled, float smooth, float deadzonePx) {
        filterEnabled = false;
        filterSmooth = Math.max(0f, Math.min(1f, smooth));
        filterDeadzonePx = Math.max(0f, deadzonePx);
        resetMouseFilter();
    }

    // ===== Straight Line Correction (โหมดมุมมองเท่านั้น) แยกตั้งค่า แกน X / แกน Y =====
    // แกน X = ตอนลากเมาส์ "แนวนอน" เกือบตรง (เบี่ยงไม่เกินมุมที่ตั้ง) จะลดการเบี่ยงของแกน Y ลง
    // แกน Y = ตอนลากเมาส์ "แนวตั้ง" เกือบตรง (เบี่ยงไม่เกินมุมที่ตั้ง) จะลดการเบี่ยงของแกน X ลง
    // strength: 0 = ไม่ตัด, 1 = ตัดส่วนเบี่ยงทิ้งหมดเมื่อลากตรงเป๊ะ
    // เปิด/ปิด, มุม, ความแรง ตั้งแยกกันได้ทั้งสองแกน
    private volatile boolean slcXEnabled = false;
    private volatile float slcXAngleDeg = 10f;
    private volatile float slcXStrength = 0.8f;
    private volatile boolean slcYEnabled = false;
    private volatile float slcYAngleDeg = 10f;
    private volatile float slcYStrength = 0.8f;
    // ขยับช้ากว่านี้ (px/ms) ไม่แก้ เพื่อให้เล็งละเอียดได้
    private static final float SLC_MIN_SPEED = 0.12f;
    private final float[] slcOut = new float[2];

    // ตั้งค่าแยกสองแกน [ฟีเจอร์ล็อค VIP] ถ้ายังไม่ปลดล็อค จะบังคับปิด (xOn/yOn=false) เสมอ
    // แต่ยังรับค่ามุม/ความแรงไว้ เผื่อ VIP ปลดล็อคทีหลังแล้วเรียกซ้ำด้วยค่าที่ผู้ใช้ตั้งไว้
    public void setStraightCorrectionXY(boolean xOn, float xAngleDeg, float xStrength,
                                        boolean yOn, float yAngleDeg, float yStrength) {
        slcXEnabled = vipUnlocked && xOn;
        slcXAngleDeg = Math.max(1f, Math.min(45f, xAngleDeg));
        slcXStrength = Math.max(0f, Math.min(1f, xStrength));
        slcYEnabled = vipUnlocked && yOn;
        slcYAngleDeg = Math.max(1f, Math.min(45f, yAngleDeg));
        slcYStrength = Math.max(0f, Math.min(1f, yStrength));
    }

    // ตัวเดิม (ตั้งเหมือนกันทั้งสองแกน) เก็บไว้กันโค้ดเก่าพัง
    public void setStraightCorrection(boolean enabled, float angleDeg, float strength) {
        setStraightCorrectionXY(enabled, angleDeg, strength, enabled, angleDeg, strength);
    }

    // ผลลัพธ์อยู่ใน slcOut[0], slcOut[1]
    private void applyStraightLine(float dx, float dy, float dtMs) {
        slcOut[0] = dx;
        slcOut[1] = dy;
        if (!slcXEnabled && !slcYEnabled) return;

        final float ax = Math.abs(dx), ay = Math.abs(dy);
        final float major = Math.max(ax, ay);
        final float minor = Math.min(ax, ay);
        if (major <= 0f || minor <= 0f) return;

        final float dt = Math.max(1f, Math.min(32f, dtMs));
        if ((float) Math.hypot(dx, dy) / dt < SLC_MIN_SPEED) return;

        // ลากแนวนอน (แกน X เด่น) -> ใช้ค่าชุด X แก้ที่แกน Y / ลากแนวตั้ง -> ใช้ค่าชุด Y แก้ที่แกน X
        final boolean horizontal = ax >= ay;
        final boolean on = horizontal ? slcXEnabled : slcYEnabled;
        if (!on) return;
        final float limit = horizontal ? slcXAngleDeg : slcYAngleDeg;
        final float strength = horizontal ? slcXStrength : slcYStrength;

        final float angle = (float) Math.toDegrees(Math.atan2(minor, major));
        if (angle >= limit) return;

        float t = angle / limit;          // 0 = ตรงเป๊ะ, 1 = ขอบมุม
        t = t * t * (3f - 2f * t);        // smoothstep
        final float keep = t + (1f - t) * (1f - strength);

        if (horizontal) slcOut[1] = dy * keep;
        else slcOut[0] = dx * keep;
    }

    // ตัวคูณความเร็วตามระยะที่นิ้วเสมือนเลยขอบจอ แกน X (ระบบบิต)
    private float offscreenFactor(float v, float max, float gainOut) {
        float d = v < 0f ? -v : (v > max ? v - max : 0f);
        if (d <= 0f) return 1f;
        float t = d / Math.max(1f, OFFSCREEN_BAND * max);
        float g = Math.max(0.05f, gainOut);
        float f = 1f / (1f + (1f / g - 1f) * t);
        return Math.max(OFFSCREEN_MIN_X, f);
    }

    // ตัวคูณแกน Y: สูตรเดิม
    private float offscreenFactorY(float v, float max, float gainOut) {
        float d = v < 0f ? -v : (v > max ? v - max : 0f);
        if (d <= 0f) return 1f;
        float t = Math.min(1f, d / Math.max(1f, OFFSCREEN_BAND_Y * max));
        return 1f - (1f - gainOut) * t;
    }

    // ตัวคูณแกน X ของระบบบิต: ถ้า OFFSCREEN_COMPENSATE = false จะคืน 1 เสมอ
    private float factorX(float x) {
        if (!OFFSCREEN_COMPENSATE) return 1f;
        return offscreenFactor(x, maxScreenWidth, OFFSCREEN_GAIN_X);
    }

    // ===== ตัวชดเชยแกน X ตามระยะจากจุดที่วางนิ้วเสมือน (ระบบคงที่) =====
    // เกมเร่งความเร็วหมุนยิ่งนิ้วอยู่ไกลจากจุดที่วางนิ้ว (ทั้งในจอและนอกจอ ทั้งซ้ายและขวา)
    // factor = 1 / (1 + k * ระยะ(หน่วย: จอ)) -> ต่อเนื่อง ไม่มีขั้น ไม่ขึ้นกับครึ่งจอ
    // k = 0 ปิดชดเชย / ยังเร็วขึ้นตามระยะ = เพิ่ม k / ช้าลงตามระยะ = ลด k (จูนทีละ 0.05)
    private static final float X_DIST_COMP_RIGHT = 0.30f; // นิ้วอยู่ขวาของจุดที่วาง
    private static final float X_DIST_COMP_LEFT = 0.50f;  // นิ้วอยู่ซ้ายของจุดที่วาง (มากกว่าขวา = ซ้ายช้ากว่า)
    // ตำแหน่ง X ที่วางนิ้วเสมือนล่าสุด (อัปเดตทุกครั้งที่ simulateDown ในโหมดมุมมอง)
    private double anchorX = 0.0;

    // [ใหม่] เลือกรูปทรงเส้นโค้งชดเชยแกน X (ตัวคูณ = 1.0 ที่จุดวางนิ้วเสมอ ทุกแบบ):
    //   0 = แบบเดิม            1 / (1 + k*d)                       (เชิงเส้นในตัวหาร, d = หน่วยจอ)
    //   1 = กำลังสอง [ค่าเริ่มต้น] floor + (1-floor) / (1 + k*d^2)  (ใกล้จุดวางแทบไม่ลด แล้วตกเร็วเมื่อไกล, มีพื้นขั้นต่ำ)
    //   2 = อิงระยะจริง/DPI    1 / (1 + (326/dpi) * ระยะพิกเซล / DIV)  (เส้นโค้งชันมาก เป็นแบบเดียวกันทุกขนาดจอ)
    //   3 = สูตรต้นฉบับ yc3.b  (xc3.c เมื่อ J6 == true) อิง DPI + ระยะจากจุดวาง + ขนาดก้าว dx
    //       ** ตัวคูณ ~3.2 ที่จุดวาง (ไม่ใช่ 1.0) แล้วลดลงตามระยะ -> ปรับด้วย X_DIST_YC3_GAIN **
    // ถ้ารู้สึกแย่กว่าเดิม ตั้งเป็น 0 เพื่อกลับไปใช้ของเดิมทุกอย่าง
    private static final int X_DIST_MODEL = 3;

    // แบบ 1: k ฝั่งซ้ายคงอัตราส่วนซ้าย:ขวา เดิม (0.50 : 0.30) ไว้ = ซ้ายยังช้ากว่าขวาเหมือนที่จูนไว้
    private static final float X_DIST_QUAD_K_RIGHT = 5.6f;
    private static final float X_DIST_QUAD_K_LEFT = X_DIST_QUAD_K_RIGHT * (X_DIST_COMP_LEFT / X_DIST_COMP_RIGHT);
    // ตัวคูณต่ำสุดเมื่อไกลมากๆ (0 = ลดจนเกือบหยุด)
    private static final float X_DIST_QUAD_FLOOR = 0.02f;

    // แบบ 2: ตัวหารระยะ (ยิ่งมาก = ลดช้าลง) ฝั่งซ้ายคูณระยะเพิ่มตามอัตราส่วนซ้าย:ขวาเดิม
    private static final float X_DIST_HYP_DIV = 100f;
    private static final float X_DIST_HYP_REF_DPI = 326f;
    // แบบ 3: คงที่ที่ได้จาก bm2.a(35, 15, 0.65, 15) = (35-15)*0.65+15 = 28
    private static final float X_DIST_YC3_SPEED = 28f;
    // ตัวคูณรวมของแบบ 3 (1.0 = ตามต้นฉบับ xc3 เป๊ะ / ถ้าไวเกินไปให้ลด เช่น 0.5)
    private static final float X_DIST_YC3_GAIN = 1.0f;
    private float cachedDensityDpi = 0f;

    private float densityDpi() {
        if (cachedDensityDpi <= 0f) {
            try {
                cachedDensityDpi = context.getResources().getDisplayMetrics().densityDpi;
            } catch (Exception ignored) {}
            if (cachedDensityDpi <= 0f) cachedDensityDpi = X_DIST_HYP_REF_DPI;
        }
        return cachedDensityDpi;
    }

    // แบบ 3: ถอดจาก yc3.b (ค่าที่คืน) * 3.0 ตามที่ xc3.c คูณ แล้วเอาไปคูณ dx
    // dx ต้องเป็นค่าเมาส์ดิบ (ต้นฉบับ po1.F ส่ง us6.b เป็น float เข้า xc3.c ก่อนคูณ G6)
    // pointF  = u()  -> anchorX (จุดวางนิ้ว)   pointF2.x = x (ตอนนี้)   pointF3.x = x + dx
    private float yc3Factor(double x, float dx) {
        if (dx == 0f) return 1f;
        final float dpi = Math.max(1f, densityDpi());
        final float fromAnchor = (float) ((x + dx) - anchorX);
        final float dpiTerm = Math.abs((326f / dpi) * (fromAnchor - dx * 0.5f)) / 300f;
        final float clamped = Math.max(-1f, Math.min(1f, dx / 300f));
        // หมายเหตุ: ต้นฉบับคูณ 3.0 อยู่ในตัว speedTerm ด้วย
        final float speedTerm = (X_DIST_YC3_SPEED * clamped) * 3.0f;
        final float denom = (((dpiTerm * 3.0f) + 1.0f) * speedTerm * 0.2f) / 0.6f;
        if (Math.abs(denom) < 1e-6f) return 1f; // กัน NaN/Infinity
        final double ratio = Math.abs((dx * 0.1f) / denom);
        final float f = (float) (ratio * 3.0d) * X_DIST_YC3_GAIN;
        return (Float.isNaN(f) || Float.isInfinite(f)) ? 1f : f;
    }

    private float xDistFactor(double x) { return xDistFactor(x, 0f); }

    private float xDistFactor(double x, float dx) {
        if (X_DIST_MODEL == 3) return yc3Factor(x, dx);
        final double dpx = x - anchorX;
        final double d = dpx / Math.max(1f, maxScreenWidth); // หน่วย: จอ
        final boolean right = d >= 0.0;

        if (X_DIST_MODEL == 1) {
            final double k = right ? X_DIST_QUAD_K_RIGHT : X_DIST_QUAD_K_LEFT;
            return (float) (X_DIST_QUAD_FLOOR + (1.0 - X_DIST_QUAD_FLOOR) / (1.0 + k * d * d));
        }
        if (X_DIST_MODEL == 2) {
            final double side = right ? 1.0 : (X_DIST_COMP_LEFT / X_DIST_COMP_RIGHT);
            final double t = (X_DIST_HYP_REF_DPI / densityDpi()) * Math.abs(dpx) * side;
            return (float) (1.0 / (1.0 + t / X_DIST_HYP_DIV));
        }

        // แบบเดิม
        final double k = right ? X_DIST_COMP_RIGHT : X_DIST_COMP_LEFT;
        return (float) (1.0 / (1.0 + k * Math.abs(d)));
    }

    // ตัวคูณตอนอยู่นอกจอ (ระบบคงที่): ในจอ = 1.0 เป๊ะ
    private float constOffscreenFactor(float v, float max, float gain) {
        float d = v < 0f ? -v : (v > max ? v - max : 0f);
        if (d <= 0f || gain >= 1f) return 1f;
        float t = Math.min(1f, d / Math.max(1f, CONST_OFFSCREEN_BAND * max));
        t = t * t * (3f - 2f * t);
        return 1f - (1f - gain) * t;
    }

    private final Context context;
    private final WindowManager windowManager;

    private FrameLayout mouseLockView;
    private WindowManager.LayoutParams mouseLockParams;
    private ImageView customCursorView;
    private ClickCursorDrawable clickCursor; // [CLICK CURSOR]

    // หน้าต่างแยกสำหรับเคอร์เซอร์ จะได้ยกขึ้นมาอยู่บนสุดได้
    private FrameLayout cursorLayer;
    private WindowManager.LayoutParams cursorLayerParams;

    private boolean isMouseMode = false;
    private boolean isPaused = false;
    private boolean destroyed = false;

    // โหมดพิมพ์
    private boolean typingMode = false;

    private float cursorX = 0f;
    private float cursorY = 0f;
    private float maxScreenWidth;
    private float maxScreenHeight;

    private float mouseSensitivity;
    private int cursorSize;

    private long mouseMoveToken = 0;
    private boolean pressing = false;
    private boolean rightDown = false;
    private boolean prevSecondary = false;
    private boolean prevPrimary = false;
    // [เพิ่ม] ปุ่มเสริมของเมาส์: 60003 = กลาง, 60004 = ข้างหลัง, 60005 = ข้างหน้า
    private boolean prevBack = false, prevFwd = false, prevMid = false;
    // [เพิ่ม] ระยะที่รีคอย์ลากไปสะสม (ตอนนี้ใช้แค่เป็นตัวนับ ไม่มีการดึงนิ้วกลับแล้ว)
    private double recoilOffX = 0, recoilOffY = 0;

    private int lostPointerStreak = 0;

    // เก็บเป็น double กันค่าสะสมถูกปัดทิ้ง
    private double viewX = 0.0;
    private double viewY = 0.0;

    // มี inject ที่นัดส่งไว้ (trailing) รออยู่หรือไม่
    private boolean injectScheduled = false;

    // ความถี่ส่งตำแหน่งนิ้วเสมือนของโหมดมุมมอง (Hz)
    // 0 = ซิงค์กับเฟรมจอ (Choreographer) / มากกว่า 0 = จำกัดความถี่ตามที่ตั้ง (30 - 1000)
    private int viewInjectHz = DEFAULT_VIEW_HZ;
    private long lastInjectNs = 0;
    private final android.os.Handler injectHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable injectRunnable = this::doViewInject;

    // ส่งต่อเฟรมจอ (ใช้เมื่อ viewInjectHz = 0)
    private boolean frameQueued = false;
    private final Choreographer.FrameCallback frameCb = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            frameQueued = false;
            doViewInject();
        }
    };

    // ยกเลิกงานส่งตำแหน่งที่นัดไว้ทั้งหมด (ทั้งแบบ Hz และแบบซิงค์เฟรม)
    private void cancelViewInject() {
        injectHandler.removeCallbacks(injectRunnable);
        injectScheduled = false;
        if (frameQueued) {
            frameQueued = false;
            try {
                Choreographer.getInstance().removeFrameCallback(frameCb);
            } catch (Exception ignored) {}
        }
    }

    private void recenterTo(float nx, float ny) {
        recenterTo(nx, ny, false);
    }

    // rawUp = true: UP ที่พิกัดจริงของนิ้ว (ไม่บีบเข้าจอ)
    private void recenterTo(float nx, float ny, boolean rawUp) {
        if (mouseMoveToken != 0) {
            float ux, uy;
            if (rawUp) {
                ux = (float) viewX;
                uy = (float) viewY;
            } else {
                ux = (float) Math.max(0.0, Math.min(maxScreenWidth - 1, viewX));
                uy = (float) Math.max(0.0, Math.min(maxScreenHeight - 1, viewY));
            }
            TouchSimulator.simulateUp(mouseMoveToken, 2, Math.round(ux), Math.round(uy));
        }
        final float safeTop = maxScreenHeight * DOWN_SAFE_Y_MIN;
        final float safeBottom = maxScreenHeight * DOWN_SAFE_Y_MAX;
        ny = Math.max(safeTop, Math.min(safeBottom, ny));
        viewX = nx;
        viewY = ny;
        mouseMoveToken = TouchSimulator.simulateDown(2, Math.round((float) viewX), Math.round((float) viewY));
        anchorX = viewX;
    }

    private void sendViewMoveClamped() {
        if (mouseMoveToken != 0) {
            TouchSimulator.simulateMoveF(mouseMoveToken, 2,
                    (float) Math.max(0.0, Math.min(maxScreenWidth - 1, viewX)),
                    (float) Math.max(0.0, Math.min(maxScreenHeight - 1, viewY)));
        }
    }

    private void sendViewMoveRawY() {
        if (mouseMoveToken != 0) {
            TouchSimulator.simulateMoveF(mouseMoveToken, 2,
                    (float) Math.max(0.0, Math.min(maxScreenWidth - 1, viewX)),
                    (float) viewY);
        }
    }


    // [แก้] ตัวเฝ้า pointer capture ถาวร (ตราบที่ไม่ pause / ไม่พิมพ์ / ไม่ destroy)
    // - ยังไม่ติด: ลองถี่ 16ms x20 ครั้ง แล้วลองต่อทุก 100ms ไม่จำกัดจนกว่าจะติด และบังคับ refocus เป็นระยะ
    // - ติดแล้ว: ตรวจซ้ำทุก 250ms เผื่อหลุดโดยไม่มี callback
    private int captureTries = 0;
    // [lag fix] นับจำนวนครั้งที่บังคับ refocus ในเส้นทางตัวเฝ้า capture (เดิมไม่มีเพดาน วนปรับหน้าต่างเต็มจอทุก ~1.5 วิ)
    private int captureForceCount = 0;
    private final Runnable captureRunnable = new Runnable() {
        @Override
        public void run() {
            if (destroyed || isPaused || typingMode || mouseLockView == null) return;
            boolean ok;
            try {
                if (!mouseLockView.isFocused()) mouseLockView.requestFocus();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    if (!mouseLockView.hasPointerCapture()) mouseLockView.requestPointerCapture();
                    ok = mouseLockView.hasPointerCapture();
                } else {
                    ok = mouseLockView.isFocused();
                }
            } catch (Exception e) {
                ok = false;
            }
            if (ok) {
                setUnbufferedSource(true);
                captureTries = 0;
                captureForceCount = 0;
                injectHandler.postDelayed(this, CAPTURE_WATCH_MS);
                return;
            }
            captureTries++;
            if (LOCK_WINDOW_TINY && !lockWindowEnlarged && captureTries >= LOCK_WINDOW_FALLBACK_TRIES) {
                enlargeLockWindow(); // หน้าต่างเล็กจับ capture ไม่ติด (บางรอม) -> กลับเป็นเต็มจอ
            }
            if (captureTries % CAPTURE_FORCE_EVERY == 0 && captureForceCount < FORCE_REFOCUS_MAX_ATTEMPTS) {
                long nowMs = android.os.SystemClock.uptimeMillis();
                if (nowMs - lastForceTime > FORCE_REFOCUS_MIN_GAP_MS) {
                    lastForceTime = nowMs;
                    captureForceCount++;
                    forceWindowRefocus();
                }
            }
            injectHandler.postDelayed(this,
                    captureTries < CAPTURE_RETRY_FAST_COUNT ? CAPTURE_RETRY_FAST_MS : CAPTURE_RETRY_SLOW_MS);
        }
    };

    private void enlargeLockWindow() {
        lockWindowEnlarged = true;
        try {
            if (mouseLockParams == null || windowManager == null || mouseLockView == null) return;
            mouseLockParams.width = WindowManager.LayoutParams.MATCH_PARENT;
            mouseLockParams.height = WindowManager.LayoutParams.MATCH_PARENT;
            windowManager.updateViewLayout(mouseLockView, mouseLockParams);
        } catch (Exception ignored) {}
    }

    private void requestCaptureFast() {
        injectHandler.removeCallbacks(captureRunnable);
        captureTries = 0;
        captureRunnable.run();
    }

    private int focusMissCount = 0;
    private int forceAttempts = 0;
    private long lastForceTime = 0;

    private float targetBtnX = 0f;
    private float targetBtnY = 0f;
    private boolean hasCustomTarget = false;

    // ความเร็วแยกแกนของโหมดมุมมอง
    private float viewSensX = 1f;
    private float viewSensY = 1f;
    private float viewSensYDown = 1f; // [Y-DOWN] ความไวแกน Y ตอนเมาส์ขยับลง (dy > 0); viewSensY = ตอนขยับขึ้น

    // ===== ระบบสบัดเมาส์: คงที่ / บิต =====
    // true = ระบบบิต (เฉพาะ VIP) / false = ระบบคงที่ (โซนความเร็วคงที่ ทั้ง X และ Y)
    // ค่าเริ่มต้น = คงที่ เพราะ MouseController ใหม่เริ่มที่ล็อค VIP เสมอ
    private volatile boolean viewFlickAccel = false;

    // [ต้นฉบับ] ความไวแกน X ของโหมดคงที่ = horizontalSensitivity / 500 (tb2: G6 = V1/500, หลังสลับ gga.c = n6/500)
    // ใช้เฉพาะเมื่อ X_DIST_MODEL == 3 และ X_USE_ORIG_SENS = true (แกน Y ไม่เกี่ยว)
    private static final boolean X_USE_ORIG_SENS = true;
    private volatile float xOrigSens = 350f / 500f; // ค่าเริ่มต้น V1 = 350 -> 0.7

    // true = โมเดล 3 ใช้ผลรวม dx ดิบของเฟรม (sumDx) ข้ามฟิลเตอร์/StraightLine/เพดาน เหมือนต้นฉบับ (rs6 รวม REL_X ดิบ -> po1 -> xc3.c)
    // false = ใช้ dx ที่ผ่านฟิลเตอร์แล้ว (นุ่มกว่า แต่ต่างจากต้นฉบับ) ยังคงเพดาน MAX_FRAME_DELTA_X เพื่อกันค่าพุ่ง
    private static final boolean X_YC3_RAW_INPUT = true;

    // เรียกด้วยค่า config ตรงๆ: ปกติ = mainview:horizontalSensitivity (350), หลังสลับความไว = horizontalSensitivityAfterSwitch (300)
    public void setViewXOriginalSens(int horizontalSensitivity) {
        this.xOrigSens = horizontalSensitivity / 500f;
    }

    // [ต้นฉบับ] แกน Y ของโหมดคงที่ = ใช้ dy ดิบของเฟรม (rs6 -> po1 -> xc3.c -> pw7) x (verticalSensitivity / 500)
    // (tb2: R(l6/500) -> H6, หลังสลับความไว gga.d = o6/500) ความไวขึ้น/ลงเท่ากัน ไม่คูณ gain ไม่มีสูตรชะลอนอกจอ
    // ยังไม่เรียก setViewYOriginalSens() = ใช้สูตรเดิมของโปรเจกต์ตามเดิม (ไม่เปลี่ยนค่าที่ผู้ใช้เคยจูนไว้)
    // ถ้าเปิด Straight Line Correction แกน Y (VIP) จะใช้ dy ที่ผ่าน SLC แต่คูณความไวต้นฉบับ
    // แยกแกน Y ขึ้น/ลงยังใช้ได้: ตอนขยับลงใช้ yOrigSensDown ถ้ากำหนดไว้ ไม่งั้นใช้อัตราส่วน viewSensYDown / viewSensY
    // ที่ตั้งผ่าน setViewSensitivity(sx, sy, syDown) เหมือนเดิม (ตั้งขึ้น = ลง ก็ได้ตัวคูณ 1.0 เท่ากัน)
    private static final boolean Y_USE_ORIG_SENS = true;
    private volatile float yOrigSens = -1f;
    private volatile float yOrigSensDown = -1f;

    // เรียกด้วยค่า config ตรงๆ: ปกติ = mainview:verticalSensitivity, หลังสลับความไว = verticalSensitivityAfterSwitch
    public void setViewYOriginalSens(int verticalSensitivity) {
        this.yOrigSens = verticalSensitivity / 500f;
        this.yOrigSensDown = -1f; // ลง = ตามอัตราส่วนของ setViewSensitivity
    }

    // แยกความไวแกน Y ขึ้น/ลงแบบกำหนดค่า config ตรงๆ
    public void setViewYOriginalSens(int verticalSensitivityUp, int verticalSensitivityDown) {
        this.yOrigSens = verticalSensitivityUp / 500f;
        this.yOrigSensDown = verticalSensitivityDown / 500f;
    }

    // [เลิกใช้] เก็บ setter ไว้กันพรีเซ็ตเก่าพัง (ไม่มีผล)
    private volatile float lockMaxV = 0.8f;

    // ระบบบิต: เริ่มเร่งเมื่อเร็วเกินค่านี้ (px/ms)
    private volatile float bitRef = 0.8f;
    // ระบบบิต: แรงเร่ง 0 = ไม่เร่งเพิ่ม
    private volatile float bitGain = 0f;
    // ระบบบิต: ตัวคูณสูงสุด
    private volatile float bitMax = 4.0f;

    // ===== ความไวแกน X / Y ของระบบบิต (แยกจากระบบคงที่) =====
    // หน่วยเดียวกับหน้าตั้งค่า เช่น 350 / 0 = ใช้ค่าเดียวกับระบบคงที่
    private static final int BIT_SENS_X = 0;
    private static final int BIT_SENS_Y = 0;

    // ===== จุดเริ่มเร่งตอนสบัด (ระบบบิต) =====
    private static final float BIT_START_SCALE = 2.0f; // มาก = ต้องสบัดแรงกว่าถึงเริ่มเร่ง
    private static final float BIT_TAU_MS = 25f;       // ความนุ่มตอนไล่ความเร็ว
    private static final float BIT_IDLE_MS = 80f;      // หยุดนานเกินนี้ = เริ่มหันใหม่
    private float bitSpeed = 0f;

    private long lastMoveNs = 0;

    // [ฟีเจอร์ล็อค VIP] ไม่ใช่ VIP = บังคับโหมดคงที่เสมอ (ไม่ใช่แค่ไม่ยอมเปลี่ยนค่า)
    public void setViewFlickAccel(boolean on) {
        viewFlickAccel = vipUnlocked && on;
    }
    public void toggleViewFlickAccel() {
        viewFlickAccel = vipUnlocked && !viewFlickAccel;
    }
    public boolean isViewFlickAccel() { return viewFlickAccel; }
    public void setLockMaxV(float v) {
        if (!vipUnlocked) return;
        lockMaxV = Math.max(0.05f, v);
    }
    // [ฟีเจอร์ล็อค VIP] ไม่ปลดล็อค = ไม่ยอมเปลี่ยน bitGain ออกจาก 0 (ไม่มีแรงเร่งสบัดเพิ่ม)
    public void setBitParams(float ref, float gain, float max) {
        bitRef = Math.max(0.05f, ref);
        bitGain = vipUnlocked ? Math.max(0f, gain) : 0f;
        bitMax = Math.max(1f, max);
    }

    private final MouseEventListener eventListener;

    public interface MouseEventListener {
        boolean onMouseClickUI(float x, float y, int action);
        void onRightClick();
        boolean onKeyEvent(KeyEvent event);
        // แจ้งเมื่อ window เสียโฟกัส เพื่อปล่อย D-Pad ไม่ให้ค้าง
        void onWindowFocusLost();
        // กดคลิกซ้ายลง ตอนล็อคเมาส์ (โหมดมุมมอง)
        void onMouseLockedLeftDown();
        // ปล่อยคลิกซ้าย ตอนล็อคเมาส์
        void onMouseLockedLeftUp();
        // [เพิ่ม] ปุ่มเสริมของเมาส์: 60003 = กลาง, 60004 = ข้างหลัง, 60005 = ข้างหน้า
        void onMouseExtraButton(int code, boolean down);
        // [เพิ่ม] ลูกกลิ้งเมาส์เลื่อนขึ้น/ลง: amount > 0 = เลื่อนขึ้น (ล้อหมุนไปข้างหน้า), < 0 = เลื่อนลง
        void onMouseScroll(float amount);
    }

    public MouseController(Context context, WindowManager windowManager, float maxWidth, float maxHeight, int cursorSize, float sensitivity, MouseEventListener listener) {
        this.context = context;
        this.windowManager = windowManager;
        this.maxScreenWidth = maxWidth;
        this.maxScreenHeight = maxHeight;
        this.cursorSize = cursorSize;
        this.mouseSensitivity = sensitivity;
        this.eventListener = listener;

        this.targetBtnX = maxWidth * 0.79f;
        this.targetBtnY = maxHeight * 0.55f;
        this.hasCustomTarget = true;

        initView();
    }

    public void setTargetButtonPosition(float x, float y) {
        this.targetBtnX = x;
        this.targetBtnY = y;
        this.hasCustomTarget = true;
    }

    // ความชันของค่าความไว (1.0 = เส้นตรง)
    private static final float VIEW_SENS_CURVE = 1.0f;
    private static final float VIEW_SENS_PIVOT_X = 0.02f;
    private static final float VIEW_SENS_PIVOT_Y = 0.04f;

    // ตัวคูณความเร็วโหมดมุมมอง แยกแกน X / Y
    private static final float VIEW_SPEED_SCALE_X = 0.35f;
    private static final float VIEW_SPEED_SCALE_Y = 0.35f;

    private float softenViewSens(float s, float pivot, float scale) {
        if (s <= 0f) return 0f;
        return (float) (pivot * Math.pow(s / pivot, VIEW_SENS_CURVE)) * scale;
    }

    public void setViewSensitivity(float sx, float sy) {
        setViewSensitivity(sx, sy, sy); // ไม่ได้แยก = ลงเท่ากับขึ้น (พฤติกรรมเดิม)
    }

    // [Y-DOWN] syDown = ความไวแกน Y ตอนเลื่อนเมาส์ลง
    public void setViewSensitivity(float sx, float sy, float syDown) {
        this.viewSensX = softenViewSens(sx, VIEW_SENS_PIVOT_X, VIEW_SPEED_SCALE_X);
        this.viewSensY = softenViewSens(sy, VIEW_SENS_PIVOT_Y, VIEW_SPEED_SCALE_Y);
        this.viewSensYDown = softenViewSens(syDown, VIEW_SENS_PIVOT_Y, VIEW_SPEED_SCALE_Y);
    }

    // ตั้งความถี่ส่งตำแหน่งของโหมดมุมมอง (Hz) 0 = ซิงค์กับเฟรมจอ
    // เรียกตรงๆ = กำหนดเอง (ปิดโหมด Auto)
    public void setViewHz(int hz) {
        autoHz = false;
        applyViewHz(hz);
    }

    private void applyViewHz(int hz) {
        int newHz = (hz <= 0) ? 0 : Math.max(30, Math.min(1000, hz));
        if (newHz == this.viewInjectHz) return;
        // สลับโหมดส่ง (Hz <-> ซิงค์เฟรม) ต้องเคลียร์งานที่นัดไว้ของโหมดเก่าก่อน
        cancelViewInject();
        this.viewInjectHz = newHz;
    }

    // [แก้ข้อ 4] โหมด Auto: ความถี่ส่ง = 2 เท่าของรีเฟรชเรตจอ (60->120, 120->240, 144->288)
    // เกมอ่านตำแหน่งนิ้วต่อเฟรมเดียว ~2 เท่าของเฟรมเรตได้ผลเกือบเต็มโดยไม่เปลือง CPU แบบ 1000Hz
    // อัปเดตซ้ำตอน resume() และตอนเข้าโหมดมุมมอง เผื่อจอสลับรีเฟรชเรตเอง / เรียก setViewHz(n) = กลับเป็นกำหนดเอง
    private boolean autoHz = false;

    public void setViewHzAuto() {
        autoHz = true;
        updateAutoHz();
    }

    @SuppressWarnings("deprecation")
    private void updateAutoHz() {
        if (!autoHz) return;
        float rr = 60f;
        try {
            rr = windowManager.getDefaultDisplay().getRefreshRate();
        } catch (Throwable ignored) {}
        if (rr < 30f || rr > 500f) rr = 60f;
        applyViewHz(Math.round(rr * 2f));
    }

    // [แก้] รีคอย์: ขยับนิ้วเสมือนของโหมดมุมมองแบบสัมพัทธ์ (เรียกจาก main thread)
    // - ไม่ยกนิ้ว และปล่อยให้ลอยเลยขอบจอได้ (จำกัดแค่ ±limit)
    // - ถ้านิ้วเสมือนหลุดไปแล้ว (token = 0 หรือไม่ได้กดอยู่จริง) ให้วางกลับที่ตำแหน่งล่าสุดแทนที่จะทิ้ง MOVE เงียบๆ
    public void injectMove(float dx, float dy) {
        if (destroyed || isPaused || !isMouseMode) return;

        if (mouseMoveToken == 0 || !TouchSimulator.isPointerDown(2)) {
            // วางกลับ "ตรงตำแหน่งเดิม" (บีบเข้าจอเฉพาะตอน DOWN) ไม่ใช่จุดสุ่ม
            // [EDGE FIX] วางนิ้วใหม่ในโซนปลอดภัย ไม่ใช่แถวพิกเซลขอบจอ (ขอบล่าง = ท่าทางกลับหน้าโฮม, ขอบบน = ลากแถบแจ้งเตือน)
            float sx = (float) Math.max(maxScreenWidth * DOWN_SAFE_X_MIN, Math.min(maxScreenWidth * DOWN_SAFE_X_MAX, viewX));
            float sy = (float) Math.max(maxScreenHeight * DOWN_SAFE_Y_MIN, Math.min(maxScreenHeight * DOWN_SAFE_Y_MAX, viewY));
            mouseMoveToken = TouchSimulator.simulateDown(2, Math.round(sx), Math.round(sy));
            if (mouseMoveToken == 0) return;
            viewX = sx;
            viewY = sy;
            anchorX = sx;
        }

        viewX += dx;
        viewY += dy;
        recoilOffX += dx;
        recoilOffY += dy;

        final double yLim = maxScreenHeight * VIEW_Y_LIMIT_SCREENS;
        if (viewY < -yLim) viewY = -yLim;
        else if (viewY > maxScreenHeight + yLim) viewY = maxScreenHeight + yLim;

        final double xLim = maxScreenWidth * VIEW_X_LIMIT_SCREENS;
        if (viewX < -xLim) viewX = -xLim;
        else if (viewX > maxScreenWidth + xLim) viewX = maxScreenWidth + xLim;

        scheduleViewInject();
    }

    // [แก้] ปล่อยปุ่มยิง: ไม่ยกนิ้ว ไม่วางใหม่ (กันไปแตะปุ่มอื่นในเกม) แค่รีเซ็ตตัวนับ
    public void endRecoil() {
        recoilOffX = 0;
        recoilOffY = 0;
    }

    public String dbg() {
        return "tok=" + mouseMoveToken + " vx=" + (int) viewX + " vy=" + (int) viewY
                + " mm=" + isMouseMode + " paused=" + isPaused;
    }

    private void initView() {
        mouseLockView = new FrameLayout(context) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (eventListener != null && eventListener.onKeyEvent(event)) {
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }

            // ทวงคืน focus + pointer capture ทันทีที่ window ได้โฟกัสกลับมา
            @Override
            public void onWindowFocusChanged(boolean hasWindowFocus) {
                super.onWindowFocusChanged(hasWindowFocus);
                if (destroyed || isPaused) return;
                if (hasWindowFocus) {
                    if (typingMode) return;
                    forceAttempts = 0;
                    requestCaptureFast();
                } else if (eventListener != null) {
                    eventListener.onWindowFocusLost();
                }
            }

            // [ใหม่] capture หลุดเมื่อไหร่ ขอคืนทันที (ไม่รอรอบตรวจ)
            @Override
            public void onPointerCaptureChange(boolean hasCapture) {
                super.onPointerCaptureChange(hasCapture);
                setUnbufferedSource(hasCapture);
                if (!hasCapture && !destroyed && !isPaused && !typingMode) {
                    requestCaptureFast();
                }
            }
        };
        mouseLockView.setBackgroundColor(Color.parseColor("#01000000"));

        cursorX = maxScreenWidth / 2f;
        cursorY = maxScreenHeight / 2f;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            mouseLockView.setFocusable(true);
            mouseLockView.setFocusableInTouchMode(true);

            mouseLockView.setOnCapturedPointerListener((v, e) -> {
                if (!isPaused && !destroyed) handlePointerEvent(e);
                return true;
            });
        }

        mouseLockParams = new WindowManager.LayoutParams(
                LOCK_WINDOW_TINY ? LOCK_WINDOW_TINY_PX : WindowManager.LayoutParams.MATCH_PARENT,
                LOCK_WINDOW_TINY ? LOCK_WINDOW_TINY_PX : WindowManager.LayoutParams.MATCH_PARENT,
                getOverlayType(),
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE |
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN |
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS |
                // ไม่ให้ IME มาดัก/แปลงคีย์ก่อนถึง dispatchKeyEvent
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
                PixelFormat.TRANSLUCENT
        );
        mouseLockParams.gravity = Gravity.TOP | Gravity.START;
        mouseLockParams.x = 0;
        mouseLockParams.y = 0;
        applyNoInsets(mouseLockParams);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            mouseLockParams.alpha = MOUSE_LOCK_ALPHA;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            mouseLockParams.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }

        windowManager.addView(mouseLockView, mouseLockParams);

        cursorLayer = new FrameLayout(context);
        // ขนาดหน้าต่างเคอร์เซอร์ = ขนาดจอจริงเป๊ะๆ
        cursorLayerParams = new WindowManager.LayoutParams(
                Math.round(maxScreenWidth), Math.round(maxScreenHeight),
                getOverlayType(),
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE |
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE |
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN |
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
        );
        cursorLayerParams.gravity = Gravity.TOP | Gravity.START;
        cursorLayerParams.x = 0;
        cursorLayerParams.y = 0;
        applyNoInsets(cursorLayerParams);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            cursorLayerParams.alpha = CURSOR_LAYER_ALPHA;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            cursorLayerParams.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        windowManager.addView(cursorLayer, cursorLayerParams);

        mouseLockView.post(() -> {
            if (!isPaused && !destroyed) setMouseMode(false);
        });

        // [แก้ เคอร์เซอร์ไม่ขึ้นตอนเข้าเกม] สร้างและแสดงเคอร์เซอร์ทันที ไม่รอ post ด้านบน
        ensureCursorView();
        if (customCursorView != null) {
            customCursorView.setTranslationX(cursorX - hotX);
            customCursorView.setTranslationY(cursorY - hotY);
            customCursorView.setVisibility(View.VISIBLE);
        }
    }

    private int getOverlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ?
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE;
    }

    // ไม่ให้ระบบหักพื้นที่แถบสถานะ/แถบปุ่มออกจากหน้าต่าง (Android 11+)
    private void applyNoInsets(WindowManager.LayoutParams p) {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                p.setFitInsetsTypes(0);
                p.setFitInsetsSides(0);
            } catch (Throwable ignored) {}
        }
    }

    // ปรับขนาดหน้าต่างเคอร์เซอร์ให้ตรงกับจอจริง
    private void updateOverlaySizes() {
        try {
            if (windowManager == null) return;
            if (cursorLayer != null && cursorLayerParams != null && cursorLayer.getParent() != null) {
                cursorLayerParams.width = Math.round(maxScreenWidth);
                cursorLayerParams.height = Math.round(maxScreenHeight);
                windowManager.updateViewLayout(cursorLayer, cursorLayerParams);
            }
        } catch (Exception ignored) {}
    }

    // ขนาดจอจริงเปลี่ยนได้ (หมุนจอ ฯลฯ)
    @SuppressWarnings("deprecation")
    public void refreshScreenSize() {
        try {
            if (windowManager == null) return;
            android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
            windowManager.getDefaultDisplay().getRealMetrics(dm);
            float w = dm.widthPixels;
            float h = dm.heightPixels;
            if (w <= 0 || h <= 0) return;

            // ยอมรับความต่างเล็กน้อย (<2px ต่อแกน) ว่าเป็น noise
            if (Math.abs(w - maxScreenWidth) < 2f && Math.abs(h - maxScreenHeight) < 2f) return;

            float sx = (maxScreenWidth > 0) ? w / maxScreenWidth : 1f;
            float sy = (maxScreenHeight > 0) ? h / maxScreenHeight : 1f;
            maxScreenWidth = w;
            maxScreenHeight = h;
            updateOverlaySizes();

            targetBtnX *= sx; targetBtnY *= sy;
            cursorX = Math.max(0f, Math.min(w - 1, cursorX * sx));
            cursorY = Math.max(0f, Math.min(h - 1, cursorY * sy));
            viewX *= sx; viewY *= sy;

            // ปล่อยนิ้วเมาส์ที่ค้างอยู่ตำแหน่งเก่า ครั้งหน้าจะ DOWN ใหม่ในพิกัดที่ถูกต้อง
            if (mouseMoveToken != 0) {
                TouchSimulator.simulateUp(mouseMoveToken, 2, Math.round((float) (viewX / sx)), Math.round((float) (viewY / sy)));
                mouseMoveToken = 0;
            }
        } catch (Exception ignored) {}
    }

    public void pause() {
        if (isPaused) return;
        isPaused = true;
        cancelViewInject();
        injectHandler.removeCallbacks(captureRunnable);
        releaseMouseState();
        if (mouseLockView != null) {
            mouseLockView.setVisibility(View.GONE);
            if (cursorLayer != null) cursorLayer.setVisibility(View.GONE);
            mouseLockView.post(() -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    mouseLockView.releasePointerCapture();
                }
                mouseLockView.clearFocus();
            });
        }
    }

    public void resume() {
        if (destroyed) return;
        if (!isPaused) {
            checkAndRegainFocus();
            return;
        }
        isPaused = false;
        focusMissCount = 0;
        captureForceCount = 0;
        refreshScreenSize();
        updateAutoHz();
        if (mouseLockView != null) {
            mouseLockView.setVisibility(View.VISIBLE);
            if (cursorLayer != null) cursorLayer.setVisibility(isMouseMode ? View.GONE : View.VISIBLE); // [PATCH C]
            // [แก้] ถ้าอยู่โหมดเคอร์เซอร์ปกติ ให้ตัวเคอร์เซอร์โผล่ทันทีเมื่อกลับเข้าเกม
            if (!isMouseMode && !typingMode && customCursorView != null) {
                customCursorView.setVisibility(View.VISIBLE);
            }
            // เริ่มตัวเฝ้า capture ใหม่ (ถูกหยุดตอน pause)
            if (!typingMode) mouseLockView.post(this::requestCaptureFast);
        }
    }

    public void checkAndRegainFocus() {
        if (destroyed || typingMode || mouseLockView == null || isPaused
                || mouseLockView.getVisibility() != View.VISIBLE) return;

        refreshScreenSize();

        boolean ok;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ok = mouseLockView.hasPointerCapture();
        } else {
            ok = mouseLockView.isFocused();
        }

        if (ok) {
            focusMissCount = 0;
            forceAttempts = 0;
            return;
        }

        // window ได้โฟกัสอยู่แล้วแต่ capture ยังไม่ติด: ขอ capture เฉยๆ
        if (mouseLockView.hasWindowFocus()) {
            focusMissCount = 0;
            mouseLockView.post(this::requestCaptureFast);
            return;
        }

        focusMissCount++;
        long nowMs = android.os.SystemClock.uptimeMillis();
        // บังคับโฟกัสใหม่: หลุดต่อเนื่อง 2 รอบ ห่างกันอย่างน้อย 1.5 วิ และไม่เกิน 10 ครั้ง (รีเซ็ตเมื่อ capture ติด)
        if (focusMissCount >= 2 && forceAttempts < FORCE_REFOCUS_MAX_ATTEMPTS
                && nowMs - lastForceTime > FORCE_REFOCUS_MIN_GAP_MS) {
            focusMissCount = 0;
            forceAttempts++;
            lastForceTime = nowMs;
            forceWindowRefocus();
        } else {
            mouseLockView.post(this::requestCaptureFast);
        }
    }

    private void forceWindowRefocus() {
        try {
            if (mouseLockParams == null || windowManager == null || mouseLockView == null) return;
            mouseLockParams.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            windowManager.updateViewLayout(mouseLockView, mouseLockParams);

            mouseLockView.post(() -> {
                try {
                    if (destroyed || isPaused || typingMode) return;
                    mouseLockParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                    windowManager.updateViewLayout(mouseLockView, mouseLockParams);
                    mouseLockView.requestFocus();
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        mouseLockView.requestPointerCapture();
                    }
                } catch (Exception ignored) {}
            });
        } catch (Exception ignored) {}
    }

    // ส่งตำแหน่งนิ้วเสมือนของโหมดมุมมอง
    // Hz = 0: ซิงค์เฟรมจอ (ส่ง 1 ครั้งต่อเฟรม ผ่าน Choreographer)
    // Hz > 0: ส่งทันทีถ้าพ้น interval แล้ว (leading) ถ้ายังไม่พ้นให้นัดส่งตำแหน่งล่าสุดตอนครบ interval (trailing)
    // หมายเหตุ: TouchSimulator มีเธรดส่งของตัวเอง (และรวม MOVE ที่ค้างให้) เรียกจาก main thread ได้เลย ไม่ต้องมีเธรดซ้อน
    private void scheduleViewInject() {
        if (VIEW_HZ_BYPASS) {
            if (injectScheduled) {
                injectHandler.removeCallbacks(injectRunnable);
                injectScheduled = false;
            }
            doViewInject();
            return;
        }
        if (viewInjectHz <= 0) {
            if (!frameQueued) {
                try {
                    frameQueued = true;
                    Choreographer.getInstance().postFrameCallback(frameCb);
                } catch (Exception e) {
                    // ไม่มี Looper/Choreographer ให้ใช้ -> ส่งทันที
                    frameQueued = false;
                    doViewInject();
                }
            }
            return;
        }

        // Hz >= 1000 = ส่งทันทีทุก event ไม่รอ interval (เหมือนต้นฉบับ po1 -> xc3 -> jua.m ที่ไม่มีระบบ Hz)
        if (viewInjectHz >= 1000) {
            if (injectScheduled) {
                injectHandler.removeCallbacks(injectRunnable);
                injectScheduled = false;
            }
            doViewInject();
            return;
        }

        long intervalNs = 1_000_000_000L / viewInjectHz;
        long waitNs = lastInjectNs + intervalNs - System.nanoTime();

        if (waitNs <= 0) {
            if (injectScheduled) {
                injectHandler.removeCallbacks(injectRunnable);
                injectScheduled = false;
            }
            doViewInject();
        } else if (!injectScheduled) {
            // [แก้ข้อ 1] ปัดเวลารอ "ลง" เป็น ms (เดิมปัดขึ้น: 240Hz = 4.17ms กลายเป็น 5ms ~ 200Hz)
            // ไม่คลาดสะสม เพราะ doViewInject เดินตามตาราง lastInjectNs + interval อยู่แล้ว (ส่งเร็วกว่าตารางไม่เกิน 1ms)
            injectScheduled = true;
            injectHandler.postDelayed(injectRunnable, Math.max(1L, waitNs / 1_000_000L));
        }
    }

    private void doViewInject() {
        injectScheduled = false;
        if (destroyed || isPaused || !isMouseMode || mouseMoveToken == 0) return;

        // เดินตามตารางเวลาคงที่ (lastInjectNs + interval) ถ้าช้าเกิน 2 interval ค่อยซิงค์เวลาใหม่
        long now = System.nanoTime();
        long intervalNs = viewInjectHz > 0 ? 1_000_000_000L / viewInjectHz : 0L;
        lastInjectNs = (intervalNs == 0L || now - lastInjectNs > intervalNs * 2)
                ? now
                : lastInjectNs + intervalNs;

        // ส่งพิกัดทศนิยม ไม่ปัดเป็นพิกเซลเต็ม
        TouchSimulator.simulateMoveF(mouseMoveToken, 2, (float) viewX, (float) viewY);
    }

    private void handlePointerEvent(MotionEvent e) {
        // ตรวจปุ่มขวาจากการเปลี่ยนของ buttonState ในทุก event
        boolean secNow = (e.getButtonState() & MotionEvent.BUTTON_SECONDARY) != 0;
        if (secNow && !prevSecondary && !rightDown) {
            rightDown = true;
            eventListener.onRightClick();
        }
        if (!secNow) rightDown = false;
        prevSecondary = secNow;

        // [เพิ่ม] ปุ่มเสริม: กลาง / ข้างหลัง / ข้างหน้า แยกออกจากคลิกซ้าย
        final int bs = e.getButtonState();
        boolean backNow = (bs & MotionEvent.BUTTON_BACK) != 0;
        boolean fwdNow  = (bs & MotionEvent.BUTTON_FORWARD) != 0;
        boolean midNow  = (bs & MotionEvent.BUTTON_TERTIARY) != 0;
        if (backNow != prevBack) { prevBack = backNow; eventListener.onMouseExtraButton(60004, backNow); }
        if (fwdNow  != prevFwd)  { prevFwd  = fwdNow;  eventListener.onMouseExtraButton(60005, fwdNow); }
        if (midNow  != prevMid)  { prevMid  = midNow;  eventListener.onMouseExtraButton(60003, midNow); }

        // [เพิ่ม] ลูกกลิ้งเมาส์เลื่อนขึ้น/ลง (ไม่เกี่ยวกับปุ่มกด เลยเช็กแยกก่อนเข้า switch หลัก)
        if (e.getActionMasked() == MotionEvent.ACTION_SCROLL) {
            float sv = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
            if (sv != 0f) eventListener.onMouseScroll(sv);
            return;
        }

        // จับปุ่มซ้ายจากการเปลี่ยนของ buttonState (กดซ้ายตอนขวายังค้างอยู่)
        boolean priNow = (e.getButtonState() & MotionEvent.BUTTON_PRIMARY) != 0;
        int act0 = e.getActionMasked();
        if (isMouseMode && act0 != MotionEvent.ACTION_DOWN && act0 != MotionEvent.ACTION_BUTTON_PRESS
                && act0 != MotionEvent.ACTION_UP && act0 != MotionEvent.ACTION_BUTTON_RELEASE) {
            if (priNow && !prevPrimary && !pressing) {
                pressing = true;
                eventListener.onMouseLockedLeftDown();
            } else if (!priNow && prevPrimary && pressing) {
                pressing = false;
                eventListener.onMouseLockedLeftUp();
            }
        }
        prevPrimary = priNow;

        // ปล่อยสถานะคลิกขวาเมื่อปุ่มขวาไม่ได้ถูกกดแล้ว
        int act = e.getActionMasked();
        if (rightDown && act != MotionEvent.ACTION_DOWN && act != MotionEvent.ACTION_BUTTON_PRESS
                && (e.getButtonState() & MotionEvent.BUTTON_SECONDARY) == 0) {
            rightDown = false;
        }

        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                float sumDx = e.getX();
                float sumDy = e.getY();
                for (int h = 0; h < e.getHistorySize(); h++) {
                    sumDx += e.getHistoricalX(h);
                    sumDy += e.getHistoricalY(h);
                }

                float speed = (float) Math.hypot(sumDx, sumDy);
                // โหมดมุมมอง: ความเร็วคงที่ไม่มีความเร่ง / โหมดเคอร์เซอร์ปกติ: มีความเร่งเหมือนเดิม
                float gain = isMouseMode
                        ? mouseSensitivity
                        : mouseSensitivity * (0.5f + Math.min(speed, 1f) * 0.0625f);

                if (isMouseMode) {
                    // [แก้] ไม่วางนิ้วใหม่ระหว่างใช้งาน:
                    // - วางใหม่เฉพาะตอนไม่มีนิ้วเลย (token = 0) หรือ TouchSimulator ล้างนิ้วทิ้งนานเกิน
                    //   LOST_POINTER_STREAK_LIMIT MOVE ติดกัน (สะดุดชั่วคราวไม่นับ)
                    // - วางที่ "ตำแหน่งปัจจุบัน" (บีบเข้าจอเฉพาะตอน DOWN) ทั้งระบบคงที่และระบบบิต ไม่เด้งกลับจุดเริ่มต้น
                    boolean tokenGone = mouseMoveToken == 0;
                    // [FIX] ตรวจนิ้วมุมมองเสมอ แม้ตอนกดยิงค้าง (เดิมข้ามตอน pressing ทำให้ลากไม่ขึ้นถ้านิ้วหลุด)
                    // ตอน pressing ใช้ลิมิตต่ำ (3 MOVE) เพื่อวางกลับเร็ว
                    boolean reportedUp = !tokenGone && !TouchSimulator.isPointerDown(2);
                    if (reportedUp) {
                        lostPointerStreak++;
                    } else {
                        lostPointerStreak = 0;
                    }
                    final int lostLimit = pressing ? 3 : LOST_POINTER_STREAK_LIMIT;
                    if (tokenGone || lostPointerStreak >= lostLimit) {
                        lostPointerStreak = 0;
                        // [EDGE FIX] วางนิ้วใหม่ในโซนปลอดภัย ไม่ใช่ขอบจอ (กันท่าทางกลับหน้าโฮม/ลากแถบแจ้งเตือน)
                        viewX = Math.max(maxScreenWidth * DOWN_SAFE_X_MIN, Math.min(maxScreenWidth * DOWN_SAFE_X_MAX, viewX));
                        viewY = Math.max(maxScreenHeight * DOWN_SAFE_Y_MIN, Math.min(maxScreenHeight * DOWN_SAFE_Y_MAX, viewY));
                        mouseMoveToken = TouchSimulator.simulateDown(2, Math.round((float) viewX), Math.round((float) viewY));
                        anchorX = viewX;
                    }

                    // คำนวณ dt เสมอ เพื่อใช้ตรวจจับ "ช่วงเงียบ" ของระบบคงที่ด้วย
                    long nowNs = System.nanoTime();
                    float rawDt = lastMoveNs == 0 ? 8f : (nowNs - lastMoveNs) / 1_000_000f;
                    lastMoveNs = nowNs;
                    float dtMsFull = Math.max(1f, Math.min(1000f, rawDt));

                    // กันเหวี่ยงแรงเกินจนพิกัดกระโดดไกลในเฟรมเดียว
                    final float MAX_FRAME_DELTA = 1500f;
                    final float MAX_FRAME_DELTA_X = 1_000_000f;

                    // ตัวกรองสัญญาณเมาส์ (กรองก่อนเข้าสูตรความเร็วเดิม)
                    float inDx = sumDx, inDy = sumDy;
                    if (filterEnabled) {
                        applyMouseFilter(sumDx, sumDy, dtMsFull);
                        inDx = fOut[0];
                        inDy = fOut[1];
                    }
                    float dx = Math.max(-MAX_FRAME_DELTA_X, Math.min(MAX_FRAME_DELTA_X, inDx));
                    float dy = Math.max(-MAX_FRAME_DELTA, Math.min(MAX_FRAME_DELTA, inDy));

                    // Straight Line Correction (ทั้งแกน X และ Y) ใช้ได้ทั้งระบบคงที่และระบบบิต
                    applyStraightLine(dx, dy, dtMsFull);
                    dx = slcOut[0];
                    dy = slcOut[1];

                    // ระบบคงที่เท่านั้น: event แรกหลัง "ช่วงเงียบ" บีบให้เท่าเพดาน (ไม่ทิ้งทั้งก้อน)
                    if (dtMsFull > POST_GAP_MS) {
                        float capPx = POST_GAP_MAX_V * Math.min(dtMsFull, POST_GAP_CAP_DT_MS);
                        dx = Math.max(-capPx, Math.min(capPx, dx));
                        // [แก้อาการหน่วงแกน Y] ไม่บีบ dy: แกน X ข้ามเพดานนี้อยู่แล้ว (ใช้ sumDx ดิบ) และต้นฉบับ
                        // (xc3 -> pw7) ก็ไม่บีบ ทำให้ Y ช้ากว่า X ตอนเริ่มขยับหลังหยุดนิ่ง >150ms
                    }

                    // ระบบคงที่เท่านั้น: เพดานความเร็วดิบ (ตอนนี้ปิดอยู่ = 0)
                    {
                        final float capDt = Math.max(CONST_CAP_DT_MIN_MS, Math.min(dtMsFull, CONST_CAP_DT_MAX_MS));
                        if (CONST_MAX_RAW_SPEED_X > 0f) {
                            final float capRawX = CONST_MAX_RAW_SPEED_X * capDt;
                            dx = Math.max(-capRawX, Math.min(capRawX, dx));
                        }
                        if (CONST_MAX_RAW_SPEED_Y > 0f) {
                            final float capRawY = CONST_MAX_RAW_SPEED_Y * capDt;
                            dy = Math.max(-capRawY, Math.min(capRawY, dy));
                        }
                    }

                    // บิต: ตัวเร่งแกน X อย่างเดียว อย่างอื่นเหมือนโหมดคงที่
                    float bitK = 1f;
                    if (viewFlickAccel && bitGain > 0f) {
                        float dtMs = Math.max(1f, Math.min(32f, dtMsFull));
                        // วัดความเร็วจากค่าความไวที่ใช้หมุนจริง
                        final float sx = (X_DIST_MODEL == 3 && X_USE_ORIG_SENS)
                                ? (BIT_SENS_X > 0 ? BIT_SENS_X / 500f : xOrigSens)
                                : gain * viewSensX * CONST_X_SPEED_SCALE;
                        float fvx = Math.abs(dx * sx) / dtMs;
                        if (dtMsFull > BIT_IDLE_MS) {
                            bitSpeed = 0f; // ครั้งแรกที่เริ่มหัน = ค่าแกน X ตรงๆ
                        } else {
                            bitSpeed += (fvx - bitSpeed) * (dtMs / (dtMs + BIT_TAU_MS));
                        }
                        final float start = bitRef * BIT_START_SCALE;
                        if (bitSpeed > start) {
                            bitK = Math.min(bitMax, 1f + bitGain * (bitSpeed / start - 1f));
                        }
                    }

                    // ใช้โซนความเร็วคงที่เสมอ
                    final boolean useZone = true;

                    // ขอให้ระบบส่ง event เมาส์มาทันที ไม่รอรวมตามเฟรม
                    requestUnbufferedForEvent(e);

                    if (useZone) {
                        // ===== โซนความเร็วคงที่ =====
                        // โมเดล 3 + X_USE_ORIG_SENS: ความไวแกน X ตามต้นฉบับ (V1/500) แทน gain*viewSensX*scale
                        // [แก้] เมื่อเปิด SLC แกน Y ใช้ dx ที่ผ่าน SLC (slcOut[0]) แทน sumDx ดิบ
                        // (เดิมแกน X ใช้ sumDx ดิบเสมอ ค่าที่ SLC แก้จึงถูกทิ้ง) ใช้ slcOut[0] เพื่อไม่ให้โดนเพดาน POST_GAP
                        final float dxIn = (X_DIST_MODEL == 3 && X_YC3_RAW_INPUT)
                                ? (slcYEnabled
                                        ? slcOut[0]
                                        : Math.max(-MAX_FRAME_DELTA_X, Math.min(MAX_FRAME_DELTA_X, sumDx)))
                                : dx;
                        final float mvX = ((X_DIST_MODEL == 3 && X_USE_ORIG_SENS)
                                ? dxIn * (viewFlickAccel && BIT_SENS_X > 0 ? BIT_SENS_X / 500f : xOrigSens)
                                : dx * gain * viewSensX * CONST_X_SPEED_SCALE) * bitK;

                        // แกน Y: ชะลอเฉพาะตอนนิ้วเสมือนอยู่นอกจอ
                        final boolean bitY = viewFlickAccel && BIT_SENS_Y > 0;
                        if (Y_USE_ORIG_SENS && (yOrigSens > 0f || bitY)) {
                            // แบบต้นฉบับ: dy ดิบ x (verticalSensitivity/500) เหมือนแกน X
                            // [แก้] ใช้ dy ที่ผ่าน SLC เมื่อเปิด SLC แกนใดแกนหนึ่ง (เดิมเช็คแค่ slcYEnabled ทำให้ SLC แกน X ไม่มีผลต่อ Y)
                            final float dyIn = (slcXEnabled || slcYEnabled)
                                    ? dy
                                    : Math.max(-1_000_000f, Math.min(1_000_000f, sumDy));
                            final float yDownRatio = viewSensY > 0f ? viewSensYDown / viewSensY : 1f;
                            final float yUp = bitY ? BIT_SENS_Y / 500f : yOrigSens;
                            final float yMul = dyIn > 0f
                                    ? (!bitY && yOrigSensDown > 0f ? yOrigSensDown : yUp * yDownRatio) // ลง
                                    : yUp;                                                             // ขึ้น
                            viewY += dyIn * yMul;
                        } else {
                            viewY += dy * gain * (dy > 0f ? viewSensYDown : viewSensY)
                                    * constOffscreenFactor((float) viewY, maxScreenHeight, CONST_OFFSCREEN_GAIN_Y);
                        }
                        if (VIEW_Y_FREE_IN_ZONE) {
                            final double yLim = maxScreenHeight * VIEW_Y_LIMIT_SCREENS;
                            if (viewY < -yLim) viewY = -yLim;
                            else if (viewY > maxScreenHeight + yLim) viewY = maxScreenHeight + yLim;
                        }

                        // แกน X ลากทะลุขอบจอได้
                        if (VIEW_X_FREE_IN_ZONE) {
                            viewX += mvX * xDistFactor(viewX, dxIn) // dx ดิบ (ก่อนคูณ sensitivity) ตรงกับต้นฉบับ po1 -> xc3.c
                                    * (X_DIST_MODEL == 3 ? 1f // โมเดล 3 (ต้นฉบับ xc3) ความไวในจอ/นอกจอใช้สูตรเดียวกันตามระยะ ไม่มีตัวหน่วงขอบจอ
                                       : constOffscreenFactor((float) viewX, maxScreenWidth, CONST_OFFSCREEN_GAIN_X));
                            final double xLim = maxScreenWidth * VIEW_X_LIMIT_SCREENS;
                            if (viewX < -xLim) viewX = -xLim;
                            else if (viewX > maxScreenWidth + xLim) viewX = maxScreenWidth + xLim;

                            // ถ้า Y ตั้งเป็นแบบเดิม (VIEW_Y_FREE_IN_ZONE = false) ให้ Y หลุดโซนแล้วยก-วางใหม่
                            if (!VIEW_Y_FREE_IN_ZONE) {
                                final float yTop = maxScreenHeight * ZONE_Y_MIN;
                                final float yBot = maxScreenHeight * ZONE_Y_MAX;
                                if (viewY < yTop || viewY > yBot) {
                                    final float yNew = viewY > yBot ? yTop + (yBot - yTop) * ZONE_RESTART
                                                                    : yBot - (yBot - yTop) * ZONE_RESTART;
                                    sendViewMoveClamped();
                                    recenterTo((float) Math.max(0.0, Math.min(maxScreenWidth - 1, viewX)), yNew);
                                }
                            }

                            scheduleViewInject();
                            break;
                        }

                        // ===== ใช้เฉพาะตอน VIEW_X_FREE_IN_ZONE = false (พฤติกรรมเดิมของแกน X) =====
                        final float zx0 = maxScreenWidth * ZONE_X_MIN, zx1 = maxScreenWidth * ZONE_X_MAX;
                        final float zy0 = maxScreenHeight * ZONE_Y_MIN, zy1 = maxScreenHeight * ZONE_Y_MAX;

                        final float restartRightX = Math.max(zx0, maxScreenWidth * DOWN_SAFE_X_MIN);
                        final float restartLeftX = Math.min(zx1, maxScreenWidth * DOWN_SAFE_X_MAX);

                        boolean yOut = !VIEW_Y_FREE_IN_ZONE && (viewY < zy0 || viewY > zy1);
                        final float newY = viewY > zy1 ? zy0 + (zy1 - zy0) * ZONE_RESTART
                                                       : zy1 - (zy1 - zy0) * ZONE_RESTART;

                        double remain = mvX;
                        for (int i = 0; i < MAX_ZONE_WRAPS && remain != 0.0; i++) {
                            double target = viewX + remain;
                            if (target >= zx0 && target <= zx1) {
                                viewX = target;
                                remain = 0.0;
                                break;
                            }
                            boolean toRight = target > zx1;
                            double edge = toRight ? zx1 : zx0;
                            remain -= (edge - viewX);
                            viewX = edge;

                            if (VIEW_Y_FREE_IN_ZONE) {
                                sendViewMoveRawY();
                                recenterTo(toRight ? restartRightX : restartLeftX, (float) viewY, true);
                            } else {
                                sendViewMoveClamped();
                                float ry = yOut ? newY : (float) viewY;
                                yOut = false;
                                recenterTo(toRight ? restartRightX : restartLeftX, ry);
                            }
                        }
                        if (remain != 0.0) {
                            double target = viewX + remain;
                            viewX = Math.max(zx0, Math.min(zx1, target));
                        }

                        if (yOut) {
                            sendViewMoveClamped();
                            recenterTo((float) viewX, newY);
                        }

                        scheduleViewInject();
                        break;
                    }

                    // ===== ระบบบิต / พฤติกรรมเดิม =====
                    viewX += dx * gain * viewSensX * factorX((float) viewX);
                    viewY += dy * gain * (dy > 0f ? viewSensYDown : viewSensY) * offscreenFactorY((float) viewY, maxScreenHeight, OFFSCREEN_GAIN_Y);

                    final float startX = hasCustomTarget ? targetBtnX : maxScreenWidth * 0.75f;
                    final float startY = hasCustomTarget ? targetBtnY : maxScreenHeight * 0.5f;

                    boolean needRecenter;
                    if (VIEW_ALLOW_OFFSCREEN) {
                        needRecenter = false;
                    } else {
                        viewX = Math.max(10f, Math.min(maxScreenWidth - 10f, viewX));
                        viewY = Math.max(10f, Math.min(maxScreenHeight - 10f, viewY));
                        needRecenter =
                                Math.abs(viewX - startX) > maxScreenWidth * VIEW_RANGE_X
                                || Math.abs(viewY - startY) > maxScreenHeight * VIEW_RANGE_Y
                                || viewX <= 40f || viewX >= maxScreenWidth - 40f
                                || viewY <= 40f || viewY >= maxScreenHeight - 40f;
                    }

                    if (needRecenter && !pressing) {
                        if (mouseMoveToken != 0) {
                            TouchSimulator.simulateUp(mouseMoveToken, 2, Math.round((float) viewX), Math.round((float) viewY));
                        }
                        viewX = startX;
                        viewY = startY;
                        mouseMoveToken = TouchSimulator.simulateDown(2, Math.round((float) viewX), Math.round((float) viewY));
                        anchorX = viewX;
                    } else {
                        scheduleViewInject();
                    }
                } else {
                    // ===== โหมดเคอร์เซอร์ปกติ =====
                    cursorX += sumDx * gain;
                    cursorY += sumDy * gain;
                    cursorX = Math.max(0f, Math.min(maxScreenWidth - 1, cursorX));
                    cursorY = Math.max(0f, Math.min(maxScreenHeight - 1, cursorY));

                    requestUnbufferedForEvent(e);

                    if (customCursorView != null) {
                        customCursorView.setTranslationX(cursorX - hotX);
                        customCursorView.setTranslationY(cursorY - hotY);
                    }

                    boolean uiHandled = eventListener.onMouseClickUI(cursorX, cursorY, MotionEvent.ACTION_MOVE);
                    if (!uiHandled && mouseMoveToken != 0) {
                        TouchSimulator.simulateMoveF(mouseMoveToken, 2, cursorX, cursorY);
                    }
                }
                break;

            case MotionEvent.ACTION_BUTTON_PRESS:
            case MotionEvent.ACTION_DOWN:
                // คลิกขวา: ถ้า actionButton ระบุปุ่มมาชัดเจน (เช่น ซ้าย) ให้ตัดสินจาก actionButton เท่านั้น
                final int ab = e.getActionButton();
                if (ab == MotionEvent.BUTTON_SECONDARY
                        || (ab == 0 && (e.getButtonState() & MotionEvent.BUTTON_SECONDARY) != 0)) {
                    if (!rightDown) {
                        rightDown = true;
                        eventListener.onRightClick();
                    }
                    break;
                }
                // [เพิ่ม] ปุ่มเสริม (กลาง/ข้างหลัง/ข้างหน้า) ห้ามนับเป็นคลิกซ้าย
                boolean extraBtn = ab == MotionEvent.BUTTON_BACK || ab == MotionEvent.BUTTON_FORWARD
                        || ab == MotionEvent.BUTTON_TERTIARY
                        || (ab == 0 && (e.getButtonState() & MotionEvent.BUTTON_PRIMARY) == 0
                                && (e.getButtonState() & (MotionEvent.BUTTON_BACK
                                    | MotionEvent.BUTTON_FORWARD | MotionEvent.BUTTON_TERTIARY)) != 0);
                if (extraBtn) break;
                // ล็อคเมาส์อยู่: กดซ้ายลง -> FloatingService กดค้างที่ปุ่มซึ่งตั้งเป็น MS_L
                if (isMouseMode) {
                    if (!pressing) {
                        pressing = true;
                        eventListener.onMouseLockedLeftDown();
                    }
                    break;
                }
                if (!isMouseMode && !pressing) {
                    pressing = true;
                    if (clickCursor != null) clickCursor.play(); // [CLICK CURSOR]
                    if (!eventListener.onMouseClickUI(cursorX, cursorY, MotionEvent.ACTION_DOWN)) {
                        mouseMoveToken = TouchSimulator.simulateDown(2, (int) cursorX, (int) cursorY);
                    }
                }
                break;

            case MotionEvent.ACTION_BUTTON_RELEASE:
            case MotionEvent.ACTION_UP:
                {
                    int rab = e.getActionButton();
                    if (rab == MotionEvent.BUTTON_BACK || rab == MotionEvent.BUTTON_FORWARD
                            || rab == MotionEvent.BUTTON_TERTIARY) break;
                }
                if (isMouseMode && pressing && e.getActionButton() != MotionEvent.BUTTON_SECONDARY) {
                    pressing = false;
                    eventListener.onMouseLockedLeftUp();
                    break;
                }
                if (!isMouseMode && pressing && e.getActionButton() != MotionEvent.BUTTON_SECONDARY) {
                    pressing = false;
                    eventListener.onMouseClickUI(cursorX, cursorY, MotionEvent.ACTION_UP);
                    if (mouseMoveToken != 0) {
                        TouchSimulator.simulateUp(mouseMoveToken, 2, (int) cursorX, (int) cursorY);
                        mouseMoveToken = 0;
                    }
                }
                break;
        }
    }

    // [ใหม่] สร้างตัวเคอร์เซอร์ครั้งเดียว ใช้ซ้ำตลอด
    // [CURSOR HOTSPOT] จุดคลิกจริงของเคอร์เซอร์ = ปลายลูกศร ไม่ใช่มุมซ้ายบนของกรอบรูป
    // (รูปที่มีขอบโปร่งใสรอบๆ ทำให้ภาพเคอร์เซอร์เยื้องจากจุดที่คลิกจริง) hotX/hotY = ระยะจากมุมซ้ายบนของกรอบถึงปลายลูกศร (px)
    private float hotX = 0f, hotY = 0f;
    private int hotSrcW = 0, hotSrcH = 0, hotMinX = 0, hotMinY = 0;

    private void computeDefaultHotspot(android.graphics.drawable.Drawable d) {
        hotSrcW = 0; hotSrcH = 0; hotMinX = 0; hotMinY = 0;
        try {
            if (d == null) return;
            int w = d.getIntrinsicWidth() > 0 ? d.getIntrinsicWidth() : 128;
            int h = d.getIntrinsicHeight() > 0 ? d.getIntrinsicHeight() : 128;
            float k = Math.min(1f, 128f / Math.max(w, h));
            w = Math.max(1, Math.round(w * k));
            h = Math.max(1, Math.round(h * k));
            android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(bmp);
            d.setBounds(0, 0, w, h);
            d.draw(c);
            int minX = w, minY = h;
            // [lag fix] อ่านพิกเซลทีเดียวทั้งภาพ (เดิม getPixel ทีละจุด ~16,000 ครั้งบน main thread)
            final int[] px = new int[w * h];
            bmp.getPixels(px, 0, w, 0, 0, w, h);
            for (int y = 0; y < h; y++) {
                final int row = y * w;
                for (int x = 0; x < w; x++) {
                    if ((px[row + x] >>> 24) > 40) {
                        if (x < minX) minX = x;
                        if (y < minY) minY = y;
                    }
                }
            }
            bmp.recycle();
            if (minX >= w || minY >= h) return; // ว่างเปล่า ไม่ปรับ
            hotSrcW = w; hotSrcH = h; hotMinX = minX; hotMinY = minY;
        } catch (Throwable ignored) {}
    }

    private void applyHotspot() {
        if (hotSrcW <= 0 || hotSrcH <= 0) { hotX = 0f; hotY = 0f; return; }
        float scale = cursorSize / (float) Math.max(hotSrcW, hotSrcH);
        hotX = (cursorSize - hotSrcW * scale) / 2f + hotMinX * scale;
        hotY = (cursorSize - hotSrcH * scale) / 2f + hotMinY * scale;
    }

    // [lag fix] โหลดรูปเคอร์เซอร์แบบย่อขนาด (เดิมโหลดเต็มขนาดบน main thread ถ้ารูปใหญ่จะช้า/แรมเต็ม)
    private android.graphics.Bitmap decodeCursorBitmap(String path) {
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        android.graphics.BitmapFactory.decodeFile(path, o);
        int target = Math.max(cursorSize * 4, 256);
        int big = Math.max(o.outWidth, o.outHeight);
        int sample = 1;
        while (big / (sample * 2) >= target) sample *= 2;
        android.graphics.BitmapFactory.Options o2 = new android.graphics.BitmapFactory.Options();
        o2.inSampleSize = sample;
        return android.graphics.BitmapFactory.decodeFile(path, o2);
    }

    private void setHotspot(int size, float x, float y) {
        hotSrcW = size; hotSrcH = size; hotMinX = Math.round(x); hotMinY = Math.round(y);
    }

    // รูปที่ผู้ใช้อัปไว้ (filesDir/custom_cursor.png) ใช้ก่อน ถ้าไม่มีใช้ ic_cursor เดิม
    private void loadNormalCursor() {
        try {
            java.io.File cf = new java.io.File(context.getFilesDir(), "custom_cursor.png");
            if (cf.exists()) {
                android.graphics.Bitmap bmp = decodeCursorBitmap(cf.getAbsolutePath());
                if (bmp != null) {
                    customCursorView.setImageBitmap(bmp);
                    customCursorView.setScaleType(ImageView.ScaleType.FIT_START);
                    hotSrcW = 0; hotSrcH = 0;
                    return;
                }
            }
        } catch (Throwable ignored) {}
        int cursorId = context.getResources().getIdentifier("ic_cursor", "drawable", context.getPackageName());
        if (cursorId != 0) {
            customCursorView.setImageResource(cursorId);
            try {
                computeDefaultHotspot(context.getResources().getDrawable(cursorId, null).mutate());
            } catch (Throwable ignored) {}
        } else {
            hotSrcW = 0; hotSrcH = 0;
            GradientDrawable fallbackCursor = new GradientDrawable();
            fallbackCursor.setShape(GradientDrawable.OVAL);
            fallbackCursor.setColor(Color.parseColor("#FF5555"));
            fallbackCursor.setStroke(4, Color.WHITE);
            customCursorView.setBackground(fallbackCursor);
        }
    }

    // [CURSOR STYLE] rebuild the cursor right after the user picks another one
    public void reloadCursor() {
        if (destroyed || cursorLayer == null || customCursorView == null) return;
        int visibility = customCursorView.getVisibility();
        cursorLayer.removeView(customCursorView);
        customCursorView = null;
        ensureCursorView();
        customCursorView.setVisibility(visibility);
        customCursorView.setTranslationX(cursorX - hotX);
        customCursorView.setTranslationY(cursorY - hotY);
    }

    private void ensureCursorView() {
        if (customCursorView != null || cursorLayer == null) return;
        customCursorView = new ImageView(context);
        // [CURSOR] รูปเคอร์เซอร์ที่ผู้ใช้อัปไว้ (filesDir/custom_cursor.png) ใช้ก่อน ถ้าไม่มีใช้ ic_cursor เดิม
        // [CURSOR STYLE] "normal" (default) or "click", chosen in the cursor window
        clickCursor = null;
        String style = context.getSharedPreferences("MynovoCore", Context.MODE_PRIVATE)
                .getString("cursor_style", "normal");
        if ("click".equals(style)) {
            clickCursor = new ClickCursorDrawable();
            customCursorView.setImageDrawable(clickCursor);
            setHotspot(ClickCursorDrawable.SIZE, ClickCursorDrawable.TIP_X, ClickCursorDrawable.TIP_Y);
        } else {
            loadNormalCursor();
        }
        FrameLayout.LayoutParams cursorParams = new FrameLayout.LayoutParams(cursorSize, cursorSize);
        cursorParams.gravity = Gravity.TOP | Gravity.START;
        customCursorView.setLayoutParams(cursorParams);
        cursorLayer.addView(customCursorView);
        applyHotspot();
    }

    // [ใหม่] บังคับให้เคอร์เซอร์ขึ้นทันที (FloatingService เรียกตอนเข้าเกม)
    public void showCursor() {
        if (destroyed || typingMode || isPaused || isMouseMode) return;
        ensureCursorView();
        if (cursorLayer != null) cursorLayer.setVisibility(View.VISIBLE);
        if (customCursorView != null) {
            customCursorView.setVisibility(View.VISIBLE);
            customCursorView.setTranslationX(cursorX - hotX);
            customCursorView.setTranslationY(cursorY - hotY);
        }
        bringCursorToFront();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && mouseLockView != null
                    && !mouseLockView.hasPointerCapture()) {
                long nowMs = android.os.SystemClock.uptimeMillis();
                if (nowMs - lastForceTime > 800L) {
                    lastForceTime = nowMs;
                    forceWindowRefocus();
                }
            }
        } catch (Exception ignored) {}
        requestCaptureFast();
    }

    public void toggleMouseMode() {
        setMouseMode(!isMouseMode);
    }

    public void setMouseMode(boolean active) {
        if (destroyed) return;
        refreshScreenSize();
        boolean wasMouseMode = isMouseMode;
        isMouseMode = active;
        // กันนิ้วคลิกซ้ายค้างตอนสลับโหมด
        if (pressing && wasMouseMode) eventListener.onMouseLockedLeftUp();
        pressing = false;
        if (!isPaused) {
            mouseLockView.setVisibility(View.VISIBLE);
            // [PATCH C] aim mode hides the cursor, so hide its full-screen window too
            // (a translucent full-screen layer forces GPU composition and costs frames)
            if (cursorLayer != null) cursorLayer.setVisibility(active ? View.GONE : View.VISIBLE);
        }

        // เรียก updateViewLayout เฉพาะเมื่อ flag ยังไม่ถูกตั้งจริงๆ
        if (mouseLockParams != null && windowManager != null
                && (mouseLockParams.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0) {
            mouseLockParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try {
                windowManager.updateViewLayout(mouseLockView, mouseLockParams);
            } catch (Exception ignored) {}
        }

        if (isMouseMode) {
            if (!wasMouseMode) {
                updateAutoHz();
                lastMoveNs = 0;
                // [เพิ่ม] เคลียร์งานส่งตำแหน่งที่ค้างและรีเซ็ตเวลา กันหน่วงหลังสลับโหมด
                cancelViewInject();
                lastInjectNs = 0;
                recoilOffX = 0; recoilOffY = 0;
                lostPointerStreak = 0;
                resetMouseFilter();

                if (mouseMoveToken != 0) {
                    TouchSimulator.simulateUp(mouseMoveToken, 2, (int) cursorX, (int) cursorY);
                    mouseMoveToken = 0;
                }
                viewX = hasCustomTarget ? targetBtnX : maxScreenWidth * 0.75f;
                viewY = hasCustomTarget ? targetBtnY : maxScreenHeight * 0.5f;

                mouseMoveToken = TouchSimulator.simulateDown(2, Math.round((float) viewX), Math.round((float) viewY));
                anchorX = viewX;
            }

            // แค่ซ่อนเคอร์เซอร์ ไม่ลบ view ทิ้ง
            if (customCursorView != null) customCursorView.setVisibility(View.GONE);

            if (!typingMode) requestCaptureFast();
        } else {
            // ออกจากโหมดมุมมอง ยกเลิกงานส่งตำแหน่งที่ค้างอยู่
            if (wasMouseMode) cancelViewInject();

            if (wasMouseMode && mouseMoveToken != 0) {
                TouchSimulator.simulateUp(mouseMoveToken, 2, Math.round((float) viewX), Math.round((float) viewY));
                mouseMoveToken = 0;
            }

            // ปลดล็อคเมาส์ -> เคอร์เซอร์กลับมาอยู่กลางจอ
            if (wasMouseMode) {
                cursorX = maxScreenWidth / 2f;
                cursorY = maxScreenHeight / 2f;
            }

            // สร้างเคอร์เซอร์เฉพาะครั้งแรก หลังจากนั้นใช้ตัวเดิมซ้ำ
            ensureCursorView();

            if (customCursorView != null) {
                customCursorView.setVisibility(typingMode ? View.GONE : View.VISIBLE);
                customCursorView.setTranslationX(cursorX - hotX);
                customCursorView.setTranslationY(cursorY - hotY);
            }

            if (!typingMode) requestCaptureFast();
        }
    }

    // โหมดพิมพ์: ปล่อย pointer capture + ให้ overlay ไม่รับโฟกัส เกมจะได้รับแป้นตรงๆ
    public void setTypingMode(boolean typing) {
        if (destroyed || typingMode == typing || mouseLockView == null) return;
        typingMode = typing;
        injectHandler.removeCallbacks(captureRunnable);
        try {
            if (typing) {
                cancelViewInject();
                releaseMouseState();
                if (isMouseMode) setMouseMode(false);
                if (cursorLayer != null) cursorLayer.setVisibility(View.GONE);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) mouseLockView.releasePointerCapture();
                mouseLockView.clearFocus();
                mouseLockParams.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                mouseLockParams.flags &= ~WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM;
                windowManager.updateViewLayout(mouseLockView, mouseLockParams);
            } else {
                captureForceCount = 0;
                mouseLockParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                mouseLockParams.flags |= WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM;
                windowManager.updateViewLayout(mouseLockView, mouseLockParams);
                if (!isPaused) {
                    if (cursorLayer != null) cursorLayer.setVisibility(View.VISIBLE);
                    if (customCursorView != null && !isMouseMode) customCursorView.setVisibility(View.VISIBLE);
                    requestCaptureFast();
                }
            }
        } catch (Exception ignored) {}
    }

    // ยกหน้าต่างเคอร์เซอร์ขึ้นบนสุด (เรียกหลังมีหน้าต่างใหม่เด้งขึ้นมา)
    public void bringCursorToFront() {
        if (destroyed || cursorLayer == null || windowManager == null) return;
        try {
            if (cursorLayer.getParent() != null) windowManager.removeViewImmediate(cursorLayer);
            windowManager.addView(cursorLayer, cursorLayerParams);
        } catch (Exception ignored) {}
    }

    public boolean isMouseActive() {
        return isMouseMode;
    }

    public void releaseMouseState() {
        rightDown = false;
        prevSecondary = false;
        // [เพิ่ม] กันปุ่มเสริมและรีคอย์ค้าง
        prevBack = prevFwd = prevMid = false;
        recoilOffX = 0; recoilOffY = 0;
        lostPointerStreak = 0;
        resetMouseFilter();
        // ปล่อยนิ้วคลิกซ้ายที่กดค้างอยู่ (ถ้ามี)
        if (pressing && isMouseMode) {
            pressing = false;
            eventListener.onMouseLockedLeftUp();
        }
        if (mouseMoveToken != 0) {
            TouchSimulator.simulateUp(mouseMoveToken, 2, Math.round((float) viewX), Math.round((float) viewY));
            mouseMoveToken = 0;
        }
    }

    public void updateSensitivity(float sensitivity) {
        this.mouseSensitivity = sensitivity;
    }

    public void updateCursorSize(int size) {
        this.cursorSize = size;
        if (customCursorView != null) {
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) customCursorView.getLayoutParams();
            params.width = cursorSize;
            params.height = cursorSize;
            customCursorView.setLayoutParams(params);
        }
        applyHotspot();
        if (customCursorView != null) {
            customCursorView.setTranslationX(cursorX - hotX);
            customCursorView.setTranslationY(cursorY - hotY);
        }
    }

    public void destroy() {
        destroyed = true;
        cancelViewInject();
        injectHandler.removeCallbacks(captureRunnable);
        // ไม่ inject UP ตรงนี้ (กัน main thread ค้างตอนปิด) FloatingService จะ CANCEL ทุกนิ้วให้เอง
        mouseMoveToken = 0;
        try {
            if (mouseLockView != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    mouseLockView.setOnCapturedPointerListener(null);
                    mouseLockView.releasePointerCapture();
                }
                mouseLockView.clearFocus();
            }
        } catch (Exception ignored) {}
        try {
            if (cursorLayer != null && cursorLayer.getParent() != null) {
                windowManager.removeView(cursorLayer);
            }
        } catch (Exception ignored) {}
        try {
            if (mouseLockView != null && mouseLockView.getParent() != null) {
                windowManager.removeView(mouseLockView);
            }
        } catch (Exception ignored) {}
    }
}