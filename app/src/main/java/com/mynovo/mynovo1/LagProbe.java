package com.mynovo.mynovo1;

/** Temporary lag probe: logs only steps slower than LIMIT_MS, at most once per 200 ms per step. */
final class LagProbe {
    private static final long LIMIT_MS = 8;
    private static final java.util.HashMap<String, Long> last = new java.util.HashMap<>();

    static void check(String step, long startUptimeMs, String extra) {
        long now = android.os.SystemClock.uptimeMillis();
        long ms = now - startUptimeMs;
        if (ms < LIMIT_MS) return;
        synchronized (last) {
            Long prev = last.get(step);
            if (prev != null && now - prev < 200) return;
            last.put(step, now);
        }
        android.util.Log.w("LagProbe", step + " " + ms + "ms " + extra);
    }
}