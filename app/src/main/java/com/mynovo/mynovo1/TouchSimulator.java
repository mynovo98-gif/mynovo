package com.mynovo.mynovo1;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.MotionEvent;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuBinderWrapper;

public class TouchSimulator {
    private static final String TAG = "TouchSimulator";
    private static final boolean DEBUG_LOG = false;
    private static final boolean LOG_INJECT_TIMING = false; // [lag fix] ปิด log จับเวลาทุก inject
    private static final long LOG_SLOW_INJECT_MS = 3L;
    private static final long LOG_SLOW_SUMMARY_MS = 2000L;
    private static int slowCount = 0;
    private static long slowMaxMs = 0L;
    private static long slowLastLogUptime = 0L;
    private static volatile boolean forceShizukuOnly = false;
    public static void setForceShizukuOnly(boolean v) {
        forceShizukuOnly = v;
        Log.i(TAG, "forceShizukuOnly=" + v);
    }
    public static boolean isForceShizukuOnly() { return forceShizukuOnly; }
    // [แตะไวขึ้น] เวลาค้างนิ้วของการแตะ (ms) เดิม 20 ลดเหลือ 12: ปุ่มที่ทำงานตอน "ปล่อยนิ้ว" ตอบสนองเร็วขึ้น ~8ms
    // ถ้าเจอว่าบางปุ่มแตะแล้วไม่ติด (เกมที่อ่านทัชทีละเฟรม) ให้เพิ่มกลับเป็น 16-20
    private static final long CLICK_HOLD_MS = 12L;
    private static final int REJECT_STREAK_LIMIT = 8;
    private static volatile Object iInputManager = null;
    private static volatile Method injectInputEventMethod = null;
    private static final int INJECT_MODE = 0;

    // [แตะไวขึ้น] เธรดนัดเวลา "ปล่อยนิ้ว" ให้ความสำคัญสูงเท่าเธรดส่ง เดิมเป็นค่าปกติ ตอนเกมกิน CPU การปล่อยนิ้วจะช้าเพี้ยน
    private static final HandlerThread clickThread =
            new HandlerThread("TouchSimClick", Process.THREAD_PRIORITY_URGENT_DISPLAY);
    private static final Handler clickHandler;
    private static final HandlerThread injectThread =
            new HandlerThread("TouchSimInject", Process.THREAD_PRIORITY_URGENT_DISPLAY);
    private static final Handler injectHandler;
    static {
        clickThread.start();
        clickHandler = new Handler(clickThread.getLooper());
        injectThread.start();
        injectHandler = new Handler(injectThread.getLooper());
    }
    private static final ArrayDeque<MotionEvent> pendingEvents = new ArrayDeque<>();
    private static boolean drainScheduled = false;
    private static Context appContext = null;
    private static long lastInitTime = 0;
    private static int failStreak = 0;
    private static volatile long permOkUntil = 0;
    private static final ConcurrentHashMap<Integer, PointerState> activePointers = new ConcurrentHashMap<>();
    private static long gestureDownTime = 0;
    private static long downSeq = 0;
    private static final int MAX_P = 10;
    private static final MotionEvent.PointerProperties[] PROPS = new MotionEvent.PointerProperties[MAX_P];
    // [SIZE FIX] ขนาดพื้นที่แตะ (0..1) ปกตินิ้วจริงอยู่ราว 0.02-0.1 ถ้านิ้วเสมือนกว้างไป เกมบางตัวอาจแปลผลต่างไป
    private static final float TOUCH_SIZE = 0.02f;
    private static final MotionEvent.PointerCoords[] COORDS = new MotionEvent.PointerCoords[MAX_P];
    private static final int[] cacheIds = new int[MAX_P];
    private static final PointerState[] cacheStates = new PointerState[MAX_P];
    private static int cacheSize = 0;
    private static boolean cacheValid = false;
    static {
        for (int i = 0; i < MAX_P; i++) {
            PROPS[i] = new MotionEvent.PointerProperties();
            COORDS[i] = new MotionEvent.PointerCoords();
        }
    }

