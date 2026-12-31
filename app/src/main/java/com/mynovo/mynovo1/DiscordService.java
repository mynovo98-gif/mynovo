package com.mynovo.mynovo1;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

/** ดูแลสถานะ Discord: เปิดสวิตช์ = คงไว้หลังปิดแอป, ปิดสวิตช์ = ปัดแอปทิ้งแล้วเอาออก */
public class DiscordService extends Service {
    private static final String ACTION_OFF = "com.mynovo.mynovo1.DISCORD_OFF";
    private static final String CHANNEL = "discord_status";
    private static final int ID = 7301;

    /** เรียกจาก Activity ที่อยู่หน้าจอเท่านั้น */
    public static void sync(Context c) {
        Intent i = new Intent(c, DiscordService.class);
        try {
            if (DiscordPresence.isAlways(c) && Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Exception e) {
            Log.w("DiscordPresence", "start DiscordService failed", e);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_OFF.equals(intent.getAction())) {
            DiscordPresence.setAlways(this, false);
            DiscordPresence.stop();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (DiscordPresence.isAlways(this)) showNotification();
        else stopForeground(true);
        DiscordPresence.start(this);
        return START_NOT_STICKY;
    }

    private void showNotification() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel(CHANNEL, "Discord", NotificationManager.IMPORTANCE_LOW));
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        PendingIntent off = PendingIntent.getService(this, 1,
                new Intent(this, DiscordService.class).setAction(ACTION_OFF),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = b.setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Blue Mouse Pro")
                .setContentText("กำลังแสดงสถานะบน Discord")
                .addAction(new Notification.Action.Builder(null, "ปิด", off).build())
                .build();
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(ID, n);
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        if (!DiscordPresence.isAlways(this)) {
            DiscordPresence.stop();
            stopSelf();
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
