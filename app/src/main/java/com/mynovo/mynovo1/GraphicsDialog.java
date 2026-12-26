package com.mynovo.mynovo1;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import rikka.shizuku.Shizuku;

/** หน้าปรับคุณภาพภาพของเกม (เท็กซ์เจอร์ผ่าน ANGLE + ความละเอียดผ่าน cmd game) ต้องใช้ Shizuku */
public final class GraphicsDialog {
    private static final String[] TEX_LABELS = {"ปกติ", "ลดเล็กน้อย", "ลด", "ลดมาก", "ต่ำสุด"};
    private static final String[][] TEX_FEATURES = {
            {},
            {"forceTextureLodOffset1"},
            {"forceTextureLodOffset2"},
            {"forceNearestMipFiltering", "forceTextureLodOffset3"},
            {"forceNearestMipFiltering", "forceTextureLodOffset4"}};
    private static final String[] RES_LABELS = {"ปกติ", "90%", "80%", "70%", "60%", "50%", "40%", "30%", "20%"};
    private static final String[] RES_VALUES = {"disable", "0.9", "0.8", "0.7", "0.6", "0.5", "0.4", "0.3", "0.2"};

    private GraphicsDialog() {}

    public static void show(final Activity a, final List<String> names, final List<String> packages) {
        if (packages.isEmpty()) {
            toast(a, "เพิ่มเกมก่อน");
            return;
        }
        final SharedPreferences prefs = a.getSharedPreferences("grafis_prefs", Context.MODE_PRIVATE);
        final int pad = Math.round(20 * a.getResources().getDisplayMetrics().density);

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);

        final Spinner game = new Spinner(a);
        game.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, names));
        box.addView(game);
        final SeekBar tex = addSlider(a, box, "เท็กซ์เจอร์: ", TEX_LABELS);
        final SeekBar res = addSlider(a, box, "ความละเอียด: ", RES_LABELS);

        game.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> p, android.view.View v, int i, long id) {
                tex.setProgress(prefs.getInt(packages.get(i) + "_texture", 0));
                res.setProgress(prefs.getInt(packages.get(i) + "_resolution", 0));
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> p) {}
        });

        ScrollView scroll = new ScrollView(a);
        scroll.addView(box);
        new AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("คุณภาพภาพ")
                .setView(scroll)
                .setNegativeButton("ปิด", null)
                .setPositiveButton("ใช้ค่านี้", (d, w) -> {
                    final String pkg = packages.get(game.getSelectedItemPosition());
                    final int t = tex.getProgress(), r = res.getProgress();
                    new Thread(() -> {
                        String msg;
                        try {
                            apply(pkg, t, r);
                            prefs.edit().putInt(pkg + "_texture", t).putInt(pkg + "_resolution", r).apply();
                            msg = "ตั้งค่าแล้ว เปิดเกมใหม่ได้เลย";
                        } catch (Throwable e) {
                            msg = "ตั้งค่าไม่สำเร็จ: " + e.getMessage();
                        }
                        final String m = msg;
                        a.runOnUiThread(() -> toast(a, m));
                    }).start();
                })
                .show();
    }

    private static SeekBar addSlider(Context c, LinearLayout box, final String title, final String[] labels) {
        final TextView tv = new TextView(c);
        tv.setText(title + labels[0]);
        tv.setPadding(0, 24, 0, 8);
        box.addView(tv);
        SeekBar bar = new SeekBar(c);
        bar.setMax(labels.length - 1);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) { tv.setText(title + labels[p]); }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        box.addView(bar);
        return bar;
    }

    private static void apply(String pkg, int tex, int res) throws Exception {
        if (!pkg.matches("[A-Za-z0-9_.]+")) throw new IllegalArgumentException("ชื่อแพ็กเกจไม่ถูกต้อง");
        if (!Shizuku.pingBinder() || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            throw new IllegalStateException("ต้องเปิดและอนุญาต Shizuku ก่อน");
        }
        exec("am force-stop " + pkg);

        // รายการของ Android เป็นค่ารวมทุกแอป: แก้เฉพาะช่องของเกมนี้ ของแอปอื่นเก็บไว้
        List<String> pkgs = readList("angle_gl_driver_selection_pkgs");
        List<String> values = readList("angle_gl_driver_selection_values");
        List<String> features = readList("angle_egl_features");
        while (values.size() < pkgs.size()) values.add("default");
        while (features.size() < pkgs.size()) features.add("");
        List<String> newPkgs = new ArrayList<>(), newValues = new ArrayList<>(), newFeatures = new ArrayList<>();
        for (int i = 0; i < pkgs.size(); i++) {
            if (pkgs.get(i).equals(pkg) || pkgs.get(i).isEmpty()) continue;
            newPkgs.add(pkgs.get(i));
            newValues.add(values.get(i));
            newFeatures.add(features.get(i));
        }

        String camel = String.join(":", TEX_FEATURES[tex]);
        if (tex > 0) {
            StringBuilder snake = new StringBuilder();
            for (int i = 0; i < camel.length(); i++) {
                char ch = camel.charAt(i);
                boolean firstDigit = Character.isDigit(ch) && i > 0 && !Character.isDigit(camel.charAt(i - 1));
                if ((Character.isUpperCase(ch) || firstDigit) && i > 0 && camel.charAt(i - 1) != ':') snake.append('_');
                snake.append(Character.toLowerCase(ch));
            }
            newPkgs.add(pkg);
            newValues.add("angle");
            newFeatures.add(snake.toString());
        }

        writeList("angle_gl_driver_selection_pkgs", newPkgs);
        writeList("angle_gl_driver_selection_values", newValues);
        boolean any = false;
        for (String f : newFeatures) any |= !f.isEmpty();
        writeList("angle_egl_features", any ? newFeatures : new ArrayList<String>());
        exec("setprop debug.angle.feature_overrides_enabled '" + (camel.length() > 91 ? "" : camel) + "'");

        if (android.os.Build.VERSION.SDK_INT >= 33) {
            exec("cmd game set --downscale " + RES_VALUES[res] + " " + pkg);
        } else if (res > 0) {
            throw new IllegalStateException("ลดความละเอียดได้เฉพาะ Android 13 ขึ้นไป");
        }
    }

    private static List<String> readList(String key) throws Exception {
        String s = exec("settings get global " + key).trim();
        if (s.isEmpty() || s.equals("null")) return new ArrayList<>();
        return new ArrayList<>(Arrays.asList(s.split(",", -1)));
    }

    private static void writeList(String key, List<String> list) throws Exception {
        if (list.isEmpty()) {
            exec("settings delete global " + key);
        } else {
            exec("settings put global " + key + " '" + String.join(",", list).replace("'", "") + "'");
        }
    }

    private static String exec(String cmd) throws Exception {
        Method m = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
        m.setAccessible(true);
        Process p = (Process) m.invoke(null, new Object[]{new String[]{"sh", "-c", cmd + " 2>&1"}, null, null});
        StringBuilder out = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            for (String line; (line = r.readLine()) != null; ) out.append(line).append('\n');
        }
        int code = p.waitFor();
        p.destroy();
        if (code != 0) throw new IllegalStateException(out.toString().trim());
        return out.toString();
    }

    private static void toast(Context c, String s) {
        Toast.makeText(c, s, Toast.LENGTH_LONG).show();
    }
}