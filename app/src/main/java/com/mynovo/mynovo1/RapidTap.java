package com.mynovo.mynovo1;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.os.SystemClock;

/**
 * ระบบ "แตะซ้ำ" (แตะรัว) 1 ปุ่ม = 1 ตัวควบคุม
 * ยิงนิ้วเสมือนลง-ขึ้นซ้ำๆ ที่ตำแหน่งปุ่ม ด้วยความถี่ที่ตั้ง (ครั้งต่อวินาที)
 *
 * ใช้งาน:
 *   RapidTap rt = new RapidTap(PTR_ID);        // PTR_ID ต้องไม่ซ้ำกับนิ้วอื่น
 *   rt.setPosition(x, y);                       // พิกัดกลางปุ่มบนจอจริง
 *   rt.setRate(12f);                            // 12 ครั้ง/วินาที
 *   // กดค้างเพื่อรัว: ตอนกดปุ่มลง -> rt.start()   ตอนปล่อย -> rt.stop()
 *   rt.release();                               // ตอนลบปุ่ม/ปิด service
 *
 * [แก้] กันคิวส่ง event ของ TouchSimulator ล้น (ทำให้กล้องหน่วงและปล่อยปุ่มแล้วยังรัวต่อ):
 *   ก่อนวางนิ้วแต่ละรอบ ถ้ามี event ค้างในคิวเกิน MAX_PENDING จะข้ามรอบนั้น
 *   (ความถี่ที่ตั้งไว้เป็นเพดาน ถ้าระบบส่งไม่ทันจะลดลงเองอัตโนมัติ)
 *   ส่วนการปล่อยนิ้ว (UP) จะไม่ถูกข้ามเด็ดขาด
 */
public class RapidTap {
    public static final float MIN_RATE = 1f;
    public static final float MAX_RATE = 30f;
    private static final long MIN_PRESS_MS = 8L; // [FIX] กดสั้นกว่านี้เกมอาจไม่ทันเห็น
    public static final long MIN_INTERVAL_MS = 16L; // [FIX] เพดานราว 60 ครั้ง/วินาที กันคิว inject ล้น

    // event ที่ค้างในคิว TouchSimulator ได้สูงสุดกี่ตัวก่อนจะข้ามรอบแตะ
    private static final int MAX_PENDING = 3;

    // [สมูท] ถ้าคิวค้างจนต้องข้ามรอบ ให้ลองใหม่เร็วๆ (ms) แทนที่จะรอเต็ม interval ไม่งั้นจังหวะรัวจะขาดเป็นช่วงๆ
    private static final long SKIP_RETRY_MS = 4L;

    // เธรดแยก ไม่ให้จังหวะแตะสะดุดตามหน้าจอ/main thread
    private static final HandlerThread thread =
            new HandlerThread("RapidTap", Process.THREAD_PRIORITY_URGENT_DISPLAY);
    private static final Handler handler;
    static {
        thread.start();
        handler = new Handler(thread.getLooper());
    }

    // TouchSimulator.pendingCount() ในโปรเจกต์นี้ยังไม่มี -> เรียกผ่าน reflection
    // ถ้ามีเมธอดนี้ จะทำงานเหมือนเดิม ถ้าไม่มี จะคืน 0 (ไม่ข้ามรอบแตะ) และ build ผ่าน
    private static java.lang.reflect.Method pendingMethod = null;
    private static boolean pendingLooked = false;

