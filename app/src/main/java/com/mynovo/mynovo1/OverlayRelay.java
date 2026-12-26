package com.mynovo.mynovo1;

import android.content.*;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Toast;

import com.google.firebase.FirebaseApp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;

import java.util.*;

/** ส่งสถานะปุ่ม/เมาส์ขึ้น Realtime Database (เรียกจาก main thread) */
final class OverlayRelay {
    private static final long GAP_MS = 50; // ส่งไม่เกิน 20 ครั้ง/วินาที
    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static final Set<Integer> held = new LinkedHashSet<>();
    private static final Set<Integer> tapped = new LinkedHashSet<>(); // กดแล้วปล่อยก่อนถึงรอบส่ง
    private static DatabaseReference ref;
    private static int x, y;
    private static long lastSend;
    private static boolean scheduled, paused;
    private static final Runnable send = OverlayRelay::send;

    static void start(Context c) {
        if (ref != null) return;
        try {
            FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
            if (u == null) return;
            SharedPreferences sp = c.getSharedPreferences("MynovoCore", Context.MODE_PRIVATE);
            String key = sp.getString("overlay_key", null);
            if (key == null) {
                key = UUID.randomUUID().toString().replace("-", "");
                sp.edit().putString("overlay_key", key).apply();
            }
            String id = u.getUid() + "_" + key;
            ref = FirebaseDatabase.getInstance().getReference("overlay").child(id);
            ref.onDisconnect().removeValue();

            FirebaseApp app = FirebaseApp.getInstance();
            String link = "https://" + app.getOptions().getProjectId() + ".web.app/overlay.html?id=" + id
                    + "&db=" + app.getOptions().getDatabaseUrl();
            ((ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE))
                    .setPrimaryClip(ClipData.newPlainText("overlay", link));
            Toast.makeText(c, "คัดลอกลิงก์โอเวอร์เลย์แล้ว", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            ref = null;
            Log.e("RELAY", "start failed", t);
        }
    }

    static void key(int code, boolean down) {
        if (paused) return;
        if (down) { held.add(code); tapped.add(code); }
        else held.remove(code);
        schedule();
    }

    static void mouse(float mx, float my) {
        if (paused || (Math.round(mx) == x && Math.round(my) == y)) return;
        x = Math.round(mx);
        y = Math.round(my);
        schedule();
    }

    static void clear() {
        held.clear();
        tapped.clear();
        x = y = 0;
        schedule();
    }

    // โหมดพิมพ์: ห้ามส่งปุ่มขึ้นไลฟ์ (กันรหัสผ่านหลุด)
    static void setPaused(boolean p) {
        paused = p;
        if (p) clear();
    }

    private static void schedule() {
        if (ref == null || scheduled) return;
        scheduled = true;
        handler.postDelayed(send, Math.max(0, lastSend + GAP_MS - SystemClock.uptimeMillis()));
    }

    private static void send() {
        scheduled = false;
        lastSend = SystemClock.uptimeMillis();
        Set<Integer> now = new LinkedHashSet<>(held);
        now.addAll(tapped);
        StringBuilder k = new StringBuilder();
        for (int code : now) k.append(code).append(',');
        Map<String, Object> m = new HashMap<>();
        m.put("k", k.toString());
        m.put("x", x);
        m.put("y", y);
        ref.setValue(m);
        boolean again = !held.containsAll(tapped);
        tapped.clear();
        if (again) schedule(); // ส่งรอบปล่อยปุ่มตาม
    }
}