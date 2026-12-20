package com.mynovo.mynovo1;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Point;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.view.Display;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** Resolution / FPS / bitrate / sound / replay-length settings for ScreenRecorder. */
final class RecQuality {

    private static final int[][] VALUES = {
            {720, 1080, 1440, 2160},
            {30, 60, 90, 120, 144},
            {8, 16, 30, 50, 100, 150}};
    private static final String[] KEYS = {"res", "fps", "mbps"};
    private static final int[] DEFAULTS = {720, 60, 8};
    private static final String[] TITLES = {"ความละเอียด", "FPS", "บิตเรท (Mbps)"};
    private static final String KEY_AUDIO_INT = "aint"; // phone sound, default ON
    private static final String KEY_AUDIO_MIC = "amic"; // microphone, default OFF

    // instant replay length (seconds)
    private static final int[] REPLAY_VALUES = {15, 30, 60};
    private static final String KEY_REPLAY = "rsec";
    private static final int DEFAULT_REPLAY = 30;

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("RecQuality", Context.MODE_PRIVATE);
    }

    private static int[] load(Context c) {
        int[] v = new int[3];
        for (int i = 0; i < 3; i++) v[i] = prefs(c).getInt(KEYS[i], DEFAULTS[i]);
        return v;
    }

    static void apply(Context c, ScreenRecorder r) {
        int[] v = load(c);
        r.setQuality(v[0], v[2] * 1000, v[1]);
        SharedPreferences p = prefs(c);
        r.setAudio(p.getBoolean(KEY_AUDIO_INT, true), p.getBoolean(KEY_AUDIO_MIC, false));
        r.setReplaySeconds(p.getInt(KEY_REPLAY, DEFAULT_REPLAY));
    }

    private static void styleToggle(Button b, boolean on, float d) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(on ? "#8BE9FD" : "#2E3447"));
        bg.setCornerRadius(8 * d);
        b.setBackground(bg);
        b.setTextColor(on ? Color.parseColor("#1B1E2E") : Color.WHITE);
    }

    /** Sound section: choose the sources. Phone sound ON/OFF and microphone ON/OFF, any combination. */
    private static void addAudioSection(Context ui, ScreenRecorder r, LinearLayout box, float d) {
        TextView title = new TextView(ui);
        title.setText("เสียง (เลือกเปิด/ปิด)");
        title.setTextColor(Color.parseColor("#A0A5C0"));
        title.setTextSize(13f);
        title.setPadding((int) (10 * d), (int) (12 * d), 0, (int) (6 * d));
        box.addView(title);

        final String[] keys = {KEY_AUDIO_INT, KEY_AUDIO_MIC};
        final boolean[] defs = {true, false};
        final String[] names = {"เสียงในเครื่อง", "ไมค์"};
        final Context app = ui.getApplicationContext();
        LinearLayout row = new LinearLayout(ui);
        for (int i = 0; i < 2; i++) {
            final String key = keys[i], name = names[i];
            final boolean def = defs[i];
            final Button b = new Button(ui);
            b.setTextSize(12f);
            b.setAllCaps(false);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setPadding(0, 0, 0, 0);
            boolean on0 = prefs(app).getBoolean(key, def);
            b.setText(name + (on0 ? ": เปิด" : ": ปิด"));
            styleToggle(b, on0, d);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, (int) (44 * d), 1f);
            lp.setMargins((int) (2 * d), 0, (int) (2 * d), 0);
            row.addView(b, lp);
            b.setOnClickListener(x -> {
                boolean on = !prefs(app).getBoolean(key, def);
                prefs(app).edit().putBoolean(key, on).apply();
                b.setText(name + (on ? ": เปิด" : ": ปิด"));
                styleToggle(b, on, d);
                apply(app, r);
                if (on && app.checkPermission(android.Manifest.permission.RECORD_AUDIO,
                        android.os.Process.myPid(), android.os.Process.myUid())
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    Toast.makeText(app, "ต้องอนุญาตสิทธิ์ไมโครโฟนให้แอปก่อน จึงจะมีเสียง", Toast.LENGTH_LONG).show();
                }
                if (on && KEY_AUDIO_INT.equals(key) && android.os.Build.VERSION.SDK_INT < 29) {
                    Toast.makeText(app, "เสียงในเครื่องต้องใช้ Android 10 ขึ้นไป", Toast.LENGTH_LONG).show();
                }
                if (r.isRecording() || r.isReplayOn()) {
                    Toast.makeText(app, "ปิดแล้วเปิดอัดใหม่ ค่าจึงมีผล", Toast.LENGTH_SHORT).show();
                }
            });
        }
        box.addView(row);
    }

    /** Replay length section: 15 / 30 / 60 seconds. Takes effect immediately (no restart needed). */
    private static void addReplaySection(Context ui, ScreenRecorder r, LinearLayout box, float d) {
        TextView title = new TextView(ui);
        title.setText("อัดย้อนหลัง (วินาที)");
        title.setTextColor(Color.parseColor("#A0A5C0"));
        title.setTextSize(13f);
        title.setPadding((int) (10 * d), (int) (12 * d), 0, (int) (6 * d));
        box.addView(title);

        final Context app = ui.getApplicationContext();
        final Button[] bs = new Button[REPLAY_VALUES.length];
        LinearLayout row = new LinearLayout(ui);
        for (int i = 0; i < REPLAY_VALUES.length; i++) {
            final int sec = REPLAY_VALUES[i];
            Button b = new Button(ui);
            b.setText(sec + " วิ");
            b.setTextSize(12f);
            b.setAllCaps(false);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setPadding(0, 0, 0, 0);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, (int) (40 * d), 1f);
            lp.setMargins((int) (2 * d), 0, (int) (2 * d), 0);
            row.addView(b, lp);
            bs[i] = b;
            b.setOnClickListener(x -> {
                prefs(app).edit().putInt(KEY_REPLAY, sec).apply();
                apply(app, r);
                refreshReplay(app, bs, d);
            });
        }
        box.addView(row);
        refreshReplay(app, bs, d);
    }

    private static void refreshReplay(Context c, Button[] bs, float d) {
        int cur = prefs(c).getInt(KEY_REPLAY, DEFAULT_REPLAY);
        for (int i = 0; i < bs.length; i++) styleToggle(bs[i], REPLAY_VALUES[i] == cur, d);
    }

    private static boolean supported(Context c, int[] v) {
        try {
            DisplayManager dm = (DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE);
            Point p = new Point();
            dm.getDisplay(Display.DEFAULT_DISPLAY).getRealSize(p);
            int[] s = ScreenRecorder.videoSize(p.x, p.y, v[0]);
            return ScreenRecorder.pick(s[0], s[1], v[1], v[2] * 1_000_000) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    static View view(Context ui, ScreenRecorder r) {
        float d = ui.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(ui);
        box.setOrientation(LinearLayout.VERTICAL);
        Button[][] buttons = new Button[3][];

        for (int g = 0; g < 3; g++) {
            final int group = g;
            TextView title = new TextView(ui);
            title.setText(TITLES[g]);
            title.setTextColor(Color.parseColor("#A0A5C0"));
            title.setTextSize(13f);
            title.setPadding((int) (10 * d), (int) (12 * d), 0, (int) (6 * d));
            box.addView(title);

            LinearLayout row = new LinearLayout(ui);
            buttons[g] = new Button[VALUES[g].length];
            for (int i = 0; i < VALUES[g].length; i++) {
                final int value = VALUES[g][i];
                Button b = new Button(ui);
                b.setText(g == 0 ? (value == 2160 ? "4K" : value + "p") : String.valueOf(value));
                b.setTextSize(12f);
                b.setAllCaps(false);
                b.setMinWidth(0);
                b.setMinimumWidth(0);
                b.setPadding(0, 0, 0, 0);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, (int) (40 * d), 1f);
                lp.setMargins((int) (2 * d), 0, (int) (2 * d), 0);
                row.addView(b, lp);
                buttons[g][i] = b;
                b.setOnClickListener(x -> {
                    Context c = ui.getApplicationContext();
                    int[] v = load(c);
                    v[group] = value;
                    // lower the other settings until the phone supports the combination
                    boolean lowered = false;
                    while (!supported(c, v)) {
                        int other = -1;
                        for (int k : new int[]{2, 1, 0}) {
                            if (k != group && v[k] > VALUES[k][0]) { other = k; break; }
                        }
                        if (other < 0) {
                            Toast.makeText(c, "เครื่องนี้ไม่รองรับค่านี้", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        for (int j = VALUES[other].length - 1; j >= 0; j--) {
                            if (VALUES[other][j] < v[other]) { v[other] = VALUES[other][j]; break; }
                        }
                        lowered = true;
                    }
                    SharedPreferences.Editor e = prefs(c).edit();
                    for (int k = 0; k < 3; k++) e.putInt(KEYS[k], v[k]);
                    e.apply();
                    apply(c, r);
                    refresh(c, buttons, d);
                    if (lowered) Toast.makeText(c, "ปรับค่าอื่นลงให้เครื่องรองรับ", Toast.LENGTH_SHORT).show();
                    if (r.isRecording() || r.isReplayOn()) {
                        Toast.makeText(c, "ปิดแล้วเปิดอัดใหม่ ค่าจึงมีผล", Toast.LENGTH_SHORT).show();
                    }
                });
            }
            box.addView(row);
        }
        refresh(ui.getApplicationContext(), buttons, d);
        addAudioSection(ui, r, box, d);
        addReplaySection(ui, r, box, d);
        return box;
    }

    private static void refresh(Context c, Button[][] buttons, float d) {
        int[] v = load(c);
        for (int g = 0; g < 3; g++) {
            for (int i = 0; i < VALUES[g].length; i++) {
                boolean on = VALUES[g][i] == v[g];
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(Color.parseColor(on ? "#8BE9FD" : "#2E3447"));
                bg.setCornerRadius(8 * d);
                buttons[g][i].setBackground(bg);
                buttons[g][i].setTextColor(on ? Color.parseColor("#1B1E2E") : Color.WHITE);
                // dim a value the phone cannot do even with the lowest other settings
                int[] test = {VALUES[0][0], VALUES[1][0], VALUES[2][0]};
                test[g] = VALUES[g][i];
                boolean ok = supported(c, test);
                buttons[g][i].setEnabled(ok);
                buttons[g][i].setAlpha(ok ? 1f : 0.35f);
            }
        }
    }
}