    private static int pendingCountSafe() {
        try {
            if (!pendingLooked) {
                pendingLooked = true;
                try {
                    pendingMethod = TouchSimulator.class.getMethod("pendingCount");
                } catch (Throwable ignored) {
                    pendingMethod = null;
                }
            }
            if (pendingMethod == null) return 0;
            Object r = pendingMethod.invoke(null);
            return r instanceof Number ? ((Number) r).intValue() : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    private final int pointerId;
    private volatile float x, y;
    private volatile float rate = 10f;
    // ช่วงห่างระหว่างการแตะแต่ละครั้ง (ms) ตั้งตรงๆ ได้ละเอียดถึง 1ms
    private volatile long intervalMs = 100L;
    private volatile long pressMs = 25L;

    private volatile boolean running = false;
    private boolean isDown = false;
    private long token = 0;

    public RapidTap(int pointerId) {
        this.pointerId = pointerId;
    }

    public void setPosition(float x, float y) {
        this.x = x;
        this.y = y;
    }

    public void setRate(float tapsPerSecond) {
        this.rate = Math.max(MIN_RATE, Math.min(MAX_RATE, tapsPerSecond));
        this.intervalMs = Math.max(MIN_INTERVAL_MS, Math.round(1000f / this.rate));
    }

    // ตั้งช่วงห่างเป็น ms โดยตรง (เริ่มรอบแตะถัดไปทุกๆ intervalMs)
    public void setIntervalMs(long ms) {
        this.intervalMs = Math.max(MIN_INTERVAL_MS, ms);
    }

    // เวลานิ้วค้างต่อครั้ง (ms) ถ้าเกมไม่รับแตะ ให้เพิ่ม (เช่น 35-50)
    public void setPressMs(long ms) {
        this.pressMs = Math.max(MIN_PRESS_MS, ms);
    }

    public boolean isRunning() {
        return running;
    }

    public void toggle() {
        if (running) stop(); else start();
    }

    public void start() {
        if (running) return;
        running = true;
        plannedDownAt = 0;
        handler.removeCallbacks(downRunnable);
        handler.removeCallbacks(upRunnable);
        handler.post(downRunnable);
    }

    public void stop() {
        running = false;
        handler.removeCallbacks(downRunnable);
        handler.removeCallbacks(upRunnable);
        // ปล่อยนิ้วที่ค้างอยู่ทันที (แทรกหน้าคิว ทำในเธรดเดียวกัน กันชนกับรอบแตะที่กำลังทำงาน)
        handler.postAtFrontOfQueue(this::releaseIfDown);
    }

    public void release() {
        stop();
    }

    private void releaseIfDown() {
        if (isDown) {
            TouchSimulator.simulateUp(token, pointerId, Math.round(x), Math.round(y));
            isDown = false;
            token = 0;
        }
    }

    private volatile long nextDownAt = 0;
    // [สมูท] เวลาที่ "ตั้งใจ" แตะรอบถัดไป ใช้เป็นฐานคำนวณ กันเวลาคลาดสะสมทีละ ms จนความถี่จริงต่ำกว่าที่ตั้ง
    private long plannedDownAt = 0;

    private final Runnable downRunnable = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            long start = SystemClock.uptimeMillis();
            long interval = intervalMs;

            // [แก้] คิวส่ง event ค้างเยอะ -> ข้ามรอบนี้ ไม่ต่อคิวเพิ่ม (กันกล้องหน่วงและกันรัวต่อหลังปล่อยปุ่ม)
            if (pendingCountSafe() > MAX_PENDING) {
                handler.postAtTime(downRunnable, start + Math.min(SKIP_RETRY_MS, Math.max(MIN_INTERVAL_MS, interval)));
                return;
            }

            token = TouchSimulator.simulateDown(pointerId, Math.round(x), Math.round(y));
            isDown = token != 0;

            long press = Math.min(pressMs, Math.max(MIN_PRESS_MS, interval / 2)); // [FIX] เหลือช่วงปล่อยให้เกมเห็นเสมอ
            handler.postAtTime(upRunnable, start + press);
            // [สมูท] คำนวณรอบถัดไปจากเวลาที่ "ตั้งใจ" ไม่ใช่เวลาที่ทำงานจริง (ถ้าช้าไปไม่เกิน 1 interval)
            // จังหวะจึงไม่เพี้ยนสะสม แต่ต้องเว้นหลังปล่อยนิ้ว2ms (ยกเว้นตั้งช่วงสั้นมาก) ไม่ให้ขึ้น-ลงติดกันจนเกมรวมเป็นแตะเดียว
            long base = (plannedDownAt != 0 && start - plannedDownAt < interval) ? plannedDownAt : start;
            nextDownAt = Math.max(base + interval, start + press + Math.max(0L, Math.min(2L, interval - press)));
            plannedDownAt = nextDownAt;
        }
    };

    private final Runnable upRunnable = new Runnable() {
        @Override
        public void run() {
            releaseIfDown();
            if (!running) return;
            handler.postAtTime(downRunnable, nextDownAt);
        }
    };
}