    private static volatile int touchDeviceId = 0;
    private static volatile boolean touchDeviceResolved = false;
    private static final String PREF_NAME = "MynovoPrefs";
    private static final String KEY_SHIZUKU_DISABLED = "shizukuDisabled";
    private static volatile boolean shizukuEnabled = true;
    private static volatile int targetDisplayId = 0;
    private static volatile Method setDisplayIdMethod = null;
    private static volatile boolean setDisplayIdResolved = false;
    public static void setDisplayId(int id) {
        if (id == targetDisplayId) return;
        try { releaseTouch(); } catch (Throwable ignored) {}
        targetDisplayId = id;
        Log.i(TAG, "target displayId=" + id);
    }

    public static int getDisplayId() {
        return targetDisplayId;
    }

    private static void applyDisplayId(MotionEvent ev) {
        final int id = targetDisplayId;
        if (id == 0) return;
        try {
            if (!setDisplayIdResolved) {
                try {
                    Method m = InputEvent.class.getDeclaredMethod("setDisplayId", int.class);
                    m.setAccessible(true);
                    setDisplayIdMethod = m;
                } catch (Throwable t) {
                    Log.w(TAG, "InputEvent.setDisplayId not available: " + t);
                }
                setDisplayIdResolved = true;
            }
            Method m = setDisplayIdMethod;
            if (m != null) m.invoke(ev, id);
        } catch (Throwable t) {
            Log.w(TAG, "applyDisplayId failed: " + rootCause(t));
        }
    }

    public static boolean isShizukuEnabled() {
        return shizukuEnabled;
    }

