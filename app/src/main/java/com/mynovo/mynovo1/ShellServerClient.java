package com.mynovo.mynovo1;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Parcel;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.function.Consumer;


public final class ShellServerClient {
    private static final String TAG = "ShellServerClient";
    private static final String HOST = "127.0.0.1";
    private static final int FRAME_SIZE = 9;

    public interface KeyListener {
        void onKey(int scanCode, int value);
        void onEscape();
        void onGrabState(int grabbedCount);
        void onDisconnected();

        default void onMouseMove(int dx, int dy) {}

        default void onMouseButton(int code, int value) {}
    }

    private static final Object lock = new Object();
    private static final Object writeLock = new Object();

    private static Context appCtx;
    private static Socket socket;
    private static DataOutputStream out;
    private static volatile boolean connected = false;
    private static boolean connecting = false;
    private static long lastTry = 0;

    private static volatile KeyListener keyListener;
    private static volatile boolean wantGrab = false;
    private static volatile int wantDisplay = -1;

    // event ที่ส่งแล้วแต่ server ยังไม่ตอบรับ (เฟรม type 6)
    private static final java.util.concurrent.atomic.AtomicInteger inFlight =
            new java.util.concurrent.atomic.AtomicInteger();
    // server รุ่นเก่าไม่ส่ง ack: จะไม่นับจนกว่าจะได้ ack ครั้งแรก
    private static volatile boolean ackSeen = false;

    static int inFlight() {
        return connected && ackSeen ? inFlight.get() : 0;
    }

    private static final HandlerThread cmdThread = new HandlerThread("ShellSrvCmd");
    private static final Handler cmdHandler;
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    static {
        cmdThread.start();
        cmdHandler = new Handler(cmdThread.getLooper());
    }

    private ShellServerClient() {}

    public static void setContext(Context c) {
        if (c != null) appCtx = c.getApplicationContext();
    }

    public static boolean isConnected() {
        return connected;
    }

    public static void setKeyListener(KeyListener l) {
        keyListener = l;
    }

    private static void deliver(Consumer<Boolean> cb, boolean value) {
        if (cb == null) return;
        mainHandler.post(() -> cb.accept(value));
    }

    public static void ensureConnectedAsync() {
        if (connected) return;
        synchronized (lock) {
            if (connecting) return;
            long now = SystemClock.uptimeMillis();
            if (now - lastTry < 1000) return;
            lastTry = now;
            connecting = true;
        }
        Thread t = new Thread(ShellServerClient::connectBlocking, "ShellSrvConnect");
        t.setDaemon(true);
        t.start();
    }

    public static void connectAsync(Consumer<Boolean> callback) {
        if (connected) {
            deliver(callback, true);
            return;
        }
        Thread t = new Thread(() -> {
            for (int i = 0; i < 10 && !connected; i++) {
                ensureConnectedAsync();
                try { Thread.sleep(300); } catch (InterruptedException ignored) { }
            }
            deliver(callback, connected);
        }, "ShellSrvConnectAsync");
        t.setDaemon(true);
        t.start();
    }

