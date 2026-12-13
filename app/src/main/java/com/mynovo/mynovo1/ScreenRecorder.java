package com.mynovo.mynovo1;

import android.content.ContentValues;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.projection.MediaProjection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Log;
import android.view.Surface;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Screen recorder with two modes that share ONE encoder:
 *   1) normal recording : press start ... press stop -> one mp4 file
 *   2) instant replay   : the last N seconds are always kept in RAM (ring buffer),
 *                         press "save" -> those N seconds are written to an mp4 file
 *
 * Pipeline:  MediaProjection -> VirtualDisplay -> MediaCodec (H.264, input Surface)
 *            -> drain thread -> [ring buffer] and/or [live MediaMuxer]
 *
 * The pipeline only runs while replay is ON or a recording is running, so it costs nothing otherwise.
 * When both are off the MediaProjection is released (Android 14+ then asks for consent again).
 * Video only (no audio) in this version.
 */
public class ScreenRecorder {

    public interface Listener {
        void onStateChanged();
        void onSaved(String fileName);
        void onError(String message);
    }

    private static final String TAG = "ScreenRec";
    private static final String MIME = MediaFormat.MIMETYPE_VIDEO_AVC;
    private static final long KEEP_EXTRA_US = 1_500_000L;           // keep a little more than N s so a key frame is always available
    private static final long MAX_RING_BYTES = 96L * 1024 * 1024;   // hard memory cap for the ring buffer

    private static final class Sample {
        final byte[] data;
        final long ptsUs;
        final int flags;
        Sample(byte[] d, long p, int f) { data = d; ptsUs = p; flags = f; }
        boolean key() { return (flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0; }
    }

    private static final class Out {
        MediaMuxer mux;
        ParcelFileDescriptor pfd;
        Uri uri;
        String name;
        int track;
    }

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Listener listener;

    // ---- settings (take effect the next time the pipeline starts) ----
    private int targetShort = 720;          // short side of the video in px
    private int bitrate = 8_000_000;        // bits per second
    private int fps = 60;

    // ---- pipeline ----
    private MediaProjection projection;
    private VirtualDisplay vd;
    private MediaCodec encoder;
    private Surface inputSurface;
    private Thread drainThread;
    private volatile boolean running = false;
    private volatile MediaFormat outFormat;
    private int width, height, dpi;

    // ---- instant replay ----
    private final Object lock = new Object();
    private final ArrayDeque<Sample> ring = new ArrayDeque<>();
    private long ringBytes = 0;
    private volatile boolean replayOn = false;
    private volatile int replaySeconds = 30;
    private final AtomicBoolean saving = new AtomicBoolean(false);

    // ---- normal recording ----
    private final Object recLock = new Object();
    private volatile boolean recording = false;
    private Out recOut = null;
    private long recBasePts = -1;
    private int recWrote = 0;

    private final MediaProjection.Callback projCb = new MediaProjection.Callback() {
        @Override public void onStop() {
            // the user stopped sharing from the system UI (status bar chip / notification)
            main.post(ScreenRecorder.this::shutdownAll);
        }
    };

    public ScreenRecorder(Context appContext) {
        this.ctx = appContext.getApplicationContext();
    }

    public void setListener(Listener l) { listener = l; }

    // ===================== public API =====================

    public boolean hasProjection() { return projection != null; }
    public boolean isRecording() { return recording; }
    public boolean isReplayOn() { return replayOn; }
    public int getReplaySeconds() { return replaySeconds; }

    public void setReplaySeconds(int s) { replaySeconds = Math.max(5, Math.min(120, s)); }

    /** Quality: takes effect the next time the pipeline starts. */
    public void setQuality(int shortSidePx, int bitrateKbps, int framesPerSecond) {
        targetShort = Math.max(360, shortSidePx);
        bitrate = Math.max(1000, bitrateKbps) * 1000;
        fps = Math.max(15, Math.min(60, framesPerSecond));
    }

