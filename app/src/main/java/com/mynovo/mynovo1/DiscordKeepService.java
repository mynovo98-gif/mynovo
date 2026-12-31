package com.mynovo.mynovo1;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

/** Foreground service ที่เลี้ยง process ไว้ ให้สถานะ Discord ค้างอยู่หลังออกจากแอป */
public class DiscordKeepService extends Service {
    private static final String PREF = "DiscordKeep";
    private static final String KEY = "keep_on";
    private static final String CHANNEL = "discord_keep";

    /** true ขณะที่หน้าแอป (MainActivity) แสดงอยู่ */
    static volatile boolean appVisible;

    static boolean isOn(Context c) {
        return c.getSharedPreferences(PREF, MODE_PRIVATE).getBoolean(KEY, false);
    }

    static void setOn(Context c, boolean on) {
        c.getSharedPreferences(PREF, MODE_PRIVATE).edit().putBoolean(KEY, on).apply();
        apply(c);
    }

    /** เปิด/ปิด service ตามค่าสวิตช์ เรียกตอนที่แอปอยู่หน้าจอเท่านั้น */
    static void apply(Context c) {
        Intent i = new Intent(c, DiscordKeepService.class);
        try {
            if (!isOn(c)) c.stopService(i);
            else if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Exception e) {
            Log.w("DiscordPresence", "เปิด DiscordKeepService ไม่ได้", e);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel(CHANNEL, "Discord status", NotificationManager.IMPORTANCE_LOW));
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        Notification n = b.setSmallIcon(getApplicationInfo().icon)
                .setContentTitle("Blue Mouse Pro")
                .setContentText("Discord status ON")
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(2, n);
        }
        DiscordPresence.start(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // ไม่ใช้ STICKY: Social SDK ต้องมี Activity ก่อน ถ้าระบบปลุก service เองอาจแครช
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}