    private static void connectBlocking() {
        Socket s = null;
        try {
            Context c = appCtx;
            if (c == null) return;
            String token = ShellServerSetup.readToken(c);
            if (token == null) return;

            s = new Socket();
            s.connect(new InetSocketAddress(HOST, InputServer.PORT), 500);
            s.setTcpNoDelay(true);
            s.setKeepAlive(true);
            try { s.setTrafficClass(0x10); } catch (Throwable ignored) { }
            s.setSoTimeout(2000);

            DataOutputStream o = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 4096));
            o.writeUTF(token);
            o.flush();
            int r = s.getInputStream().read();
            if (r != 1) {
                closeQuietly(s);
                return;
            }
            s.setSoTimeout(0);
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 1024));

            synchronized (writeLock) {
                out = o;
                inFlight.set(0);
                ackSeen = false;
            }
            synchronized (lock) { socket = s; }
            connected = true;
            Log.i(TAG, "connected to InputServer");

            final Socket fs = s;
            final DataInputStream fin = in;
            Thread rt = new Thread(() -> readLoop(fs, fin), "ShellSrvRead");
            rt.setDaemon(true);
            rt.start();

            int d = wantDisplay;
            if (d >= 0) writeInts(-4, d);
            if (wantGrab) writeInt(-2);
        } catch (Throwable t) {
            closeQuietly(s);
        } finally {
            synchronized (lock) { connecting = false; }
        }
    }

    private static int i32(byte[] b, int o) {
        return ((b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16)
                | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }

    private static void readLoop(Socket s, DataInputStream in) {
        try { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY); }
        catch (Throwable ignored) { }

        final byte[] f = new byte[FRAME_SIZE];
        try {
            while (true) {
                in.readFully(f);
                int type = f[0] & 0xFF;
                int a = i32(f, 1);
                int b = i32(f, 5);

                if (type == 4) {
                    while (in.available() >= FRAME_SIZE) {
                        in.mark(FRAME_SIZE);
                        in.readFully(f);
                        if ((f[0] & 0xFF) == 4) {
                            a += i32(f, 1);
                            b += i32(f, 5);
                        } else {
                            in.reset(); 
                            break;
                        }
                    }
                }

                if (type == 6) {
                    final int n = a;
                    ackSeen = true;
                    inFlight.updateAndGet(v -> Math.max(0, v - n));
                    continue;
                }

                KeyListener l = keyListener;
                if (l == null) continue;
                if (type == 1) l.onKey(a, b);
                else if (type == 2) l.onEscape();
                else if (type == 3) l.onGrabState(a);
                else if (type == 4) l.onMouseMove(a, b);   
                else if (type == 5) l.onMouseButton(a, b);
            }
        } catch (Throwable ignored) {
        }
        dropConnection(s);
    }

    private static void dropConnection(Socket s) {
        boolean was = false;
        Socket toClose = null;
        synchronized (lock) {
            if (s != null && socket != s) {
                toClose = s;
            } else {
                was = socket != null;
                toClose = socket;
                socket = null;
                connected = false;
            }
        }
        synchronized (writeLock) {
            if (was) out = null;
        }
        closeQuietly(toClose);
        if (was) {
            Log.i(TAG, "disconnected from InputServer");
            TouchSimulator.onServerDisconnected();
            KeyListener l = keyListener;
            if (l != null) l.onDisconnected();
        }
    }

    private static void closeQuietly(Socket s) {
        if (s == null) return;
        try { s.close(); } catch (IOException ignored) { }
    }

    private static boolean writeInt(int v) {
        try {
            synchronized (writeLock) {
                DataOutputStream o = out;
                if (o == null) return false;
                o.writeInt(v);
                o.flush();
            }
            return true;
        } catch (IOException e) {
            dropConnection(null);
            return false;
        }
    }

    private static boolean writeInts(int v1, int v2) {
        try {
            synchronized (writeLock) {
                DataOutputStream o = out;
                if (o == null) return false;
                o.writeInt(v1);
                o.writeInt(v2);
                o.flush();
            }
            return true;
        } catch (IOException e) {
            dropConnection(null);
            return false;
        }
    }

    public static boolean send(MotionEvent ev) {
        if (!connected) return false;
        Parcel p = Parcel.obtain();
        try {
            ev.writeToParcel(p, 0);
            byte[] b = p.marshall();
            synchronized (writeLock) {
                DataOutputStream o = out;
                if (o == null) return false;
                inFlight.incrementAndGet();
                o.writeInt(b.length);
                o.write(b);
                o.flush();
            }
            return true;
        } catch (IOException e) {
            dropConnection(null);
            return false;
        } finally {
            p.recycle();
        }
    }

    public static boolean requestKbGrab(boolean on) {
        wantGrab = on;
        if (on && !connected) {
            ensureConnectedAsync();
            return false;
        }
        cmdHandler.post(() -> {
            if (connected) writeInt(wantGrab ? -2 : -3);
        });
        return connected;
    }

    public static void setServerDisplayId(int displayId) {
        wantDisplay = displayId;
        if (!connected) {
            ensureConnectedAsync();
            return;
        }
        cmdHandler.post(() -> {
            if (connected) writeInts(-4, wantDisplay);
        });
    }

    public static void stopServer() {
        cmdHandler.post(() -> {
            if (connected) writeInt(-1);
        });
    }

    public static void stopServerAsync(Consumer<Boolean> callback) {
        cmdHandler.post(() -> {
            boolean sent = connected && writeInt(-1);
            if (sent) dropConnection(null);
            deliver(callback, sent);
        });
    }

    public static void disconnect() {
        dropConnection(null);
    }
}