    /** Call after the user accepted the capture dialog and you got the MediaProjection. */
    public synchronized void attachProjection(MediaProjection p, int screenW, int screenH, int densityDpi) {
        replayOn = false;
        stopRecording();
        stopPipeline(true);
        projection = p;
        dpi = densityDpi;
        float s = Math.min(1f, (float) targetShort / Math.min(screenW, screenH));
        width = align16(Math.round(screenW * s));
        height = align16(Math.round(screenH * s));
    }

    public synchronized boolean startRecording() {
        if (recording) return true;
        if (projection == null) { err("No screen-capture permission"); return false; }
        try {
            startPipeline();
        } catch (Throwable t) {
            Log.e(TAG, "startPipeline failed", t);
            err("Cannot start recorder: " + t.getMessage());
            replayOn = false;
            stopPipeline(true);     // the token may be dead: ask the user again next time
            fireState();
            return false;
        }
        synchronized (recLock) {
            recOut = null;
            recBasePts = -1;
            recWrote = 0;
            recording = true;       // the file is created lazily on the first key frame (see writeRec)
        }
        requestKeyFrame();
        fireState();
        return true;
    }

    public synchronized void stopRecording() {
        final Out o;
        final int wrote;
        synchronized (recLock) {
            if (!recording) return;
            recording = false;
            o = recOut;
            wrote = recWrote;
            recOut = null;
            recWrote = 0;
        }
        if (o != null) {
            boolean ok = closeOut(o, wrote > 0);
            if (ok && wrote > 0) fireSaved(o.name);
        }
        maybeStopPipeline();
        fireState();
    }

    public synchronized void setReplayEnabled(boolean on) {
        if (on == replayOn) return;
        if (on) {
            if (projection == null) { err("No screen-capture permission"); return; }
            try {
                startPipeline();
            } catch (Throwable t) {
                Log.e(TAG, "startPipeline failed", t);
                err("Cannot start recorder: " + t.getMessage());
                stopPipeline(true);
                fireState();
                return;
            }
            replayOn = true;
        } else {
            replayOn = false;
            synchronized (lock) { ring.clear(); ringBytes = 0; }
            maybeStopPipeline();
        }
        fireState();
    }

    /** Write the last N seconds to a file (runs on a background thread). */
    public void saveReplay() {
        if (!replayOn || !running) { err("Instant replay is not ON"); return; }
        final MediaFormat fmt = outFormat;
        if (fmt == null) { err("Nothing recorded yet"); return; }
        if (!saving.compareAndSet(false, true)) return;

        final Sample[] snap;
        synchronized (lock) { snap = ring.toArray(new Sample[0]); }
        final long wantUs = replaySeconds * 1_000_000L;

        new Thread(() -> {
            Out o = null;
            boolean ok = false;
            try {
                if (snap.length == 0) { err("Nothing recorded yet"); return; }
                long lastPts = snap[snap.length - 1].ptsUs;
                // start at the last key frame that is at least N seconds old (so we get >= N seconds),
                // or at the first key frame in the buffer if the buffer is shorter than N seconds
                int start = -1;
                for (int i = 0; i < snap.length; i++) {
                    if (!snap[i].key()) continue;
                    if (start == -1) start = i;
                    if (lastPts - snap[i].ptsUs >= wantUs) start = i; else break;
                }
                if (start == -1) { err("No key frame in the buffer yet, try again in a second"); return; }

                o = openOut("replay", fmt);
                long base = snap[start].ptsUs;
                for (int i = start; i < snap.length; i++) writeSample(o, snap[i], base);
                ok = true;
            } catch (Throwable t) {
                Log.e(TAG, "saveReplay failed", t);
                err("Save failed: " + t.getMessage());
            } finally {
                if (o != null) {
                    boolean closed = closeOut(o, ok);
                    if (ok && closed) fireSaved(o.name);
                }
                saving.set(false);
            }
        }, "ReplaySave").start();
    }

