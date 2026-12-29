package com.mynovo.mynovo1;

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

    private static final Runnable pump = new Runnable() {
        @Override public void run() {
            if (!running) return;
            nativeRunCallbacks();
            handler.postDelayed(this, 500);
        }
    };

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

    public static void start() {
        if (!loaded || running || APPLICATION_ID == 0L) return;
        running = true;
        nativeStart(APPLICATION_ID, System.currentTimeMillis());
        handler.post(pump);
    }

    public static void stop() {
        if (!running) return;
        running = false;
        handler.removeCallbacks(pump);
        nativeStop();
    }

    private static native void nativeStart(long appId, long startMillis);
    private static native void nativeRunCallbacks();
    private static native void nativeStop();
}