    public static void setShizukuEnabled(Context c, boolean enabled) {
        shizukuEnabled = enabled;
        if (c != null) {
            c.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_SHIZUKU_DISABLED, !enabled).apply();
        }
        if (!enabled) {
            iInputManager = null;
            injectInputEventMethod = null;
        }
    }

    private static class PointerState {
        float x, y;
        long downTime;
        long seq;
        int eventId;

        PointerState(float x, float y, long downTime, long seq, int eventId) {
            this.x = x;
            this.y = y;
            this.downTime = downTime;
            this.seq = seq;
            this.eventId = eventId;
        }
    }

    public static void setContext(Context c) {
        if (c != null) {
            appContext = c.getApplicationContext();
            shizukuEnabled = !appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                    .getBoolean(KEY_SHIZUKU_DISABLED, false);
            ShellServerClient.setContext(c);
            ShellServerClient.ensureConnectedAsync();
            initBackendAsync(); // [lag fix] อุ่นเครื่องล่วงหน้า ไม่ต้องไปตั้งต้นตอนแตะครั้งแรก
        }
    }

    private static Throwable rootCause(Throwable e) {
        if (e instanceof InvocationTargetException && e.getCause() != null) {
            return e.getCause();
        }
        return e;
    }

    private static boolean shizukuPermissionOk() {
        long now = SystemClock.uptimeMillis();
        if (now < permOkUntil) return true;
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            permOkUntil = now + 3000;
            return true;
        }
        permOkUntil = 0;
        return false;
    }
    private static boolean accessOk() {
        if (!forceShizukuOnly && ShellServerClient.isConnected()) return true;
        ShellServerClient.ensureConnectedAsync();
        try {
            return shizukuEnabled && shizukuPermissionOk();
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean backendReady() {
        return (!forceShizukuOnly && ShellServerClient.isConnected())
                || (iInputManager != null && injectInputEventMethod != null);
    }

    private static int findTouchDeviceId() {
        try {
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice d = InputDevice.getDevice(id);
                if (d != null && !d.isVirtual()
                        && (d.getSources() & InputDevice.SOURCE_TOUCHSCREEN) == InputDevice.SOURCE_TOUCHSCREEN) {
                    return id;
                }
            }
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice d = InputDevice.getDevice(id);
                if (d != null
                        && (d.getSources() & InputDevice.SOURCE_TOUCHSCREEN) == InputDevice.SOURCE_TOUCHSCREEN) {
                    return id;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "findTouchDeviceId failed", t);
        }
        return 0;
    }

    // [lag fix] ไม่ synchronized แล้ว: ทำงานบนเธรดเบื้องหลังเท่านั้น (ดู initBackendAsync) ไม่ล็อก class ค้างตอนคุยกับ Shizuku
    private static void initIInputManager() {
        if (!shizukuEnabled) return;
        long now = SystemClock.uptimeMillis();
        if (iInputManager != null && injectInputEventMethod != null) return;
        if (now - lastInitTime < 2000) {
            Log.w(TAG, "init throttled (ลองใหม่ภายใน 2 วินาที)");
            return;
        }
        lastInitTime = now;

        try {
            if (!Shizuku.pingBinder()) {
                Log.e(TAG, "Shizuku binder NOT alive (Shizuku ไม่ได้ทำงาน)");
                return;
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Log.e(TAG, "Shizuku permission NOT granted");
                return;
            }

            Class<?> serviceManagerClass = Class.forName("android.os.ServiceManager");
            Method getServiceMethod = serviceManagerClass.getMethod("getService", String.class);
            IBinder rawBinder = (IBinder) getServiceMethod.invoke(null, Context.INPUT_SERVICE);

            if (rawBinder != null) {
                IBinder wrappedBinder = new ShizukuBinderWrapper(rawBinder);
                Class<?> stubClass = Class.forName("android.hardware.input.IInputManager$Stub");
                Method asInterface = stubClass.getMethod("asInterface", IBinder.class);
                Object im = asInterface.invoke(null, wrappedBinder);

                Class<?> iInputManagerClass = Class.forName("android.hardware.input.IInputManager");
                Method inject = iInputManagerClass.getMethod("injectInputEvent", InputEvent.class, int.class);
                inject.setAccessible(true);

                touchDeviceId = findTouchDeviceId();
                touchDeviceResolved = true;
                injectInputEventMethod = inject;
                iInputManager = im;
                Log.i(TAG, "IInputManager init OK, touchDeviceId=" + touchDeviceId);
            } else {
                Log.e(TAG, "ServiceManager.getService(input) returned null");
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to init IInputManager via Reflection", rootCause(e));
        }
    }

    // [lag fix] เดิม initBackend() เรียก Shizuku (binder) บน main thread ใต้ล็อก class ถ้า Shizuku ช้าแอปจะสะดุด/ค้าง
    // ตอนนี้ย้ายไปเธรดเบื้องหลัง (single-flight) และอุ่นเครื่องไว้ตั้งแต่ setContext()
    private static final java.util.concurrent.atomic.AtomicBoolean initRunning =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    private static void initBackendAsync() {
        if (backendReady()) return;
        ShellServerClient.ensureConnectedAsync();
        if (!forceShizukuOnly && ShellServerClient.isConnected()) return;
        if (!shizukuEnabled) return;
        if (!initRunning.compareAndSet(false, true)) return;
        Thread th = new Thread(() -> {
            try {
                initIInputManager();
            } catch (Throwable ignored) {
            } finally {
                initRunning.set(false);
            }
        }, "TouchSimInit");
        th.setDaemon(true);
        th.start();
    }

    private static int lowestFreeEventId() {
        int candidate = 0;
        while (true) {
            boolean used = false;
            for (PointerState s : activePointers.values()) {
                if (s.eventId == candidate) { used = true; break; }
            }
            if (!used) return candidate;
            candidate++;
        }
    }

    private static void rebuildCache() {
        List<Map.Entry<Integer, PointerState>> list = new ArrayList<>(activePointers.entrySet());
        Collections.sort(list, (a, b) -> Long.compare(a.getValue().seq, b.getValue().seq));
        int n = Math.min(list.size(), MAX_P);
        for (int i = 0; i < n; i++) {
            cacheIds[i] = list.get(i).getKey();
            cacheStates[i] = list.get(i).getValue();
        }
        cacheSize = n;
        cacheValid = true;
    }

    private static void enqueue(MotionEvent ev, boolean isMove) {
        synchronized (pendingEvents) {
            if (isMove) {
                java.util.Iterator<MotionEvent> it = pendingEvents.iterator();
                while (it.hasNext()) {
                    MotionEvent p = it.next();
                    if (p.getActionMasked() == MotionEvent.ACTION_MOVE) {
                        it.remove();
                        p.recycle();
                    }
                }
            }
            pendingEvents.addLast(ev);
            if (!drainScheduled) {
                drainScheduled = true;
                injectHandler.post(drainRunnable);
            }
        }
    }

    // [RapidTap] จำนวน event ที่ค้างรอส่ง RapidTap เรียกผ่าน reflection เพื่อข้ามรอบแตะตอนคิวล้น
    // (เดิมไม่มีเมธอดนี้ ตัวกันคิวล้นของ RapidTap เลยไม่เคยทำงาน แตะรัวแล้วกล้องหน่วง/ปล่อยปุ่มแล้วยังรัวต่อ)
    public static int pendingCount() {
        final int local;
        synchronized (pendingEvents) {
            local = pendingEvents.size();
        }
        // โหมด shell server: นับ event ที่ส่งไปแล้วแต่ server ยัง inject ไม่เสร็จด้วย
        return forceShizukuOnly ? local : local + ShellServerClient.inFlight();
    }

    // server ยกนิ้วทั้งหมดให้เองเมื่อการเชื่อมต่อหลุด ฝั่งแอปจึงต้องล้างสถานะให้ตรงกัน
    static void onServerDisconnected() {
        if (forceShizukuOnly) return;
        handleInjectFailure(false);
    }

    private static void clearPending() {
        synchronized (pendingEvents) {
            MotionEvent e;
            while ((e = pendingEvents.pollFirst()) != null) e.recycle();
        }
    }

    private static void handleInjectFailure(boolean resetBinder) {
        synchronized (TouchSimulator.class) {
            if (resetBinder) {
                iInputManager = null;
                injectInputEventMethod = null;
            }
            activePointers.clear();
            cacheValid = false;
            gestureDownTime = 0;
        }
        notifyTouches();
        clearPending();
    }

    private static final Runnable drainRunnable = new Runnable() {
        @Override
        public void run() {
            while (true) {
                MotionEvent ev;
                synchronized (pendingEvents) {
                    ev = pendingEvents.pollFirst();
                    if (ev == null) {
                        drainScheduled = false;
                        return;
                    }
                }

                final boolean viaServer = !forceShizukuOnly && ShellServerClient.isConnected();
                final Object im = iInputManager;
                final Method m = injectInputEventMethod;
                if (!viaServer && (im == null || m == null)) {
                    ev.recycle();
                    continue;
                }

                final int action = ev.getAction();
                boolean accepted = true;
                boolean threw = false;
                boolean serverFailed = false;
                Throwable err = null;
                final long t0 = LOG_INJECT_TIMING ? System.nanoTime() : 0L;
                try {
                    if (viaServer) {
                        serverFailed = !ShellServerClient.send(ev);
                    } else {
                        Object result = m.invoke(im, ev, INJECT_MODE);
                        if (result instanceof Boolean) accepted = (Boolean) result;
                    }
                } catch (Throwable t) {
                    threw = true;
                    err = rootCause(t);
                    Log.e(TAG, "Shizuku multi-touch injection error", err);
                } finally {
                    ev.recycle();
                }

                if (LOG_INJECT_TIMING) {
                    final long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
                    if (elapsedMs >= LOG_SLOW_INJECT_MS) {
                        slowCount++;
                        if (elapsedMs > slowMaxMs) slowMaxMs = elapsedMs;
                        final long nowMs = SystemClock.uptimeMillis();
                        if (nowMs - slowLastLogUptime >= LOG_SLOW_SUMMARY_MS) {
                            Log.w(TAG, "inject slow x" + slowCount + " max=" + slowMaxMs + "ms via="
                                    + (viaServer ? "server" : "shizuku"));
                            slowCount = 0;
                            slowMaxMs = 0L;
                            slowLastLogUptime = nowMs;
                        }
                    }
                }

                if (DEBUG_LOG && (action != MotionEvent.ACTION_MOVE || !accepted)) {
                    Log.d(TAG, "inject " + MotionEvent.actionToString(action)
                            + " via=" + (viaServer ? "server" : "shizuku") + " accepted=" + accepted);
                }

                if (accepted && !threw && !serverFailed) failStreak = 0;

                if (serverFailed) {
                    Log.w(TAG, "shell server send failed, resetting state");
                    handleInjectFailure(false);
                    ShellServerClient.ensureConnectedAsync();
                } else if (threw) {
                    if (err instanceof SecurityException) {
                        RomGuide.markNeeded(appContext, "ROM ปฏิเสธสิทธิ์");
                    }
                    handleInjectFailure(true);
                } else if (!accepted) {
                    if (failStreak == 0) {
                        Log.w(TAG, "injectInputEvent returned false (ignored, keeping pointer state)");
                    }
                    if (++failStreak >= REJECT_STREAK_LIMIT) {
                        failStreak = 0;
                        RomGuide.markNeeded(appContext, "ระบบไม่รับ event");
                    }
                }
            }
        }
    };

    // [SHOW TAPS] reports every finger currently held down (called from whichever thread injects)
    public interface TouchListener { void onTouches(int[] ids, float[] xs, float[] ys); }
    private static volatile TouchListener touchListener = null;
    private static long lastNotifyUptime = 0L;
    public static void setTouchListener(TouchListener l) { touchListener = l; }

    private static synchronized void notifyTouches() {
        final TouchListener l = touchListener;
        if (l == null) return;
        final int n = activePointers.size();
        final int[] ids = new int[n];
        final float[] xs = new float[n];
        final float[] ys = new float[n];
        int i = 0;
        for (Map.Entry<Integer, PointerState> e : activePointers.entrySet()) {
            if (i >= n) break;
            ids[i] = e.getKey();
            xs[i] = e.getValue().x;
            ys[i] = e.getValue().y;
            i++;
        }
        l.onTouches(ids, xs, ys);
    }

    private static synchronized void injectSyncState(int targetPointerId, int action, float x, float y) {
        try {
            final boolean isDown = action == MotionEvent.ACTION_DOWN
                    || action == MotionEvent.ACTION_POINTER_DOWN;
            final boolean isUp = action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_POINTER_UP;
            final boolean isCancel = action == MotionEvent.ACTION_CANCEL;

            if (!backendReady()) {
                if (!isDown) {
                    // ส่งไม่ได้ แต่ต้องลบนิ้วออกจากสถานะ ไม่งั้นนิ้วค้าง
                    if (isUp) activePointers.remove(targetPointerId);
                    else if (isCancel) activePointers.clear();
                    else return;
                    cacheValid = false;
                    if (activePointers.isEmpty()) gestureDownTime = 0;
                    notifyTouches();
                    return;
                }
                initBackendAsync();
            }
            if (!backendReady()) {
                Log.w(TAG, "DOWN dropped: ยังไม่มีทางส่ง event (activate.sh ยังไม่รัน และ Shizuku ยังไม่พร้อม)");
                return;
            }
            if (!touchDeviceResolved) {
                touchDeviceId = findTouchDeviceId();
                touchDeviceResolved = true;
            }

            long now = SystemClock.uptimeMillis();

            if (isDown) {
                PointerState existing = activePointers.get(targetPointerId);
                if (existing != null) {
                    injectSyncState(targetPointerId, MotionEvent.ACTION_UP, existing.x, existing.y);
                    now = SystemClock.uptimeMillis();
                }
                if (activePointers.isEmpty()) gestureDownTime = now;
                activePointers.put(targetPointerId,
                        new PointerState(x, y, now, ++downSeq, lowestFreeEventId()));
                cacheValid = false;
            } else if (action == MotionEvent.ACTION_MOVE) {
                PointerState state = activePointers.get(targetPointerId);
                if (state == null) return;
                state.x = x;
                state.y = y;
            } else if (isUp) {
                PointerState state = activePointers.get(targetPointerId);
                if (state == null) return;
                state.x = x;
                state.y = y;
            } else if (isCancel) {
                if (activePointers.isEmpty()) return;
            } else {
                return;
            }

            if (!cacheValid) rebuildCache();
            final int size = cacheSize;
            if (size == 0) return;
            int actionPointerIndex = 0;

            for (int i = 0; i < size; i++) {
                PointerState state = cacheStates[i];

                PROPS[i].clear();
                PROPS[i].id = state.eventId;
                PROPS[i].toolType = MotionEvent.TOOL_TYPE_FINGER;

                COORDS[i].clear();
                COORDS[i].x = state.x;
                COORDS[i].y = state.y;
                COORDS[i].pressure = 1.0f;
                COORDS[i].size = TOUCH_SIZE; // [SIZE FIX] เดิม 1.0f (นิ้วใหญ่ผิดปกติ) -> 0.02f ขนาดนิ้วปกติ

                if (cacheIds[i] == targetPointerId) actionPointerIndex = i;
            }

            int finalAction;
            if (action == MotionEvent.ACTION_MOVE) {
                finalAction = MotionEvent.ACTION_MOVE;
            } else if (isCancel) {
                finalAction = MotionEvent.ACTION_CANCEL;
            } else if (isDown) {
                finalAction = (size > 1)
                        ? (MotionEvent.ACTION_POINTER_DOWN | (actionPointerIndex << MotionEvent.ACTION_POINTER_INDEX_SHIFT))
                        : MotionEvent.ACTION_DOWN;
            } else {
                finalAction = (size > 1)
                        ? (MotionEvent.ACTION_POINTER_UP | (actionPointerIndex << MotionEvent.ACTION_POINTER_INDEX_SHIFT))
                        : MotionEvent.ACTION_UP;
            }

            MotionEvent event = MotionEvent.obtain(
                    gestureDownTime, now, finalAction,
                    size, PROPS, COORDS,
                    0, 0, 1.0f, 1.0f,
                    touchDeviceId, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
            );

            applyDisplayId(event);
            enqueue(event, finalAction == MotionEvent.ACTION_MOVE);

            if (isUp) {
                activePointers.remove(targetPointerId);
                cacheValid = false;
            } else if (isCancel) {
                activePointers.clear();
                cacheValid = false;
            }
            if (activePointers.isEmpty()) {
                gestureDownTime = 0;
            }
            // [lag fix] MOVE แจ้ง listener (show taps) ไม่เกินทุก 16ms เดิมแจ้งทุก event (สูงสุด ~1000 ครั้ง/วินาที)
            // DOWN/UP/CANCEL แจ้งทันทีเหมือนเดิม
            if (action != MotionEvent.ACTION_MOVE) {
                lastNotifyUptime = now;
                notifyTouches();
            } else if (touchListener != null && now - lastNotifyUptime >= 16L) {
                lastNotifyUptime = now;
                notifyTouches();
            }

        } catch (Exception e) {
            Log.e(TAG, "multi-touch injection error", rootCause(e));
            iInputManager = null;
            injectInputEventMethod = null;
            activePointers.clear();
            cacheValid = false;
            gestureDownTime = 0;
            clearPending();
        }
    }

    public static synchronized boolean isPointerDown(int pointerId) {
        return activePointers.containsKey(pointerId);
    }

    public static long simulateDown(final int pointerId, final int x, final int y) {
        if (DEBUG_LOG) Log.d(TAG, "simulateDown ptr=" + pointerId + " at(" + x + "," + y + ")");
        try {
            if (!accessOk()) {
                Log.w(TAG, "simulateDown: ไม่มีทางส่ง event (shell server ไม่เชื่อม และ Shizuku ไม่มีสิทธิ์)");
                return 0;
            }
            final long downTime = SystemClock.uptimeMillis();
            injectSyncState(pointerId, MotionEvent.ACTION_DOWN, (float) x, (float) y);
            if (!isPointerDown(pointerId)) return 0;
            return downTime;
        } catch (Exception e) {
            Log.e(TAG, "simulateDown failed", e);
            return 0;
        }
    }

    public static long simulateDown(final int x, final int y) {
        return simulateDown(0, x, y);
    }

    public static void simulateMove(final long token, final int pointerId, final int x, final int y) {
        injectSyncState(pointerId, MotionEvent.ACTION_MOVE, (float) x, (float) y);
    }

    public static void simulateMove(final long token, final int x, final int y) {
        simulateMove(token, 0, x, y);
    }

    public static void simulateMoveF(final long token, final int pointerId, final float x, final float y) {
        injectSyncState(pointerId, MotionEvent.ACTION_MOVE, x, y);
    }

    public static void simulateUp(final long token, final int pointerId, final int x, final int y) {
        injectSyncState(pointerId, MotionEvent.ACTION_UP, (float) x, (float) y);
    }

    public static void simulateUp(final long token, final int x, final int y) {
        simulateUp(token, 0, x, y);
    }

    public static boolean isHeld(int pointerId) {
        return activePointers.containsKey(pointerId);
    }

    public static void simulatePress(final int pointerId, final int x, final int y) {
        if (activePointers.containsKey(pointerId)) return; // กันกดซ้ำตอนคีย์บอร์ด repeat
        if (!accessOk()) {
            Log.w(TAG, "simulatePress: ไม่มีทางส่ง event (shell server ไม่เชื่อม และ Shizuku ไม่มีสิทธิ์)");
            return;
        }
        injectSyncState(pointerId, MotionEvent.ACTION_DOWN, (float) x, (float) y);
    }

    public static void simulateRelease(final int pointerId) {
        final PointerState s = activePointers.get(pointerId);
        if (s != null) {
            injectSyncState(pointerId, MotionEvent.ACTION_UP, s.x, s.y);
        }
    }

    public static void simulateClick(final int pointerId, final int x, final int y) {
        try {
            if (!accessOk()) {
                Log.w(TAG, "simulateClick: ไม่มีทางส่ง event (shell server ไม่เชื่อม และ Shizuku ไม่มีสิทธิ์)");
                return;
            }
        } catch (Exception e) {
            Log.e(TAG, "simulateClick failed", e);
            return;
        }
        injectSyncState(pointerId, MotionEvent.ACTION_DOWN, (float) x, (float) y);
        final PointerState pressed = activePointers.get(pointerId);
        if (pressed == null) return;
        clickHandler.postDelayed(() -> {
            if (activePointers.get(pointerId) == pressed) {
                injectSyncState(pointerId, MotionEvent.ACTION_UP, (float) x, (float) y);
            }
        }, CLICK_HOLD_MS);
    }

    public static void simulateClick(final int x, final int y) {
        simulateClick(0, x, y);
    }

    public static void releaseTouch() {
        injectSyncState(0, MotionEvent.ACTION_CANCEL, 0f, 0f);
    }

    public static void releaseAllKeys() {
        RapidTap.stopAll(); // หยุดรัวก่อน ไม่งั้นลูปจะแตะต่อ
        releaseTouch();
    }
}