    /** Stop everything and release the projection (call from Service.onDestroy). */
    public synchronized void release() {
        replayOn = false;
        stopRecording();
        stopPipeline(true);
        listener = null;
    }

    // ===================== pipeline =====================

    private synchronized void shutdownAll() {
        replayOn = false;
        stopRecording();
        stopPipeline(true);
        fireState();
    }

    private void maybeStopPipeline() {
        if (!replayOn && !recording) stopPipeline();
    }

    private void startPipeline() throws IOException {
        if (running) return;
        if (projection == null) throw new IllegalStateException("no projection");

        MediaFormat f = MediaFormat.createVideoFormat(MIME, width, height);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);                 // 1 key frame / second -> replay can start every second
        f.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR);
        if (Build.VERSION.SDK_INT >= 23) f.setInteger(MediaFormat.KEY_PRIORITY, 0);   // real-time
        f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 500_000L);   // static screen still produces frames

        encoder = MediaCodec.createEncoderByType(MIME);
        encoder.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        inputSurface = encoder.createInputSurface();
        encoder.start();

        // Android 14+: a callback must be registered BEFORE createVirtualDisplay
        projection.registerCallback(projCb, main);
        vd = projection.createVirtualDisplay("BlueMouseRec", width, height, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, inputSurface, null, null);

        running = true;
        drainThread = new Thread(this::drainLoop, "RecDrain");
        drainThread.start();
    }

    /**
     * Stop encoding. Android 14+: the projection token is single-use, so it is released (the user is asked again next time).
     * Android 13 and below: the projection is kept, so starting/stopping a recording again needs no dialog.
     */
    private void stopPipeline() { stopPipeline(Build.VERSION.SDK_INT >= 34); }

    private void stopPipeline(boolean releaseProjection) {
        running = false;
        Thread t = drainThread;
        drainThread = null;
        if (t != null && t != Thread.currentThread()) {
            try { t.join(1500); } catch (InterruptedException ignored) {}
        }
        try { if (vd != null) vd.release(); } catch (Throwable ignored) {}
        vd = null;
        try { if (encoder != null) encoder.stop(); } catch (Throwable ignored) {}
        try { if (encoder != null) encoder.release(); } catch (Throwable ignored) {}
        encoder = null;
        try { if (inputSurface != null) inputSurface.release(); } catch (Throwable ignored) {}
        inputSurface = null;
        outFormat = null;
        if (projection != null) {
            try { projection.unregisterCallback(projCb); } catch (Throwable ignored) {}
            if (releaseProjection) {
                try { projection.stop(); } catch (Throwable ignored) {}
                projection = null;
            }
        }
        synchronized (lock) { ring.clear(); ringBytes = 0; }
    }

    private void requestKeyFrame() {
        try {
            Bundle b = new Bundle();
            b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
            encoder.setParameters(b);
        } catch (Throwable ignored) {}
    }

    private void drainLoop() {
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        final MediaCodec enc = encoder;
        boolean failed = false;
        while (running) {
            int idx;
            try {
                idx = enc.dequeueOutputBuffer(info, 10_000);
            } catch (Throwable t) {
                failed = running;
                Log.e(TAG, "dequeue failed", t);
                break;
            }
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                outFormat = enc.getOutputFormat();     // contains the codec config the muxer needs
            } else if (idx >= 0) {
                try {
                    ByteBuffer buf = enc.getOutputBuffer(idx);
                    boolean config = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                    if (buf != null && info.size > 0 && !config) {
                        byte[] d = new byte[info.size];
                        buf.position(info.offset);
                        buf.limit(info.offset + info.size);
                        buf.get(d);
                        handleSample(new Sample(d, info.presentationTimeUs, info.flags));
                    }
                } catch (Throwable t) {
                    Log.e(TAG, "sample failed", t);
                } finally {
                    try { enc.releaseOutputBuffer(idx, false); } catch (Throwable ignored) {}
                }
            }
        }
        if (failed) {
            err("Encoder stopped unexpectedly");
            main.post(this::shutdownAll);
        }
    }

    private void handleSample(Sample s) {
        if (replayOn) {
            synchronized (lock) {
                ring.addLast(s);
                ringBytes += s.data.length;
                final long maxUs = replaySeconds * 1_000_000L + KEEP_EXTRA_US;
                while (ring.size() > 1 && (s.ptsUs - ring.peekFirst().ptsUs > maxUs || ringBytes > MAX_RING_BYTES)) {
                    ringBytes -= ring.removeFirst().data.length;
                }
            }
        }
        if (recording) writeRec(s);
    }

    private void writeRec(Sample s) {
        synchronized (recLock) {
            if (!recording) return;
            try {
                if (recOut == null) {
                    if (!s.key()) return;                 // the file must start on a key frame
                    MediaFormat f = outFormat;
                    if (f == null) return;
                    recOut = openOut("rec", f);
                    recBasePts = s.ptsUs;
                }
                writeSample(recOut, s, recBasePts);
                recWrote++;
            } catch (Throwable t) {
                Log.e(TAG, "writeRec failed", t);
                err("Recording failed: " + t.getMessage());
                main.post(this::stopRecording);           // closes the file and cleans up
            }
        }
    }

    // ===================== output files =====================

    private Out openOut(String prefix, MediaFormat fmt) throws IOException {
        String name = prefix + "_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".mp4";
        Out o = new Out();
        o.name = name;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                cv.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/BlueMouse");
                cv.put(MediaStore.MediaColumns.IS_PENDING, 1);
                o.uri = ctx.getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv);
                if (o.uri == null) throw new IOException("MediaStore insert failed");
                o.pfd = ctx.getContentResolver().openFileDescriptor(o.uri, "rw");   // the mp4 muxer needs a seekable fd
                if (o.pfd == null) throw new IOException("cannot open file");
                o.mux = new MediaMuxer(o.pfd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            } else {
                File dir = ctx.getExternalFilesDir(Environment.DIRECTORY_MOVIES);
                if (dir == null) throw new IOException("no storage");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                o.mux = new MediaMuxer(new File(dir, name).getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            }
            o.track = o.mux.addTrack(fmt);
            o.mux.start();
            return o;
        } catch (IOException | RuntimeException e) {
            closeOut(o, false);
            throw e instanceof IOException ? (IOException) e : new IOException(e);
        }
    }

    private static void writeSample(Out o, Sample s, long basePts) {
        MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
        bi.set(0, s.data.length, Math.max(0, s.ptsUs - basePts), s.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME);
        o.mux.writeSampleData(o.track, ByteBuffer.wrap(s.data), bi);
    }

    /** returns true if the file is complete and published */
    private boolean closeOut(Out o, boolean keep) {
        boolean ok = keep;
        try { if (o.mux != null) o.mux.stop(); } catch (Throwable t) { ok = false; }
        try { if (o.mux != null) o.mux.release(); } catch (Throwable ignored) {}
        try { if (o.pfd != null) o.pfd.close(); } catch (Throwable ignored) {}
        if (o.uri != null) {
            try {
                if (ok) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    ctx.getContentResolver().update(o.uri, cv, null, null);
                } else {
                    ctx.getContentResolver().delete(o.uri, null, null);
                }
            } catch (Throwable ignored) {}
        }
        return ok;
    }

    // ===================== helpers =====================

    private static int align16(int v) { return Math.max(16, (v + 8) / 16 * 16); }

    private void fireState() {
        main.post(() -> { Listener l = listener; if (l != null) l.onStateChanged(); });
    }

    private void fireSaved(final String name) {
        main.post(() -> { Listener l = listener; if (l != null) l.onSaved(name); });
    }

    private void err(final String msg) {
        main.post(() -> { Listener l = listener; if (l != null) l.onError(msg); });
    }
}
