package com.mynovo.mynovo1;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/** แสดง "กำลังเล่น Blue Mouse Pro" บน Discord (ต้องลงแอป Discord และล็อกอินไว้) เรียกจาก main thread เท่านั้น */
public final class DiscordPresence {
    // ใส่ Application ID จาก Discord Developer Portal (0 = ยังไม่เปิดใช้)
    private static final long APPLICATION_ID = 1587427315955007600L;

    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static final boolean loaded = load();
    private static boolean running;
    private static long startMillis; // เวลาเริ่มเล่น ไม่รีเซ็ตตอนส่งสถานะซ้ำ
    private static Context ctx;
    private static String game = ""; // ชื่อเกมที่กำลังเล่น ("" = ไม่ได้อยู่ในเกม)
    private static int waitTicks; // นับรอคำตอบจาก Discord (1 ครั้ง = 500 ms, -1 = ได้คำตอบแล้ว)

    private static final long RETRY_MS = 15_000L;      // ส่งไม่สำเร็จ -> สร้างการเชื่อมต่อใหม่
    private static final long REFRESH_MS = 5 * 60_000L; // ส่งสถานะซ้ำเป็นระยะ

    private static final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (running && ctx != null) start(ctx);
        }
    };

    private static final Runnable retry = new Runnable() {
        @Override public void run() {
            if (!running || ctx == null) return;
            nativeStop(); // ทิ้ง client เดิม แล้ว start() จะสร้างใหม่
            start(ctx);
        }
    };

    private static final Runnable pump = new Runnable() {
        @Override public void run() {
            if (!running) return;
            String s = nativeRunCallbacks();
            if (s != null) log(s);
            // นับว่าได้คำตอบเฉพาะบรรทัด "update: ..." (log ทั่วไปของ SDK ไม่นับ)
            if (s != null && s.contains("update: ")) {
                waitTicks = -1;
                if (!s.contains("update: ok")) scheduleRetry();
            } else if (waitTicks >= 0 && ++waitTicks == 20) {
                waitTicks = -1;
                log("Discord ไม่ตอบกลับใน 10 วินาที");
                scheduleRetry();
            }
            handler.postDelayed(this, 500);
        }
    };

    private static void scheduleRetry() {
        handler.removeCallbacks(retry);
        handler.postDelayed(retry, RETRY_MS);
    }

    private static boolean load() {
        try {
            System.loadLibrary("discord_partner_sdk");
            System.loadLibrary("discord_presence");
            return true;
        } catch (UnsatisfiedLinkError e) {
            Log.w("DiscordPresence", "โหลด Discord SDK ไม่ได้", e);
            return false;
        }
    }

    /** สวิตช์ "แสดงสถานะตลอด" */
    public static boolean isAlways(Context c) {
        return c.getSharedPreferences("MynovoCore", Context.MODE_PRIVATE).getBoolean("discord_always", false);
    }

    public static void setAlways(Context c, boolean on) {
        c.getSharedPreferences("MynovoCore", Context.MODE_PRIVATE).edit().putBoolean("discord_always", on).apply();
    }

    /** เรียกได้จากทุกเธรด ส่งสถานะใหม่เฉพาะตอนชื่อเกมเปลี่ยน */
    public static void setGame(String name) {
        handler.post(() -> {
            String next = name == null ? "" : name;
            if (next.equals(game)) return;
            game = next;
            if (running && ctx != null) start(ctx);
        });
    }

    public static void start(Context context) {
        ctx = context.getApplicationContext();
        log("Discord loaded=" + loaded + " id=" + APPLICATION_ID);
        if (!loaded || APPLICATION_ID == 0L) return;
        handler.removeCallbacks(pump); // ใช้ client เดิมถ้ายังมี สถานะจะไม่กะพริบ
        handler.removeCallbacks(retry);
        handler.removeCallbacks(refresh);
        if (startMillis == 0L) startMillis = System.currentTimeMillis();
        running = true;
        waitTicks = 0;
        nativeStart(APPLICATION_ID, startMillis,
                game.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        handler.post(pump);
        handler.postDelayed(refresh, REFRESH_MS);
    }

    public static void stop() {
        if (!running) return;
        running = false;
        startMillis = 0L;
        handler.removeCallbacks(pump);
        handler.removeCallbacks(retry);
        handler.removeCallbacks(refresh);
        nativeStop();
    }

    private static void log(String text) {
        Log.i("DiscordPresence", text);
    }

    private static native void nativeStart(long appId, long startMillis, byte[] game);
    private static native String nativeRunCallbacks();
    private static native void nativeStop();
}
