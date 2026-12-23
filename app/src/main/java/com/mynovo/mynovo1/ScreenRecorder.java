package com.mynovo.mynovo1;

import android.content.ContentValues;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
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
import android.os.Process;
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
 *   1) normal recording : start ... stop -> one mp4 file
 *   2) instant replay   : last N seconds kept in RAM, "save" writes them to an mp4 file
 * Audio (optional, chosen with setAudio): phone sound (AudioPlaybackCapture, Android 10+)
 * and/or microphone, mixed into ONE AAC track. Needs the RECORD_AUDIO permission.
 */
public class ScreenRecorder {

    public interface Listener {
        void onStateChanged();
        void onSaved(String fileName);
        void onError(String message);
    }

    private static final String TAG = "ScreenRec";
    private static final long KEEP_EXTRA_US = 1_500_000L;
    private static final int MAX_LONG_SIDE = 3840;
    // ring buffer memory cap: a share of the app heap (bigger with android:largeHeap="true")
    private static final long MAX_RING_BYTES = (long) (Runtime.getRuntime().maxMemory() * 0.35);
    private static final int A_RATE = 44100;
    private static final int A_FRAMES = 1024; // frames per read chunk
    private static final int A_BITRATE = 128_000;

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
        int atrack = -1; // audio track, -1 = none
    }

    /** An encoder that can handle the requested size / fps / bitrate. */
    static final class Pick {
        final String codec, mime;
        final boolean cbr;
        Pick(String c, String m, boolean b) { codec = c; mime = m; cbr = b; }
    }

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Listener listener;

    // ---- settings (take effect the next time the pipeline starts) ----
    private int targetShort = 720;
    private int bitrate = 8_000_000;
    private int fps = 60;

    // ---- pipeline ----
    private MediaProjection projection;
    private VirtualDisplay vd;
    private MediaCodec encoder;
    private Surface inputSurface;
    private Thread drainThread;
    private volatile boolean running = false;
    private volatile MediaFormat outFormat;
    private int screenW, screenH, dpi;

    // The VirtualDisplay (and the MediaProjection that owns it) is kept ALIVE between recordings.
    // Reason: on Android 14+ a projection can create only ONE VirtualDisplay, so before every new recording the
    // app had to show the capture-consent activity on top of the game. That pushed the game into the background
    // and it froze for several seconds after recording started. Now the consent is asked only once;
    // later recordings just attach a new encoder surface to the same VirtualDisplay (no activity switch).
    private int vdW, vdH;
    // when nothing is recording / replaying for this long, the capture session is released (privacy icon goes away)
    private static final long IDLE_RELEASE_MS = 60 * 60_000L; // [NO FREEZE] ask for capture consent less often
    private final Runnable idleRelease = this::idleReleaseNow;

    private synchronized void idleReleaseNow() {
        if (!recording && !replayOn && !running) {
            stopPipeline(true);
            fireState();
        }
    }

    // ---- audio (settings take effect the next time the pipeline starts) ----
    private boolean audioInternal = true; // [SOUND] phone sound on unless setAudio() says otherwise
    private boolean audioMic = false;
    private Thread audioThread;
    private volatile boolean audioActive = false;
    private volatile MediaFormat audioFormat;
    private final ArrayDeque<Sample> audioRing = new ArrayDeque<>();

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
    public synchronized void setQuality(int shortSidePx, int bitrateKbps, int framesPerSecond) {
        targetShort = Math.max(360, Math.min(2160, shortSidePx));
        bitrate = Math.max(1000, Math.min(150_000, bitrateKbps)) * 1000;
        fps = Math.max(15, Math.min(144, framesPerSecond));
    }

    /** Audio sources: phone sound and/or microphone. Takes effect the next time the pipeline starts. */
    public synchronized void setAudio(boolean internal, boolean mic) {
        audioInternal = internal;
        audioMic = mic;
    }

    /** Video size for a screen and a target short side; keeps the aspect ratio, long side max 3840. */
    static int[] videoSize(int sw, int sh, int shortSide) {
        float s = Math.min((float) shortSide / Math.min(sw, sh), (float) MAX_LONG_SIDE / Math.max(sw, sh));
        return new int[]{align16(Math.round(sw * s)), align16(Math.round(sh * s))};
    }

    private static boolean isHardware(MediaCodecInfo info) {
        if (Build.VERSION.SDK_INT >= 29) return info.isHardwareAccelerated();
        String n = info.getName().toLowerCase(Locale.US);
        return !n.startsWith("omx.google.") && !n.startsWith("c2.android.");
    }

    /** Returns null if no encoder on this phone supports the combination.
     *  Hardware encoders first (H.264, then HEVC); software only as a last resort. */
    static Pick pick(int w, int h, int fps, int bps) {
        String[] mimes = Build.VERSION.SDK_INT >= 24
                ? new String[]{MediaFormat.MIMETYPE_VIDEO_AVC, MediaFormat.MIMETYPE_VIDEO_HEVC}
                : new String[]{MediaFormat.MIMETYPE_VIDEO_AVC};
        MediaCodecInfo[] all = new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos();
        for (int pass = 0; pass < 2; pass++) for (String mime : mimes) {
            for (MediaCodecInfo info : all) {
                if (!info.isEncoder()) continue;
                if (isHardware(info) != (pass == 0)) continue;
                try {
                    MediaCodecInfo.CodecCapabilities c = info.getCapabilitiesForType(mime);
                    MediaCodecInfo.VideoCapabilities v = c.getVideoCapabilities();
                    if (v.areSizeAndRateSupported(w, h, fps) && v.getBitrateRange().contains(bps)) {
                        boolean cbr = c.getEncoderCapabilities().isBitrateModeSupported(
                                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR);
                        return new Pick(info.getName(), mime, cbr);
                    }
                } catch (IllegalArgumentException ignored) {} // this codec does not handle this type
            }
        }
        return null;
    }

    /** Call after the user accepted the capture dialog and you got the MediaProjection. */
    public synchronized void attachProjection(MediaProjection p, int sw, int sh, int densityDpi) {
        replayOn = false;
        stopRecording();
        stopPipeline(true);
        projection = p;
        screenW = sw;
        screenH = sh;
        dpi = densityDpi;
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
            stopPipeline(true);
            fireState();
            return false;
        }
        synchronized (recLock) {
            recOut = null;
            recBasePts = -1;
            recWrote = 0;
            recording = true;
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
            synchronized (lock) { ring.clear(); ringBytes = 0; audioRing.clear(); }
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
        final Sample[] asnap;
        final MediaFormat afmt = audioActive ? audioFormat : null;
        synchronized (lock) {
            snap = ring.toArray(new Sample[0]);
            asnap = audioRing.toArray(new Sample[0]);
        }
        final long wantUs = replaySeconds * 1_000_000L;

        new Thread(() -> {
            Out o = null;
            boolean ok = false;
            try {
                if (snap.length == 0) { err("Nothing recorded yet"); return; }
                long lastPts = snap[snap.length - 1].ptsUs;
                int start = -1;
                for (int i = 0; i < snap.length; i++) {
                    if (!snap[i].key()) continue;
                    if (start == -1) start = i;
                    if (lastPts - snap[i].ptsUs >= wantUs) start = i; else break;
                }
                if (start == -1) { err("No key frame in the buffer yet, try again in a second"); return; }

                o = openOut("replay", fmt, asnap.length > 0 ? afmt : null);
                long base = snap[start].ptsUs;
                long lastVideo = snap[snap.length - 1].ptsUs;
                int ai = 0;
                if (o.atrack >= 0) while (ai < asnap.length && asnap[ai].ptsUs < base) ai++;
                // merge video and audio by time so the file is interleaved
                for (int i = start; i < snap.length; i++) {
                    Sample v = snap[i];
                    while (o.atrack >= 0 && ai < asnap.length && asnap[ai].ptsUs <= v.ptsUs) {
                        writeSample(o, o.atrack, asnap[ai++], base);
                    }
                    writeSample(o, o.track, v, base);
                }
                while (o.atrack >= 0 && ai < asnap.length && asnap[ai].ptsUs <= lastVideo) {
                    writeSample(o, o.atrack, asnap[ai++], base);
                }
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

        int[] size = videoSize(screenW, screenH, targetShort);
        int width = size[0], height = size[1];
        Pick p = pick(width, height, fps, bitrate);
        if (p == null) {
            throw new IllegalStateException("not supported: " + width + "x" + height
                    + " " + fps + "fps " + (bitrate / 1_000_000) + "Mbps");
        }

        MediaFormat f = MediaFormat.createVideoFormat(p.mime, width, height);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        if (p.cbr) f.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR);
        // [SMOOTH] 0 = realtime: the encoder keeps up with the frame rate instead of dropping frames under load
        if (Build.VERSION.SDK_INT >= 23) {
            f.setInteger(MediaFormat.KEY_PRIORITY, 0);
            f.setInteger(MediaFormat.KEY_OPERATING_RATE, fps);
        }
        if (Build.VERSION.SDK_INT >= 29) f.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps);
        f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 500_000L);

        Log.i(TAG, "video encoder: " + p.codec + " " + width + "x" + height + " @" + fps);
        encoder = MediaCodec.createByCodecName(p.codec);
        encoder.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        inputSurface = encoder.createInputSurface();
        encoder.start();

        main.removeCallbacks(idleRelease);
        if (vd == null) {
            // Android 14+: a callback must be registered BEFORE createVirtualDisplay
            projection.registerCallback(projCb, main);
            vd = projection.createVirtualDisplay("BlueMouseRec", width, height, dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, inputSurface, null, null);
            vdW = width;
            vdH = height;
        } else {
            // reuse the existing VirtualDisplay: no new consent, no activity switch, the game keeps running
            if (vdW != width || vdH != height) {
                try { vd.resize(width, height, dpi); vdW = width; vdH = height; } catch (Throwable ignored) {}
            }
            vd.setSurface(inputSurface);
        }

        running = true;
        drainThread = new Thread(this::drainLoop, "RecDrain");
        drainThread.start();

        startAudio(); // never throws: on any problem the recording simply has no sound
    }

    /** Soft stop: stops the encoder / audio but keeps the projection + VirtualDisplay for the next recording. */
    private void stopPipeline() { stopPipeline(false); }

    private void stopPipeline(boolean releaseProjection) {
        running = false;
        Thread t = drainThread;
        drainThread = null;
        if (t != null && t != Thread.currentThread()) {
            try { t.join(1500); } catch (InterruptedException ignored) {}
        }
        Thread at = audioThread;
        audioThread = null;
        if (at != null && at != Thread.currentThread()) {
            try { at.join(1500); } catch (InterruptedException ignored) {}
        }
        audioActive = false;
        audioFormat = null;
        if (releaseProjection) {
            try { if (vd != null) vd.release(); } catch (Throwable ignored) {}
            vd = null;
        } else {
            // keep the VirtualDisplay but stop feeding the encoder that is about to be released
            try { if (vd != null) vd.setSurface(null); } catch (Throwable ignored) {}
        }
        try { if (encoder != null) encoder.stop(); } catch (Throwable ignored) {}
        try { if (encoder != null) encoder.release(); } catch (Throwable ignored) {}
        encoder = null;
        try { if (inputSurface != null) inputSurface.release(); } catch (Throwable ignored) {}
        inputSurface = null;
        outFormat = null;
        if (projection != null && releaseProjection) {
            main.removeCallbacks(idleRelease);
            try { projection.unregisterCallback(projCb); } catch (Throwable ignored) {}
            try { projection.stop(); } catch (Throwable ignored) {}
            projection = null;
        } else if (projection != null) {
            // soft stop: release the capture session automatically if it stays unused for a long time
            main.removeCallbacks(idleRelease);
            main.postDelayed(idleRelease, IDLE_RELEASE_MS);
        }
        synchronized (lock) { ring.clear(); ringBytes = 0; audioRing.clear(); }
    }

    private void requestKeyFrame() {
        try {
            Bundle b = new Bundle();
            b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
            encoder.setParameters(b);
        } catch (Throwable ignored) {}
    }

    private void drainLoop() {
        // [SMOOTH] empty the encoder ahead of ordinary background work
        Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY);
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
                outFormat = enc.getOutputFormat();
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
                    if (!s.key()) return;
                    MediaFormat f = outFormat;
                    if (f == null) return;
                    MediaFormat af = audioFormat;
                    if (audioActive && af == null) return; // wait until the audio encoder has its format
                    recOut = openOut("rec", f, audioActive ? af : null);
                    recBasePts = s.ptsUs;
                }
                writeSample(recOut, recOut.track, s, recBasePts);
                recWrote++;
            } catch (Throwable t) {
                Log.e(TAG, "writeRec failed", t);
                err("Recording failed: " + t.getMessage());
                main.post(this::stopRecording);
            }
        }
    }

    // ===================== audio =====================

    private boolean hasMicPermission() {
        return ctx.checkPermission(android.Manifest.permission.RECORD_AUDIO,
                Process.myPid(), Process.myUid()) == PackageManager.PERMISSION_GRANTED;
    }

    private AudioRecord buildInternalRecord() {
        if (Build.VERSION.SDK_INT < 29) { err("Phone sound needs Android 10 or newer"); return null; }
        try {
            AudioPlaybackCaptureConfiguration cfg = new AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build();
            AudioFormat fmt = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(A_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build();
            int min = AudioRecord.getMinBufferSize(A_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            AudioRecord ar = new AudioRecord.Builder()
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(Math.max(min * 4, 32768))
                    .setAudioPlaybackCaptureConfig(cfg)
                    .build();
            if (ar.getState() != AudioRecord.STATE_INITIALIZED) { ar.release(); throw new IllegalStateException("not initialized"); }
            return ar;
        } catch (Throwable t) {
            Log.e(TAG, "phone sound capture failed", t);
            err("Phone sound capture failed: " + t.getMessage());
            return null;
        }
    }

    private AudioRecord buildMicRecord() {
        try {
            int min = AudioRecord.getMinBufferSize(A_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            AudioRecord ar = new AudioRecord(MediaRecorder.AudioSource.MIC, A_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min * 4, 16384));
            if (ar.getState() != AudioRecord.STATE_INITIALIZED) { ar.release(); throw new IllegalStateException("not initialized"); }
            return ar;
        } catch (Throwable t) {
            Log.e(TAG, "mic failed", t);
            err("Microphone failed: " + t.getMessage());
            return null;
        }
    }

    /** Starts the audio thread if a source is chosen. Any failure only means "no sound". */
    private void startAudio() {
        if (!audioInternal && !audioMic) return;
        if (!hasMicPermission()) { err("Allow the Microphone (RECORD_AUDIO) permission for this app to record sound"); return; }
        AudioRecord inRec = null, micRec = null;
        MediaCodec aenc = null;
        try {
            if (audioInternal) inRec = buildInternalRecord();
            if (audioMic) micRec = buildMicRecord();
            if (inRec == null && micRec == null) return;

            MediaFormat af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, A_RATE, 2);
            af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            af.setInteger(MediaFormat.KEY_BIT_RATE, A_BITRATE);
            af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
            aenc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            aenc.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            aenc.start();
        } catch (Throwable t) {
            Log.e(TAG, "audio setup failed", t);
            err("Audio setup failed: " + t.getMessage());
            try { if (inRec != null) inRec.release(); } catch (Throwable ignored) {}
            try { if (micRec != null) micRec.release(); } catch (Throwable ignored) {}
            try { if (aenc != null) aenc.release(); } catch (Throwable ignored) {}
            return;
        }
        final AudioRecord fi = inRec, fm = micRec;
        final MediaCodec fe = aenc;
        audioFormat = null;
        audioActive = true;
        audioThread = new Thread(() -> audioLoop(fi, fm, fe), "RecAudio");
        audioThread.start();
    }

    private boolean readFull(AudioRecord ar, short[] buf, int len) {
        int got = 0;
        while (got < len && running) {
            int n = ar.read(buf, got, len - got);
            if (n < 0) return false;
            got += n;
        }
        return got == len;
    }

    private void audioLoop(AudioRecord inRec, AudioRecord micRec, MediaCodec enc) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO); // [SMOOTH] no crackle / gaps
        final int fr = A_FRAMES;
        final short[] inBuf = new short[fr * 2];
        final short[] micBuf = new short[fr];
        final byte[] bytes = new byte[fr * 4];
        final MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
        AudioRecord in = inRec, mic = micRec; // sources still alive
        long anchorUs = -1, frames = 0;
        try {
            if (in != null) in.startRecording();
            if (mic != null) mic.startRecording();
            while (running && (in != null || mic != null)) {
                if (in != null && !readFull(in, inBuf, fr * 2)) {
                    if (!running) break;
                    err("Phone sound stopped"); in = null; continue;
                }
                if (mic != null && !readFull(mic, micBuf, fr)) {
                    if (!running) break;
                    err("Microphone stopped"); mic = null; continue;
                }
                long chunkStartUs = System.nanoTime() / 1000 - (long) fr * 1_000_000L / A_RATE;
                if (anchorUs < 0) anchorUs = chunkStartUs;
                long ptsUs = anchorUs + frames * 1_000_000L / A_RATE;
                long drift = chunkStartUs - ptsUs;
                if (Math.abs(drift) > 80_000) { anchorUs += drift; ptsUs += drift; } // re-sync with the video clock
                frames += fr;

                                for (int i = 0; i < fr; i++) {
                    float lf = 0f, rf = 0f;
                    if (in != null) { lf = inBuf[2 * i]; rf = inBuf[2 * i + 1]; }
                    if (mic != null) { float m = micBuf[i]; lf += m; rf += m; }
                    int l = Math.round(lf), r = Math.round(rf);
                    if (l > 32767) l = 32767; else if (l < -32768) l = -32768;
                    if (r > 32767) r = 32767; else if (r < -32768) r = -32768;
                    int o = i * 4;
                    bytes[o] = (byte) l;
                    bytes[o + 1] = (byte) (l >> 8);
                    bytes[o + 2] = (byte) r;
                    bytes[o + 3] = (byte) (r >> 8);
                }
                feedAudio(enc, bytes, bytes.length, ptsUs, bi);
                drainAudio(enc, bi);
            }
        } catch (Throwable t) {
            Log.e(TAG, "audio loop failed", t);
            if (running) err("Audio stopped: " + t.getMessage());
        } finally {
            audioActive = false;
            try { if (inRec != null) inRec.stop(); } catch (Throwable ignored) {}
            try { if (micRec != null) micRec.stop(); } catch (Throwable ignored) {}
            try { if (inRec != null) inRec.release(); } catch (Throwable ignored) {}
            try { if (micRec != null) micRec.release(); } catch (Throwable ignored) {}
            try { enc.stop(); } catch (Throwable ignored) {}
            try { enc.release(); } catch (Throwable ignored) {}
        }
    }

    private void feedAudio(MediaCodec enc, byte[] data, int len, long ptsUs, MediaCodec.BufferInfo bi) {
        int off = 0;
        while (off < len && running) {
            int idx = enc.dequeueInputBuffer(10_000);
            if (idx < 0) { drainAudio(enc, bi); continue; }
            ByteBuffer in = enc.getInputBuffer(idx);
            if (in == null) continue;
            in.clear();
            int n = Math.min(in.capacity(), len - off);
            n -= n % 4; // whole stereo frames only
            if (n <= 0) { enc.queueInputBuffer(idx, 0, 0, ptsUs, 0); return; }
            in.put(data, off, n);
            long p = ptsUs + (long) (off / 4) * 1_000_000L / A_RATE;
            enc.queueInputBuffer(idx, 0, n, p, 0);
            off += n;
        }
    }

    private void drainAudio(MediaCodec enc, MediaCodec.BufferInfo bi) {
        while (true) {
            int i = enc.dequeueOutputBuffer(bi, 0);
            if (i == MediaCodec.INFO_TRY_AGAIN_LATER) return;
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                audioFormat = enc.getOutputFormat();
                if (recording) requestKeyFrame(); // the file can open now, do not wait for the next key frame
            } else if (i >= 0) {
                try {
                    ByteBuffer buf = enc.getOutputBuffer(i);
                    boolean config = (bi.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                    if (buf != null && bi.size > 0 && !config) {
                        byte[] d = new byte[bi.size];
                        buf.position(bi.offset);
                        buf.limit(bi.offset + bi.size);
                        buf.get(d);
                        handleAudio(new Sample(d, bi.presentationTimeUs, 0));
                    }
                } finally {
                    try { enc.releaseOutputBuffer(i, false); } catch (Throwable ignored) {}
                }
            }
        }
    }

    private void handleAudio(Sample s) {
        if (replayOn) {
            synchronized (lock) {
                audioRing.addLast(s);
                final long maxUs = replaySeconds * 1_000_000L + KEEP_EXTRA_US;
                while (audioRing.size() > 1 && s.ptsUs - audioRing.peekFirst().ptsUs > maxUs) audioRing.removeFirst();
            }
        }
        if (recording) {
            synchronized (recLock) {
                Out o = recOut;
                if (!recording || o == null || o.atrack < 0 || s.ptsUs < recBasePts) return;
                try {
                    writeSample(o, o.atrack, s, recBasePts);
                } catch (Throwable t) {
                    Log.e(TAG, "audio write failed", t);
                }
            }
        }
    }

    // ===================== output files =====================

    private Out openOut(String prefix, MediaFormat fmt, MediaFormat afmt) throws IOException {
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
                o.pfd = ctx.getContentResolver().openFileDescriptor(o.uri, "rw");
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
            if (afmt != null) o.atrack = o.mux.addTrack(afmt);
            o.mux.start();
            return o;
        } catch (IOException | RuntimeException e) {
            closeOut(o, false);
            throw e instanceof IOException ? (IOException) e : new IOException(e);
        }
    }

    private static void writeSample(Out o, int track, Sample s, long basePts) {
        MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
        bi.set(0, s.data.length, Math.max(0, s.ptsUs - basePts), s.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME);
        o.mux.writeSampleData(track, ByteBuffer.wrap(s.data), bi);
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