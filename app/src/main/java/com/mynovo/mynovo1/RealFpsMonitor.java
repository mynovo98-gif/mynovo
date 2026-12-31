package com.mynovo.mynovo1;

import android.os.Handler;
import android.util.Log;

import rikka.shizuku.Shizuku;

public class RealFpsMonitor {

    public interface Listener {
        // source: "surface" = เฟรมรวมของเครื่อง
        //         "none"    = วัดไม่ได้ (fps = -1)
        void onFps(int fps, String source);
    }

    private static final String TAG = "RealFpsMonitor";

    private final String pkg;
    private final Handler uiHandler;
    private final Listener listener;
    private java.lang.reflect.Method shizukuNewProcess = null;

    // วัดเฟรมรวมของเครื่อง: ตัวนับ totalFrames ส่วนรวมของ SurfaceFlinger timestats
    private volatile boolean running = false;
    private Thread thread;
    // ตัวล่าสุดที่เริ่มทำงาน: กันเธรดเก่าสั่งปิด timestats ทับตัวใหม่
    private static volatile RealFpsMonitor owner;
    private String lastShellError = null;

    public RealFpsMonitor(String pkg, Handler uiHandler, Listener listener) {
        this.pkg = pkg;
        this.uiHandler = uiHandler;
        this.listener = listener;
    }

    public void start() {
        if (running) return;
        running = true;
        owner = this;
        thread = new Thread(this::loop, "RealFpsMonitor");
        thread.setDaemon(true);
        thread.start();
    }

    public void stop() {
        running = false;
        if (thread != null) thread.interrupt();
        thread = null;
    }

    private void loop() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        boolean enabled = false;
        long prevFrames = -1, prevNanos = 0;
        int misses = 0;
        while (running) {
            try {
                if (!enabled) {
                    enabled = runShell("dumpsys SurfaceFlinger --timestats -enable") != null;
                    prevFrames = -1;
                }
                long frames = enabled ? readDeviceFrames() : -1;
                long now = System.nanoTime();
                if (frames < 0) {
                    prevFrames = -1;
                    if (++misses >= 3) postFps(-1, "none:" + lastShellError);
                } else {
                    misses = 0;
                    // ตัวนับน้อยลง = ถูกรีเซ็ต ให้เริ่มฐานใหม่
                    if (prevFrames >= 0 && frames >= prevFrames) {
                        double sec = (now - prevNanos) / 1_000_000_000.0;
                        postFps((int) Math.round((frames - prevFrames) / sec), "surface");
                    }
                    prevFrames = frames;
                    prevNanos = now;
                }
                Thread.sleep(500); // อัปเดตถี่ขึ้น
            } catch (InterruptedException e) {
                break;
            } catch (Exception e) {
                Log.w(TAG, "measure failed: " + e);
                try { Thread.sleep(1000); } catch (InterruptedException ignored) { break; }
            }
        }
        if (enabled && owner == this) {
            Thread.interrupted();
            runShell("dumpsys SurfaceFlinger --timestats -disable -clear");
        }
    }

    // บรรทัด totalFrames แรกคือค่ารวมทั้งเครื่อง (ก่อนรายการของแต่ละ layer)
    private long readDeviceFrames() {
        String out = runShell("dumpsys SurfaceFlinger --timestats -dump -maxlayers 1"
                + " | grep -m 1 totalFrames");
        if (out == null) return -1;
        int eq = out.indexOf('=');
        if (eq < 0) return -1;
        try {
            return Long.parseLong(out.substring(eq + 1).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // [UNLIMITED] ไม่มีเพดานแล้ว โชว์ค่าที่วัดได้จริงเท่าที่เครื่องทำได้ (รวมถึง 144 และสูงกว่านั้น)
    // เดิมถูกตัดไว้ที่ 240 (Math.min(fps, maxFps)) ซึ่งพอใช้ได้กับจอทั่วไป แต่ก็ยังเป็นเพดานที่ไม่จำเป็น
    // เก็บ setMaxFps() ไว้เผื่อโค้ดส่วนอื่นเรียกอยู่ แต่ไม่มีเพดานบนให้ตั้งแล้ว (ตั้งได้แค่ขั้นต่ำ 1)
    private volatile int maxFps = Integer.MAX_VALUE;

    public void setMaxFps(int max) {
        maxFps = Math.max(1, max); // ไม่จำกัดเพดานบน
    }

    private void postFps(int fps, String source) {
        final int shown = Math.min(fps, maxFps); // maxFps ไม่ได้ตัดค่าจริงแล้ว เว้นแต่มีคนเรียก setMaxFps เอง
        if (running && uiHandler != null && listener != null) {
            uiHandler.post(() -> listener.onFps(shown, source));
        }
    }

    private String runShell(String cmd) {
        try {
            if (!Shizuku.pingBinder()) {
                lastShellError = "shizuku not running";
                return null;
            }
            if (shizukuNewProcess == null) {
                shizukuNewProcess = Shizuku.class.getDeclaredMethod(
                        "newProcess", String[].class, String[].class, String.class);
                shizukuNewProcess.setAccessible(true);
            }
            Process p = (Process) shizukuNewProcess.invoke(null, new Object[]{
                    new String[]{"sh", "-c", cmd + " 2>/dev/null"}, null, null});
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String l;
            while ((l = r.readLine()) != null) sb.append(l).append('\n');
            try { r.close(); } catch (Exception ignored) {}
            try { p.waitFor(); } catch (Exception ignored) {}
            try { p.destroy(); } catch (Exception ignored) {}
            lastShellError = null;
            return sb.toString();
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            lastShellError = c.toString();
            return null;
        }
    }
}