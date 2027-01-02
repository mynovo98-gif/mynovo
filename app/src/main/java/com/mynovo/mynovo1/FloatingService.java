package com.mynovo.mynovo1;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import rikka.shizuku.Shizuku;

public class FloatingService extends Service implements MouseController.MouseEventListener {

    public static final String ACTION_STOP = "com.mynovo.mynovo1.ACTION_STOP_FLOATING";

    // Shared with KeyBlockService: stops the Windows key from leaving to the home screen
    public static volatile boolean blockMetaKey = false;
    // Shared with FilePickerActivity: while picking a file, the monitor must not shut the system down
    public static volatile boolean pickerOpen = false;
    public static volatile FloatingService instance = null;

    private WindowManager windowManager;

    private android.view.Display targetDisplay;
    private Context displayContext;

    // gameDisplayId: -1 = phone screen (default), >0 = external display (DeX)
    private volatile int gameDisplayId = -1;
    // forcedDisplayId: only a "hint" from the Intent (no longer locks); the real value comes from the display the game is actually running on
    private volatile int forcedDisplayId = -1;

    // Hotkey to show/hide all buttons (-1 = not set), stored permanently in prefs
    private volatile int toggleBtnsKeyId = -1;
    private boolean isWaitingToggleKey = false;
    private Runnable cancelToggleKeyRunnable = null;
    private Button btnToggleKeyRef = null;

    // [TOGGLE KEY HOLD] short press on the hotkey = toggle buttons hidden/shown (as before);
    // holding the hotkey for 0.5 s = hide the logo AND all buttons together (same hold duration as the logo's own long-press).
    private boolean toggleKeyLongPressFired = false;
    private final Runnable toggleKeyLongPressRunnable = new Runnable() {
        @Override public void run() {
            if (destroyed || isEditModeActive() || !isTargetInForeground) return;
            toggleKeyLongPressFired = true;
            hideLogoAndButtonsByHold();
        }
    };

    // ===== [KB] Exclusive keyboard grab (kbgrab via InputServer / ShellServerClient) =====
    // kbGrabEnabled   : user enabled this feature (system settings), stored permanently in prefs
    // kbEscaped       : user pressed Ctrl+Esc to release temporarily (reset when returning to the game or tapping the button in settings)
    // kbGrabRequested : whether a grab is currently requested
    // kbGrabCount     : number of keyboards actually grabbed (0 = failed / no keyboard)
    private volatile boolean kbGrabEnabled = true;
    private volatile boolean kbEscaped = false;
    private volatile boolean kbGrabRequested = false;
    private volatile int kbGrabCount = 0;
    private boolean settingsTextEditing = false;
    private Button btnKbGrabRef = null; // [FPS] no longer shown in the menu, kept so other code does not break
    private long kbDownTime = 0;
    // [lag fix] limit how often we retry connecting to InputServer
    private long lastKbReconnectAt = 0;

    // ===== [FPS] Toggle the floating FPS display =====
    private FpsOverlay fpsOverlay;
    private RealFpsMonitor realFpsMonitor;
    private Button btnFpsToggleRef = null;

    // ===== [RECOIL] Recoil compensation (hold fire -> pull the view up/down) =====
    private volatile boolean recoilOn = false;
    private volatile int recoilDir = 1;          // 1 = pull down, -1 = pull up
    private volatile int recoilStrength = 20;    // 0-100
    // [RECOIL PATTERN] strength (0-200) for every RECOIL_STEP_MS of firing; empty = use recoilStrength
    private static final long RECOIL_STEP_MS = 50;
    private static final int RECOIL_PATTERN_MAX = 200;
    private volatile String recoilPatternText = "";
    private volatile int[] recoilPattern = new int[0];
    private long recoilStartNs = 0;
    private Button btnRecoilToggle = null;
    private Button btnRecoilDown = null;
    private Button btnRecoilUp = null;
    private volatile boolean recoilRunning = false;

    private volatile int lastExtDisplayId = -1;
    private volatile int lastObservedReal = -1;

    private volatile int pendingExtId = -1;
    private volatile int pendingExtCount = 0;
    private volatile int pendingDefaultCount = 0;

    private boolean overlayInitialized = false;
    private boolean overlayBuilt = false;

    private android.hardware.display.DisplayManager.DisplayListener displayListener;
    private Runnable pendingDisplaySwitch = null;
    private static final long DISPLAY_SWITCH_DEBOUNCE_MS = 700;

    private FrameLayout editModeBackgroundView;
    private WindowManager.LayoutParams editBgParams;
    private long lastBgClickTime = 0;

    private View floatingView;
    private View menuView;
    private View addMenuView;
    private View iconSettingsView;
    private View cloudView;
    private int presetSlot = 0;
    private final Button[] btnSlot = new Button[3];
    private EditText etShareCode;
    private View buttonSettingsView;
    private WindowManager.LayoutParams buttonSettingsParams;

    private WindowManager.LayoutParams floatingParams;
    private WindowManager.LayoutParams menuParams;
    private WindowManager.LayoutParams addMenuParams;
    private WindowManager.LayoutParams configParams;
    private WindowManager.LayoutParams cloudParams;

    // [LOGO FIX] true while the finger is on the floating logo (do not re-attach it during a drag)
    private volatile boolean logoTouching = false;
    // [LOGO FIX] throttle for the logo watchdog
    private long lastLogoGuardAt = 0;

    // [LOGO HIDE] holding the logo for 1 s hides the logo AND all buttons together (needs the show/hide hotkey to be set,
    // because the hotkey is the way to bring them back). The logo also comes back when edit mode opens.
    private static final long LOGO_HIDE_HOLD_MS = 500;
    private boolean logoHiddenByUser = false;
    private boolean logoLongPressFired = false;
    private final Runnable logoLongPressRunnable = new Runnable() {
        @Override public void run() {
            if (destroyed || isEditModeActive() || toggleBtnsKeyId == -1) return;
            logoLongPressFired = true;
            hideLogoAndButtonsByHold();
        }
    };

    // [CURSOR ON ENTRY] when the game is entered the mouse must start as a normal cursor (not in view/lock mode).
    // Set to true as soon as the user toggles the mode by hand so the auto-fix never overrides the user.
    private volatile boolean userChangedMouseMode = false;
    // [CURSOR ON ENTRY] the controller can switch itself into lock mode a moment after it is created / resumed,
    // so the focus guard keeps forcing the normal cursor (throttled) until the user changes the mode by hand.
    private int cursorEnforceCount = 0;
    private long lastCursorEnforceAt = 0;

    // [FLASH TAP] on/off for the D-Pad (saved permanently)
    private boolean flashTapOn = true;
    // [DPAD SPEED] walk button speed level 1-10 (saved permanently)
    private int dpadSpeedLevel = DPadController.DEFAULT_SPEED_LEVEL;
    private int dpadRadiusPct = Math.round(DPadController.DEFAULT_RADIUS_RATIO * 100f); // [DPAD RADIUS]
    private Button btnFlashOn = null;
    private Button btnFlashOff = null;

    private View warningDialogView = null;
    private WindowManager.LayoutParams warningParams;

    private String targetPackage = "";
    private Handler handler = new Handler(Looper.getMainLooper());
    private boolean isChecking = false;
    private boolean isMenuShown = false;

    private volatile boolean destroyed = false;
    private volatile boolean killOnDestroy = false;
    private boolean targetSeen = false;
    private int ownAppCount = 0;
    private long awaySince = 0;
    private static final long AWAY_STOP_MS = 8000;

    // [ENTRY DELAY] wait a moment after entering the game before grabbing keyboard/mouse input,
    // otherwise the game loses focus while starting and the screen stays black
    private static final long ENTRY_DELAY_MS = 600;
    private long kbGrabNotBefore = 0;
    private static final long BUILD_DELAY_MS = 150; // [FAST OPEN] overlay build delay

    private volatile boolean isTargetInForeground = true;

    private boolean isTypingMode = false;
    private boolean batchLoading = false;
    // [NO-BLINK] true from the moment a preset starts loading until every button window has been laid out and drawn once.
    // While true all buttons stay at alpha 0 (even if updateEditModeUI/syncButtonsVisibility run), then they are revealed in ONE pass.
    private boolean revealPending = false;
    private final Runnable revealButtonsRunnable = new Runnable() {
        @Override public void run() {
            if (destroyed) return;
            revealPending = false;
            updateEditModeUI(); // sets alpha + touchable flags + hidden state for ALL buttons in one tight pass
        }
    };
    // [NO-BLINK] debounce for the foreground detection (checked every 250 ms): a single odd sample (UsageStats vs Shizuku
    // disagree while the game is still starting) must not hide/show every button window. Needs N samples in a row.
    private int fgFlipCount = 0;
    private static final int FG_ENTER_SAMPLES = 1; // next check (~0.25 s)
    private static final int FG_LEAVE_SAMPLES = 3; // ~0.75 s

    private List<View> mappingButtons = new ArrayList<>();
    private Map<View, Integer> buttonKeyMap = new HashMap<>();
    private Map<View, TextView> buttonTextViewMap = new HashMap<>();
    private Map<View, Integer> buttonSizeDpMap = new HashMap<>();
    private Map<View, Float> buttonAlphaMap = new HashMap<>();
    private Map<View, Float> buttonSensXMap = new HashMap<>();
    private Map<View, Float> buttonSensYMap = new HashMap<>();
    private Map<View, Float> buttonSensYDownMap = new HashMap<>(); // [Y-DOWN] ไม่มีค่า = ใช้เท่ากับ Y ขึ้น
    private Map<View, Boolean> buttonSensYDownOnMap = new HashMap<>(); // [Y-DOWN] สวิตช์เปิด/ปิด (ไม่มีค่า = ปิด)
    private Map<View, Integer> buttonHzMap = new HashMap<>();
    private Map<View, Integer> buttonDelayMap = new HashMap<>(); // [BUTTON DELAY] ms per button
    private Map<View, Integer> buttonSteadyMap = new HashMap<>(); // ความนิ่ง 0-10
    private Map<View, float[]> buttonFlickMap = new HashMap<>();

    // [0]=flick mode (1=bit) [1]=lockMaxV [2..4]=bit params [5]=ty
    // X axis straight line: [6]=on/off [7]=max angle (deg) [8]=strength (0-1)
    // Y axis straight line: [9]=on/off [10]=max angle (deg) [11]=strength (0-1)
    // bit mode damping: [12]=X [13]=Y (0-20, shown to the user as bit 2-16500), bit mode sensitivity: [14]=X [15]=Y
    private static final float[] FLICK_DEFAULTS = {1f, 0.8f, 0.8f, 0f, 4f, 9f, 0f, 10f, 0.8f, 0f, 10f, 0.8f, 20f, 20f, 1f, 1f, 0f, 0f, 10.7f, 1.55f, 1f, 6f, 1f};
    // Free Fire: [20]=premium sensitivity [21]=counter acceleration (1-12, VIP) [22]=prevent view freezing

    private float[] flickCfg(View c) {
        float[] f = buttonFlickMap.get(c);
        if (f == null) {
            f = FLICK_DEFAULTS.clone();
            buttonFlickMap.put(c, f);
        } else if (f.length < FLICK_DEFAULTS.length) {
            int old = f.length;
            f = java.util.Arrays.copyOf(f, FLICK_DEFAULTS.length);
            for (int i = old; i < f.length; i++) f[i] = FLICK_DEFAULTS[i];
            buttonFlickMap.put(c, f);
        }
        return f;
    }

    private Map<View, Long> activeTouchPointers = new HashMap<>();
    private Map<View, Runnable> rapidFireRunnables = new HashMap<>();

    // ===== [DPAD KEYS] Walk keys are rebindable (default W A S D) =====
    // slot order: 0 = up, 1 = left, 2 = down, 3 = right. Each entry is a key id (see makeKeyId).
    // DPadController still receives the canonical W/A/S/D key codes, so it needs no changes.
    private static final int[] DPAD_CANON = {KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_A,
            KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_D};
    private static final int[] DPAD_DEFAULT_SC = {17, 30, 31, 32};
    private final int[] dpadKeyIds = new int[4];
    private int dpadWaitSlot = -1;
    private Runnable cancelDpadWaitRunnable = null;
    private final Button[] btnDpadKey = new Button[4];

    private final Map<View, RapidTap> rapidTapMap = new HashMap<>();
    // [changed] previously stored as "taps/sec", now stored as "interval (ms)"
    private final Map<View, Integer> buttonIntervalMap = new HashMap<>();
    // [added] rapid-tap mode per button: false/absent = hold to repeat, true = press to start, press again to stop
    private final Map<View, Boolean> buttonRapidToggleMap = new HashMap<>();
    private final Map<View, Integer> buttonPressMsMap = new HashMap<>();
    private final Map<View, Boolean> buttonFireRapidMap = new HashMap<>(); // แตะรัวของปุ่มยิง
    private int rapidPtrCounter = 0;
    private View rapidMouseHeld = null;

    private int tapPtrCounter = 0;
    private static final int TAP_PTR_BASE = 40;
    private static final int TAP_PTR_POOL = 20;

    // [added] tap (NORMAL) buttons currently held down -> pointer id in use
    private final Map<View, Integer> tapHeldPtr = new HashMap<>();

    private int allocTapPtr() {
        for (int i = 0; i < TAP_PTR_POOL; i++) {
            int p = TAP_PTR_BASE + i;
            if (!tapHeldPtr.containsValue(p) && !delayedPtrs.contains(p)) return p;
        }
        return TAP_PTR_BASE;
    }

    // [BUTTON DELAY] press and release are shifted by the same time, so the hold length stays the same
    private final Object delayToken = new Object();
    private final java.util.Set<Integer> delayedPtrs = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private void afterButtonDelay(View b, Runnable r) {
        int d = delayMsOf(b);
        if (d <= 1) r.run();
        else handler.postAtTime(r, delayToken, android.os.SystemClock.uptimeMillis() + d);
    }

    private void delayedPress(View b, int ptr, int x, int y) {
        delayedPtrs.add(ptr);
        afterButtonDelay(b, () -> TouchSimulator.simulatePress(ptr, x, y));
    }

    private void delayedRelease(View b, int ptr) {
        delayedPtrs.add(ptr);
        afterButtonDelay(b, () -> {
            TouchSimulator.simulateRelease(ptr);
            delayedPtrs.remove(ptr);
        });
    }

    private void delayedClick(View b, int ptr, int x, int y) {
        afterButtonDelay(b, () -> TouchSimulator.simulateClick(ptr, x, y));
    }

    private void releaseAllTapHolds() {
        handler.removeCallbacksAndMessages(delayToken); // drop presses that have not happened yet
        for (Integer p : new ArrayList<>(tapHeldPtr.values())) TouchSimulator.simulateRelease(p);
        for (Integer p : new ArrayList<>(delayedPtrs)) TouchSimulator.simulateRelease(p);
        tapHeldPtr.clear();
        delayedPtrs.clear();
    }

    private MouseController mouseController;
    private boolean isMouseMode = false;

    private float currentAlpha = 0.9f;
    private float mouseSensitivity = 4.0f;
    private float viewXBoost = 1.0f; // kept for old saved settings (no longer shown in the UI)
    private int cursorSize;
    private float maxScreenWidth = 0f;
    private float maxScreenHeight = 0f;

    private int dpadSizeDp = 160;
    private int globalBtnSizeDp = 32;

    // [fix faint buttons] Window alpha of every button window.
    // Android 12+ blocks touches that pass through overlays whose (combined) window alpha is above 0.8
    // ("untrusted touches"). Raising it to 1.0 made the buttons unclickable while playing, so we now stay at 0.79
    // (just under the limit) and also disable the check for this app through Shizuku (see unblockUntrustedTouches).
    // Below Android 12 there is no such blocking, so 1.0 is used right away.
    // NOTE: see unblockUntrustedTouches(): the system limit is also raised to 1.0 through Shizuku.
    private volatile float btnWindowAlpha = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? 0.79f : 1.0f;
    private static final float BTN_MIN_ALPHA = 0.35f;
    private float globalBtnAlpha = 0.5f;
    private int dpadSize;
    private DPadController dPadController;

    private View targetUiView = null;

    private boolean isWaitingForKey = false;
    private View pendingMappingButton = null;
    private View hiddenNewButton = null; // [1-TAP ADD] new button, kept invisible until its key is chosen
    private Runnable cancelWaitingRunnable = null;
    private long keyWaitStartTime = 0;

    private long lastViewToggleTime = 0;
    private final Map<Integer, Long> lastTapAt = new HashMap<>();
    private long lastClickTime = 0;
    private static final long DOUBLE_CLICK_TIME_DELTA = 300;

    private static final int MOUSE_LEFT_POINTER = 3;
    private long mouseLeftToken = 0;
    private int mouseLeftX = 0;
    private int mouseLeftY = 0;

    // Extra mouse key codes (match MouseController): 60001 = left, 60002 = right, 60003 = middle,
    // 60004 = side back, 60005 = side forward. Wheel is mapped here: 60006 = wheel up, 60007 = wheel down.
    private static final int KEY_MS_MID = 60003;
    private static final int KEY_MS_BACK = 60004;
    private static final int KEY_MS_FWD = 60005;
    private static final int KEY_WHEEL_UP = 60006;
    private static final int KEY_WHEEL_DOWN = 60007;

    private final HandlerThread monitorThread = new HandlerThread("AppMonitor");
    private Handler monitorHandler;

    private boolean buttonsHidden = false;

    private volatile String prevNavGesture = null;
    private volatile String prevNavDetail = null;
    private volatile boolean navSwitched = false;

    private static String cleanSetting(String s) {
        if (s == null) return null;
        s = s.trim();
        if (s.isEmpty() || s.equals("null") || s.contains("\n")) return null;
        return s;
    }

    private void enableGestureNavBlocking() {
        if (navSwitched) return;
        String cur = cleanSetting(runShizukuShell("settings get global navigation_bar_gesture_while_hidden"));
        String det = cleanSetting(runShizukuShell("settings get global navigation_bar_gesture_detail_type"));
        prevNavGesture = (cur != null) ? cur : "0";
        prevNavDetail = det;
        navSwitched = true;
        Log.i("NAV", "prev gesture=" + prevNavGesture + " detail=" + prevNavDetail);
        if (!"1".equals(cur)) {
            runShizukuShell("settings put global navigation_bar_gesture_while_hidden 1");
        }
        runShizukuShell("settings put global navigation_bar_gesture_detail_type 0");
    }

    private void enableGestureNav() {
        new Thread(this::enableGestureNavBlocking).start();
    }

    // ===== FPS selection (lock screen refresh rate) 60/90/120 =====
    private volatile int fpsTargetHz = 0; // 0 = not locked
    private boolean rateSwitched = false;
    private String prevPeakRate = null, prevMinRate = null;
    private final Button[] btnRateOpt = new Button[3];
    private static final int[] RATE_STEPS = {60, 90, 120};

    private void applyRefreshRate(final int hz) {
        new Thread(() -> {
            if (!rateSwitched) {
                prevPeakRate = cleanSetting(runShizukuShell("settings get system peak_refresh_rate"));
                prevMinRate = cleanSetting(runShizukuShell("settings get system min_refresh_rate"));
                rateSwitched = true;
            }
            runShizukuShell("settings put system peak_refresh_rate " + hz + ".0");
            runShizukuShell("settings put system min_refresh_rate " + hz + ".0");
        }).start();
    }

    private void restoreRefreshRate() {
        if (!rateSwitched) return;
        rateSwitched = false;
        if (prevPeakRate != null) runShizukuShell("settings put system peak_refresh_rate " + prevPeakRate);
        else runShizukuShell("settings delete system peak_refresh_rate");
        if (prevMinRate != null) runShizukuShell("settings put system min_refresh_rate " + prevMinRate);
        else runShizukuShell("settings delete system min_refresh_rate");
    }

    private void refreshRateButtons() {
        for (int i = 0; i < 3; i++) {
            if (btnRateOpt[i] != null) styleModeButton(btnRateOpt[i], fpsTargetHz == RATE_STEPS[i]);
        }
    }

    private void onRateButtonClick(int hz) {
        if (fpsTargetHz == hz) { // tap again = cancel the lock
            fpsTargetHz = 0;
            new Thread(this::restoreRefreshRate).start();
        } else {
            fpsTargetHz = hz;
            applyRefreshRate(hz);
        }
        try {
            getSharedPreferences("MynovoCore", MODE_PRIVATE).edit()
                    .putInt("fps_target_hz", fpsTargetHz).apply();
        } catch (Exception ignored) {}
        refreshRateButtons();
    }

    // ===== [16:9] เปลี่ยนสัดส่วนจอด้วย wm size ผ่าน Shizuku =====
    private Button ratioSettingsBtn; // ปุ่มในหน้าตั้งค่า
    private ImageView ratioBarBtn;   // ปุ่มบนแถบตั้งค่า 2

    // ให้สถานะของทั้งสองปุ่มตรงกัน
    private void refreshRatioButtons() {
        boolean on = ratio169On();
        if (ratioSettingsBtn != null) {
            ratioSettingsBtn.setText(on ? "16:9 เปิดอยู่" : "16:9 ปิดอยู่");
            styleModeButton(ratioSettingsBtn, on);
        }
        if (ratioBarBtn != null) ratioBarBtn.setAlpha(1f); // ทึบเท่าปุ่มอื่นบนแถบ
    }

    private boolean ratio169On() {
        return getSharedPreferences("MynovoSettings", MODE_PRIVATE).contains("ratio169_prev");
    }

    private synchronized boolean setRatio169(boolean on) {
        android.content.SharedPreferences sp = getSharedPreferences("MynovoSettings", MODE_PRIVATE);
        if (!on) {
            if (!sp.contains("ratio169_prev")) return true;
            String prev = sp.getString("ratio169_prev", "");
            if (runShizukuShell("wm size " + (prev.isEmpty() ? "reset" : prev)) == null) return false;
            sp.edit().remove("ratio169_prev").commit();
            if (sp.contains("ratio_dens_prev")) { // [MENU SIZE]
                String d = sp.getString("ratio_dens_prev", "");
                if (runShizukuShell("wm density " + (d.isEmpty() ? "reset" : d)) != null) {
                    sp.edit().remove("ratio_dens_prev").commit();
                }
            }
            return true;
        }
        if (sp.contains("ratio169_prev")) return true;
        String out = runShizukuShell("wm size");
        if (out == null) return false;
        java.util.regex.Matcher ph = java.util.regex.Pattern.compile("Physical size: (\\d+)x(\\d+)").matcher(out);
        if (!ph.find()) return false;
        java.util.regex.Matcher ov = java.util.regex.Pattern.compile("Override size: (\\d+x\\d+)").matcher(out);
        String prev = ov.find() ? ov.group(1) : "";
        int w = Integer.parseInt(ph.group(1));
        int h = Integer.parseInt(ph.group(2));
        if (w < h) h = w * 16 / 9; else w = h * 16 / 9;
        sp.edit().putString("ratio169_prev", prev).commit(); // จำค่าเดิมก่อนเปลี่ยน
        runShizukuShell("wm size " + w + "x" + h);
        return true;
    }

    // ===== [16:9 PAGE] เลือกสัดส่วน / ปรับกว้างสูงเอง (กว้าง = ด้านยาว, สูง = ด้านสั้น) =====
    private View ratioPageView = null;
    private volatile String wmSizeCache = null; // [FAST OPEN]

    private void openRatioPage() {
        if (destroyed || windowManager == null) return;
        final String cached = wmSizeCache;
        if (cached != null) { buildRatioPage(cached); return; }
        new Thread(() -> {
            final String out = runShizukuShell("wm size");
            if (out != null && out.contains("Physical size")) wmSizeCache = out;
            handler.post(() -> buildRatioPage(out));
        }).start();
    }

    private void buildRatioPage(String out) {
        // the menu may have been closed while the shell was running
        if (destroyed || ratioPageView != null || iconSettingsView == null
                || iconSettingsView.getVisibility() != View.VISIBLE) return;
        java.util.regex.Matcher ph = out == null ? null
                : java.util.regex.Pattern.compile("Physical size: (\\d+)x(\\d+)").matcher(out);
        if (ph == null || !ph.find()) {
            Toast.makeText(this, "อ่านขนาดจอไม่ได้ เช็ก Shizuku", Toast.LENGTH_SHORT).show();
            return;
        }
        final int pw = Integer.parseInt(ph.group(1)), ph2 = Integer.parseInt(ph.group(2));
        final boolean portrait = pw < ph2;
        final int maxLong = Math.max(pw, ph2), maxShort = Math.min(pw, ph2);
        java.util.regex.Matcher ov = java.util.regex.Pattern.compile("Override size: (\\d+)x(\\d+)").matcher(out);
        final int[] size = { maxLong, maxShort };
        if (ov.find()) {
            int a = Integer.parseInt(ov.group(1)), b = Integer.parseInt(ov.group(2));
            size[0] = Math.max(a, b);
            size[1] = Math.min(a, b);
        }

        try {
            LinearLayout panel = sidePanel("ตั้งค่าสัดส่วนจอ", v -> {
                closeRatioPage();
                if (iconSettingsView != null) iconSettingsView.setVisibility(View.VISIBLE);
                updateEditModeUI();
            });
            LinearLayout content = new LinearLayout(ui());
            content.setOrientation(LinearLayout.VERTICAL);
            addSideScroll(panel, content);

            final TextView tvW = createCompactLabel("");
            final TextView tvH = createCompactLabel("");
            final Runnable show = () -> {
                tvW.setText("กว้าง: " + size[0]);
                tvH.setText("สูง: " + size[1]);
            };

            content.addView(createCompactLabel("เลือกสัดส่วน"));
            final String[] names = { "16:9", "18:9", "4:3" };
            final float[] ratios = { 16f / 9f, 2f, 4f / 3f };
            LinearLayout row = new LinearLayout(ui());
            for (int i = 0; i < names.length; i++) {
                final float r = ratios[i];
                Button b = createSubMenuOption(names[i], "#2E3447", v -> {
                    int l = Math.round(maxShort * r), sh = maxShort;
                    if (l > maxLong) { l = maxLong; sh = Math.round(maxLong / r); }
                    size[0] = l;
                    size[1] = sh;
                    show.run();
                    applyScreenSize(size[0], size[1], portrait);
                });
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, dpToPx(40), 1f);
                bp.setMargins(dpToPx(3), 0, dpToPx(3), 0);
                b.setLayoutParams(bp);
                row.addView(b);
            }
            content.addView(row);

            content.addView(tvW);
            content.addView(createSizeRow(size, 0, maxLong / 2, maxLong, show, portrait));
            content.addView(tvH);
            content.addView(createSizeRow(size, 1, maxShort / 2, maxShort, show, portrait));
            show.run();

            Button apply = createSubMenuOption("ใช้ขนาดนี้", "#2E3447",
                    v -> applyScreenSize(size[0], size[1], portrait));
            Button full = createSubMenuOption("เต็มจอ (ค่าเดิม)", "#2E3447", v -> {
                size[0] = maxLong;
                size[1] = maxShort;
                show.run();
                new Thread(() -> {
                    final boolean ok = setRatio169(false);
                    handler.post(() -> {
                        refreshRatioButtons();
                        if (ok) rebuildMenusAfterResize();
                        if (!ok) Toast.makeText(this, "เปลี่ยนไม่ได้ เช็ก Shizuku", Toast.LENGTH_SHORT).show();
                    });
                }).start();
            });
            for (Button b : new Button[] { apply, full }) {
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(44));
                bp.topMargin = dpToPx(8);
                b.setLayoutParams(bp);
                content.addView(b);
            }

            iconSettingsView.setVisibility(View.GONE);
            ratioPageView = panel;
            windowManager.addView(panel, sidePanelParams());
            bringCursorToFront();
            updateEditModeUI();
        } catch (Exception e) {
            ratioPageView = null;
            if (iconSettingsView != null) iconSettingsView.setVisibility(View.VISIBLE);
            Log.e("OVERLAY", "buildRatioPage failed", e);
        }
    }

    private View createSizeRow(final int[] size, final int index, final int min, final int max,
                               final Runnable show, final boolean portrait) {
        final SeekBar bar = new SeekBar(ui());
        bar.setMax(max - min);
        bar.setProgress(Math.max(0, Math.min(max, size[index]) - min));
        bar.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                if (!fromUser) return;
                size[index] = min + progress;
                show.run();
                applyScreenSizeLive(size[0], size[1], portrait); // [LIVE] เลื่อนแล้วเปลี่ยนทันที
            }
            @Override public void onStartTrackingTouch(SeekBar s) {
                ratioDragging = true;
                handler.removeCallbacks(ratioRebuild);
            }
            @Override public void onStopTrackingTouch(SeekBar s) {
                ratioDragging = false;
                applyScreenSizeLive(size[0], size[1], portrait);
            }
        });
        final int[] step = { -10, 10 };
        TextView[] btn = { createStepButton("-"), createStepButton("+") };
        for (int i = 0; i < 2; i++) {
            final int d = step[i];
            btn[i].setOnClickListener(v -> {
                size[index] = Math.max(min, Math.min(max, size[index] + d));
                bar.setProgress(size[index] - min);
                show.run();
                applyScreenSizeLive(size[0], size[1], portrait); // [LIVE]
            });
        }
        LinearLayout row = new LinearLayout(ui());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(btn[0]);
        row.addView(bar);
        row.addView(btn[1]);
        return row;
    }

    // remembers the original size once, so the on/off button and service stop can restore it
    private synchronized boolean setScreenSize(int longSide, int shortSide, boolean portrait) {
        android.content.SharedPreferences sp = getSharedPreferences("MynovoSettings", MODE_PRIVATE);
        if (!sp.contains("ratio169_prev")) {
            String out = runShizukuShell("wm size");
            if (out == null) return false;
            java.util.regex.Matcher ov = java.util.regex.Pattern.compile("Override size: (\\d+x\\d+)").matcher(out);
            sp.edit().putString("ratio169_prev", ov.find() ? ov.group(1) : "").commit();
        }
        String size = portrait ? shortSide + "x" + longSide : longSide + "x" + shortSide;
        if (runShizukuShell("wm size " + size) == null) return false;
        compensateDensity(sp, longSide, shortSide);
        return true;
    }

    // [MENU SIZE] a smaller resolution is scaled up to fill the panel, which makes every menu look bigger.
    // Lower the density by the same factor so menus keep their real on-screen size.
    private void compensateDensity(android.content.SharedPreferences sp, int longSide, int shortSide) {
        String sizeOut = runShizukuShell("wm size");
        String densOut = runShizukuShell("wm density");
        if (sizeOut == null || densOut == null) return;
        java.util.regex.Matcher ph = java.util.regex.Pattern.compile("Physical size: (\\d+)x(\\d+)").matcher(sizeOut);
        java.util.regex.Matcher pd = java.util.regex.Pattern.compile("Physical density: (\\d+)").matcher(densOut);
        if (!ph.find() || !pd.find()) return;
        if (!sp.contains("ratio_dens_prev")) {
            java.util.regex.Matcher od = java.util.regex.Pattern.compile("Override density: (\\d+)").matcher(densOut);
            sp.edit().putString("ratio_dens_prev", od.find() ? od.group(1) : "").commit();
        }
        String prev = sp.getString("ratio_dens_prev", "");
        int base = Integer.parseInt(prev.isEmpty() ? pd.group(1) : prev);
        int a = Integer.parseInt(ph.group(1)), b = Integer.parseInt(ph.group(2));
        // how much the new resolution is scaled up on the panel (16:9 with black bars = 1.0)
        float k = Math.min(Math.max(a, b) / (float) longSide, Math.min(a, b) / (float) shortSide);
        runShizukuShell("wm density " + Math.max(72, Math.round(base / k)));
    }

    // [MENU SIZE] menus are built with fixed pixel sizes: build them again once the new density is active
    private boolean ratioDragging = false;
    private final Runnable ratioRebuild = () -> {
        if (destroyed || ratioDragging || ratioPageView == null) return;
        closeRatioPage();
        rebuildMenusForLanguage();
        openRatioPage();
    };

    private void rebuildMenusAfterResize() {
        handler.removeCallbacks(ratioRebuild); // สร้างเมนูใหม่หลังขนาดนิ่งแล้วเท่านั้น
        handler.postDelayed(ratioRebuild, 800);
    }

    // [LIVE] ปรับขนาดระหว่างเลื่อน: ใช้เธรดเดียว และส่งเฉพาะค่าล่าสุด (ข้ามค่าระหว่างทาง)
    private final Object liveSizeLock = new Object();
    private int[] liveSizePending;
    private boolean liveSizeBusy;

    private void applyScreenSizeLive(int longSide, int shortSide, boolean portrait) {
        synchronized (liveSizeLock) {
            liveSizePending = new int[] { longSide, shortSide, portrait ? 1 : 0 };
            if (liveSizeBusy) return;
            liveSizeBusy = true;
        }
        new Thread(() -> {
            boolean ok = true;
            while (true) {
                final int[] next;
                synchronized (liveSizeLock) {
                    next = liveSizePending;
                    liveSizePending = null;
                    if (next == null) {
                        liveSizeBusy = false;
                        break;
                    }
                }
                ok = setScreenSize(next[0], next[1], next[2] == 1);
                try { Thread.sleep(150); } catch (InterruptedException ignored) {}
            }
            final boolean result = ok;
            handler.post(() -> {
                refreshRatioButtons();
                if (result) rebuildMenusAfterResize();
                else Toast.makeText(this, "เปลี่ยนไม่ได้ เช็ก Shizuku", Toast.LENGTH_SHORT).show();
            });
        }).start();
    }

    private void applyScreenSize(final int longSide, final int shortSide, final boolean portrait) {
        new Thread(() -> {
            final boolean ok = setScreenSize(longSide, shortSide, portrait);
            handler.post(() -> {
                refreshRatioButtons();
                if (ok) rebuildMenusAfterResize();
                if (!ok) Toast.makeText(this, "เปลี่ยนไม่ได้ เช็ก Shizuku", Toast.LENGTH_SHORT).show();
            });
        }).start();
    }

    private void closeRatioPage() {
        if (ratioPageView != null) removeViewSafely(ratioPageView);
        ratioPageView = null;
        ratioDragging = false;
    }

    // ===== [COLOR] ปรับความสดสีจอทั้งเครื่อง ผ่าน SurfaceFlinger (Shizuku) : 100% = สีเดิม =====
    private volatile boolean satApplied = false;

    private int savedSaturation() {
        return getSharedPreferences("MynovoCore", MODE_PRIVATE).getInt("screen_sat", 100);
    }

    // เรียกจากเธรดพื้นหลังเท่านั้น
    private synchronized boolean setSaturationSync(int pct) {
        String out = runShizukuShell("service call SurfaceFlinger 1022 f "
                + String.format(java.util.Locale.US, "%.2f", pct / 100f));
        boolean ok = out != null && out.contains("Result")
                && !out.contains("Error") && !out.contains("Permission")
                && !out.contains("not permitted") && !out.contains("ffffffff ");
        if (ok) satApplied = pct != 100;
        return ok;
    }

    private void applySaturation(final int pct) {
        new Thread(() -> {
            if (!setSaturationSync(pct)) {
                handler.post(() -> Toast.makeText(this,
                        "ปรับสีไม่ได้ เช็ก Shizuku หรือเครื่องนี้ไม่รองรับ", Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    private void addColorSettings(LinearLayout layout) {
        final TextView tv = createCompactLabel("ความสดสีจอ: " + savedSaturation() + "%");
        layout.addView(tv);
        final SeekBar bar = new SeekBar(ui());
        bar.setMax(200);
        bar.setProgress(savedSaturation());
        final Runnable commit = () -> {
            getSharedPreferences("MynovoCore", MODE_PRIVATE).edit()
                    .putInt("screen_sat", bar.getProgress()).apply();
            applySaturation(bar.getProgress());
        };
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                tv.setText("ความสดสีจอ: " + p + "%");
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) { commit.run(); }
        });
        addTightSeekBar(layout, bar);
        Button reset = createSubMenuOption("สีเดิม (100%)", "#2E3447", v -> {
            bar.setProgress(100);
            commit.run();
        });
        reset.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(40)));
        layout.addView(reset);
    }

    private void restoreNavBlocking() {
        if (satApplied) setSaturationSync(100); // [COLOR] คืนสีเดิมตอนปิด
        setRatio169(false);
        restoreRefreshRate();
        runShizukuShell("appops set " + getPackageName() + " PROJECT_MEDIA default"); // [REC]
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runShizukuShell("settings delete global block_untrusted_touches");
            runShizukuShell("settings delete global maximum_obscuring_opacity_for_touch");
        }
        if (!navSwitched) return;
        navSwitched = false;
        String v = prevNavGesture;
        String d = prevNavDetail;
        prevNavGesture = null;
        prevNavDetail = null;
        runShizukuShell("settings put global navigation_bar_gesture_while_hidden " + (v != null ? v : "0"));
        if (d != null) {
            runShizukuShell("settings put global navigation_bar_gesture_detail_type " + d);
        }
        Log.i("NAV", "restored gesture=" + v + " detail=" + d);
    }

    // Enable KeyBlockService (Accessibility) automatically via Shizuku
    private void enableKeyBlockService() {
        try {
            String cn = getPackageName() + "/" + KeyBlockService.class.getName();
            String cur = cleanSetting(runShizukuShell("settings get secure enabled_accessibility_services"));
            if (cur == null || !cur.contains(cn)) {
                String nv = (cur == null) ? cn : cur + ":" + cn;
                runShizukuShell("settings put secure enabled_accessibility_services " + nv);
            }
            runShizukuShell("settings put secure accessibility_enabled 1");
        } catch (Throwable ignored) {}
    }

    // context for creating views: use the context of the display the overlay lives on (DeX/phone)
    // so that screen density (dp/sp) matches the window the view is added to
    private Context ui() {
        return displayContext != null ? displayContext : this;
    }

    private int dpToPx(int dp) {
        Context c = displayContext != null ? displayContext : this;
        float density = c.getResources().getDisplayMetrics().density;
        return Math.round((float) dp * density);
    }

    private android.view.Display findTargetDisplay() {
        android.hardware.display.DisplayManager dm =
                (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
        int want = gameDisplayId;
        if (want > 0) {
            android.view.Display d = dm.getDisplay(want);
            if (d != null) return d;
            return null;
        }
        return dm.getDisplay(android.view.Display.DEFAULT_DISPLAY);
    }

    // [FIX Android 11 / One UI 3.1] On the default (phone) display just use the Service context.
    // createWindowContext() is only used for external displays on Android 12+ (API 31), where it is stable.
    // On Android 11 (API 30) it could throw / return a context that cannot add TYPE_APPLICATION_OVERLAY windows,
    // which made the floating icon silently never appear.
    private Context buildDisplayContext(android.view.Display d) {
        if (d.getDisplayId() == android.view.Display.DEFAULT_DISPLAY) {
            return this;
        }
        Context c = createDisplayContext(d);
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                return c.createWindowContext(overlayType(), null);
            } catch (Throwable t) {
                Log.w("OVERLAY", "createWindowContext failed: " + t);
            }
        }
        return c;
    }

    private boolean onExternalDisplay() {
        return targetDisplay != null
                && targetDisplay.getDisplayId() != android.view.Display.DEFAULT_DISPLAY;
    }

    private String presetKey(boolean external) {
        return targetPackage + (external ? "_preset_dex" : "_preset") + (presetSlot > 0 ? "_s" + presetSlot : "");
    }

    private String settingsPrefsName() {
        return onExternalDisplay() ? "MynovoSettingsDex" : "MynovoSettings";
    }

    private String mappingPrefsName() {
        return onExternalDisplay() ? "MynovoMappingPrefsDex" : "MynovoMappingPrefs";
    }

    private boolean displayIdWarned = false;

    private void pushDisplayIdToSimulator(int id) {
        try {
            TouchSimulator.class.getMethod("setDisplayId", int.class).invoke(null, id);
        } catch (Throwable t) {
            Log.w("DEX", "TouchSimulator.setDisplayId not available: " + t);
            if (id != android.view.Display.DEFAULT_DISPLAY && !displayIdWarned) {
                displayIdWarned = true;
                try {
                    Toast.makeText(this,
                            "Warning: TouchSimulator has no setDisplayId: touches will not go to the DeX display",
                            Toast.LENGTH_LONG).show();
                } catch (Exception ignored) {}
            }
        }
    }

    // [fix build error] MouseController may not have setVsyncInject(boolean) yet.
    // Call it through reflection so this file compiles either way; if the method is missing it is simply skipped.
    private void applyVsyncInject() {
        if (mouseController == null) return;
        try {
            mouseController.getClass().getMethod("setVsyncInject", boolean.class)
                    .invoke(mouseController, !onExternalDisplay()); // DeX: do not use the phone screen vsync
        } catch (Throwable ignored) {}
    }

    private int getDrawableId(String resName, int fallbackResId) {
        try {
            int id = getResources().getIdentifier(resName, "drawable", getPackageName());
            return (id != 0) ? id : fallbackResId;
        } catch (Exception e) {
            return fallbackResId;
        }
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ?
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private GradientDrawable makeButtonBg() {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(Color.parseColor("#FF00BCD4"));
        g.setStroke(dpToPx(3), Color.WHITE);
        return g;
    }

    // [RAPID LOOK] same face as a normal tap button, plus a white ring so it can be told apart
    private android.graphics.drawable.Drawable makeRapidBg() {
        int res = getDrawableId("btn_circle_outline", 0);
        if (res == 0) return makeButtonBg();
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(Color.TRANSPARENT);
        ring.setStroke(dpToPx(2), Color.WHITE);
        return new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[] {
                getResources().getDrawable(res, getTheme()).mutate(), ring });
    }

    private void rapidStart(View b) {
        if (b == null) return;
        RapidTap rt = rapidTapMap.get(b);
        if (rt == null) {
            rt = new RapidTap(10 + (rapidPtrCounter++ % 15));
            rapidTapMap.put(b, rt);
        }
        int[] loc = new int[2];
        b.getLocationOnScreen(loc);
        rt.setPosition(loc[0] + b.getWidth() / 2f, loc[1] + b.getHeight() / 2f);
        Integer iv = buttonIntervalMap.get(b);
        rt.setIntervalMs(iv != null ? iv : 100);
        Integer pms = buttonPressMsMap.get(b);
        rt.setPressMs(pms != null ? pms : 25);
        rt.start();
    }

    private void rapidStop(View b) {
        if (b == null) return;
        RapidTap rt = rapidTapMap.get(b);
        if (rt != null) rt.stop();
    }

    private boolean isRapidToggle(View b) {
        Boolean t = buttonRapidToggleMap.get(b);
        return t != null && t;
    }

    // Button press: hold mode = start rapid tap / press-to-start-stop mode = toggle on/off
    private void rapidPress(View b) {
        if (b == null) return;
        if (isRapidToggle(b)) {
            RapidTap rt = rapidTapMap.get(b);
            if (rt != null && rt.isRunning()) rapidStop(b);
            else rapidStart(b);
        } else {
            rapidStart(b);
        }
    }

    // Button release: hold mode = stop / press-to-start-stop mode = do nothing (keep tapping)
    private void rapidRelease(View b) {
        if (b == null) return;
        if (!isRapidToggle(b)) rapidStop(b);
    }

    private void stopAllRapidTaps() {
        for (RapidTap rt : rapidTapMap.values()) rt.stop();
        rapidMouseHeld = null;
    }

    private void removeRapidData(View b) {
        RapidTap rt = rapidTapMap.remove(b);
        if (rt != null) rt.release();
        buttonIntervalMap.remove(b);
        buttonRapidToggleMap.remove(b);
        buttonPressMsMap.remove(b);
        buttonFireRapidMap.remove(b);
    }

    private void clearAllRapidData() {
        for (RapidTap rt : rapidTapMap.values()) rt.release();
        rapidTapMap.clear();
        buttonIntervalMap.clear();
        buttonRapidToggleMap.clear();
        buttonPressMsMap.clear();
        buttonFireRapidMap.clear();
        rapidMouseHeld = null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (!SignatureVerifier.isAppIntact(getApplicationContext())) {
            stopSelf();
            return;
        }
        instance = this;
        Lang.init(this);
        for (int i = 0; i < 4; i++) dpadKeyIds[i] = makeKeyId(DPAD_CANON[i], DPAD_DEFAULT_SC[i]);
        try {
            SharedPreferences cp = getSharedPreferences("MynovoCore", MODE_PRIVATE);
            for (int i = 0; i < 4; i++) {
                dpadKeyIds[i] = cp.getInt("dpad_key_" + i, dpadKeyIds[i]);
            }
            toggleBtnsKeyId = cp.getInt("toggle_btns_key", -1);
            buttonsHidden = getSharedPreferences("MynovoCore", MODE_PRIVATE).getBoolean("buttons_hidden", false); // [HIDE REMEMBER]
            lastExtDisplayId = cp.getInt("last_ext_display", -1);
            kbGrabEnabled = cp.getBoolean("kb_grab_enabled", true); // [KB]
            fpsTargetHz = cp.getInt("fps_target_hz", 0);
            presetSlot = Math.max(0, Math.min(2, cp.getInt("preset_slot", 0)));
            flashTapOn = cp.getBoolean("flash_tap", true); // [FLASH TAP]
            dpadSpeedLevel = Math.max(DPadController.MIN_SPEED_LEVEL, Math.min(DPadController.MAX_SPEED_LEVEL,
                    cp.getInt("dpad_speed", DPadController.DEFAULT_SPEED_LEVEL))); // [DPAD SPEED]
            dpadRadiusPct = Math.max(10, Math.min(150, cp.getInt("dpad_radius", dpadRadiusPct))); // [DPAD RADIUS]
            loadRestPreset(cp.getInt("rest_preset", 0)); // [REST]
            // [RECOIL]
            recoilOn = cp.getBoolean("recoil_on", false);
            recoilDir = cp.getInt("recoil_dir", 1) >= 0 ? 1 : -1;
            recoilStrength = Math.max(0, Math.min(100, cp.getInt("recoil_strength", 20)));
            recoilPatternText = cp.getString("recoil_pattern", "");
            recoilPattern = parseRecoilPattern(recoilPatternText);
            // [REC] screen recording / instant replay
            recKeyId = cp.getInt("rec_key", -1);
            holdCursorKeyId = cp.getInt("hold_cursor_key", -1); // [HOLD CURSOR]
            fireRapidKeyId = cp.getInt("fire_rapid_key", -1);
            replayKeyId = cp.getInt("replay_key", -1);
            replaySecsPref = Math.max(5, Math.min(120, cp.getInt("replay_seconds", 30)));
        } catch (Exception ignored) {}
    }

    // [FIX] Remove whatever was added to the WindowManager if buildOverlay() failed halfway,
    // so a retry from tryBuild() starts clean instead of stacking duplicate windows.
    private void teardownPartialOverlay() {
        dbg("TEARDOWN (buildOverlay failed, will retry)");
        try { removeViewSafely(editModeBackgroundView); } catch (Throwable ignored) {}
        try { removeEditXyPad(); } catch (Throwable ignored) {}
        try { removeViewSafely(floatingView); } catch (Throwable ignored) {}
        try { removeViewSafely(menuView); } catch (Throwable ignored) {}
        try { removeViewSafely(addMenuView); } catch (Throwable ignored) {}
        try { removeViewSafely(iconSettingsView); } catch (Throwable ignored) {}
        try { removeViewSafely(cloudView); } catch (Throwable ignored) {}
        removeCrosshair(); // [AIM]
            endScreenDrag(false); removeScreenText(); // [TEXT]
            removeUrume(); // [URUME]
        closeCrosshairSettings();
        closeCursorSettings();
        closeRatioPage();
        editModeBackgroundView = null;
        floatingView = null;
        menuView = null;
        addMenuView = null;
        iconSettingsView = null;
        cloudView = null;
        try {
            if (mouseController != null) { mouseController.destroy(); mouseController = null; }
        } catch (Throwable ignored) { mouseController = null; }
        try {
            if (fpsOverlay != null) { fpsOverlay.hide(); fpsOverlay = null; }
        } catch (Throwable ignored) { fpsOverlay = null; }
    }

    // [LOGO FIX] run a step that is NOT needed to show the logo; if it throws, only log it
    // (before, any exception here tore the whole overlay down, so the logo never appeared)
    private void safely(String what, Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            Log.e("OVERLAY", what + " failed", t);
        }
    }

    private boolean buildOverlay() {
        if (overlayBuilt) return true;
        android.view.Display d = findTargetDisplay();
        if (d == null) return false;
        try {
            targetDisplay = d;
            displayContext = buildDisplayContext(targetDisplay);
            windowManager = (WindowManager) displayContext.getSystemService(WINDOW_SERVICE);
            int[] initSize = realScreenSize();
            maxScreenWidth = initSize[0];
            maxScreenHeight = initSize[1];

            // [LOGO FIX] none of these can be allowed to stop the logo from appearing
            safely("TouchSimulator.setContext", () -> TouchSimulator.setContext(this));
            safely("setKeyListener", () -> ShellServerClient.setKeyListener(kbListener)); // [KB]
            safely("ensureInputServerViaShizuku", this::ensureInputServerViaShizuku); // start InputServer through Shizuku (faster injection path)
            pushDisplayIdToSimulator(targetDisplay.getDisplayId());
            loadSettings();

            safely("enableGestureNav", this::enableGestureNav);
            safely("applySaturation", () -> { if (savedSaturation() != 100) applySaturation(savedSaturation()); });
            safely("applyRefreshRate", () -> { if (fpsTargetHz > 0) applyRefreshRate(fpsTargetHz); });
            safely("enableKeyBlockService", () -> new Thread(this::enableKeyBlockService).start());
            blockMetaKey = true;
            // [LOGO FIX] on Android 14+ startForeground() can throw (foreground service type / permission missing),
            // which used to kill the whole overlay build
            safely("startForeground", this::startForegroundServiceForAndroid16);

            createEditModeBackground();
            createFloatingIcon();
            createMenuWindow();
            createAddMenuWindow();
            createIconSettingsWindow();
            createCloudWindow();
            refreshCrosshair(); // [AIM]
            refreshScreenText(); // [TEXT]
            refreshUrume(); // [URUME]

            // [FIX] the create*() helpers swallow their own exceptions, so verify that the floating icon
            // really got attached. If not, fail loudly (logged) and let tryBuild() retry.
            if (floatingView == null || floatingView.getParent() == null) {
                throw new IllegalStateException("floating icon was not attached to the window manager");
            }
            // [FIX] only mark the overlay as built once everything above succeeded
            overlayBuilt = true;
        } catch (Throwable e) {
            Log.e("OVERLAY", "buildOverlay failed", e);
            Toast.makeText(this, "Overlay error: " + e, Toast.LENGTH_LONG).show();
            overlayBuilt = false; // let tryBuild() retry
            teardownPartialOverlay();
            return false;
        }

        // ===== [LOGO FIX] From here the logo is already on screen. Every step below is guarded on its own,
        // so a failure in one of them can no longer remove the logo (before: one exception = overlay torn down + endless retry).
        try {
            mouseController = new MouseController(ui(), windowManager, maxScreenWidth, maxScreenHeight, cursorSize, mouseSensitivity, this);
            applyVsyncInject();
            scheduleCursorModeOnEntry(); // [CURSOR ON ENTRY]
        } catch (Throwable t) {
            Log.e("OVERLAY", "MouseController init failed", t);
            mouseController = null;
            try {
                Toast.makeText(this, "MouseController error: " + t, Toast.LENGTH_LONG).show();
            } catch (Throwable ignored) {}
        }
        safely("startVipCheck", this::startVipCheck); // [VIP] check VIP status and unlock/lock the MouseController features
        try {
            if (onExternalDisplay()) Log.i("MC_DEX", "display=" + targetDisplay.getDisplayId() + " refresh=" + targetDisplay.getRefreshRate() + "Hz");
        } catch (Throwable ignored) {}

        // [FPS] create the FPS overlay and restore the previously saved on/off state
        try {
            if (fpsOverlay != null) fpsOverlay.hide(); // [FPS SYNC]
            fpsOverlay = new FpsOverlay(displayContext, windowManager);
            boolean wantFps = getSharedPreferences("MynovoCore", MODE_PRIVATE)
                    .getBoolean("fps_overlay_enabled", false);
            if (wantFps) startFpsFeature();
            refreshFpsToggleButton(); // [FPS SYNC]
        } catch (Throwable t) {
            Log.e("OVERLAY", "FPS overlay init failed", t);
        }

        safely("monitorThread", () -> {
            if (!monitorThread.isAlive()) monitorThread.start();
            monitorHandler = new Handler(monitorThread.getLooper());
        });

        safely("checkFirstTimeLaunch", this::checkFirstTimeLaunch);
        safely("registerDisplayListener", this::registerDisplayListener);
        safely("updateKbGrab", this::updateKbGrab); // [KB]
        try {
            Log.i("OVERLAY", "overlay built on display=" + targetDisplay.getDisplayId()
                    + " sdk=" + Build.VERSION.SDK_INT);
        } catch (Throwable ignored) {}
        return true;
    }

    // [changed] if the DeX display is not reachable yet, retry opening it several times; on timeout build on the phone screen temporarily
    // then the monitor moves the overlay back to DeX once it sees the game is really running there
    private void tryBuild(final int attempt) {
        if (destroyed) return;
        if (buildOverlay()) {
            startAppMonitor();
            loadPresetFromCloud();
            // [logo fix] re-attach the logo on top after the game has had time to load
            handler.postDelayed(this::bringLogoToFront, 2000);
        } else if (attempt < 40) {
            if (attempt == 6 || attempt == 16 || attempt == 28) {
                final int want = gameDisplayId;
                if (want > 0) new Thread(() -> ensureDisplayAccessible(want)).start();
            }
            handler.postDelayed(() -> tryBuild(attempt + 1), 300);
        } else {
            Log.w("OVERLAY", "tryBuild gave up on external display, falling back to phone screen");
            gameDisplayId = -1;
            probeActive = false;
            if (buildOverlay()) {
                startAppMonitor();
                loadPresetFromCloud();
                // [logo fix]
                handler.postDelayed(this::bringLogoToFront, 2000);
            } else {
                Log.e("OVERLAY", "overlay could not be built at all");
            }
        }
    }

    // [changed] do not change gameDisplayId when a new display is added (previously the overlay jumped to DeX even though the game was on the phone)
    private void registerDisplayListener() {
        try {
            android.hardware.display.DisplayManager dm =
                    (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
            if (dm == null) return;
            displayListener = new android.hardware.display.DisplayManager.DisplayListener() {
                @Override public void onDisplayAdded(int displayId) {
                    scheduleDisplayReevaluation();
                }
                @Override public void onDisplayRemoved(int displayId) {
                    if (displayId == gameDisplayId) {
                        gameDisplayId = -1;
                        probeActive = false;
                        pendingExtId = -1;
                        pendingExtCount = 0;
                        pendingDefaultCount = 0;
                    }
                    scheduleDisplayReevaluation();
                }
                @Override public void onDisplayChanged(int displayId) {
                    scheduleDisplayReevaluation();
                }
            };
            dm.registerDisplayListener(displayListener, handler);
        } catch (Exception e) {}
    }

    private void scheduleDisplayReevaluation() {
        if (destroyed) return;
        if (pendingDisplaySwitch != null) handler.removeCallbacks(pendingDisplaySwitch);
        pendingDisplaySwitch = () -> {
            pendingDisplaySwitch = null;
            if (destroyed) return;
            try {
                android.view.Display best = findTargetDisplay();
                if (best != null && targetDisplay != null && best.getDisplayId() == targetDisplay.getDisplayId()) {
                    return;
                }
                if (best != null && (targetDisplay == null || best.getDisplayId() != targetDisplay.getDisplayId())) {
                    rebuildOverlayForDisplay(best);
                }
            } catch (Exception e) {}
        };
        handler.postDelayed(pendingDisplaySwitch, DISPLAY_SWITCH_DEBOUNCE_MS);
    }

    // [NO-BLINK] never rebuild the whole overlay (logo included) more than once every REBUILD_COOLDOWN_MS.
    // A skipped call is not lost: checkAppRunnable calls scheduleDisplayReevaluation() again while the display still differs.
    private long lastRebuildAt = 0;
    private static final long REBUILD_COOLDOWN_MS = 5000;

    private void rebuildOverlayForDisplay(android.view.Display newDisplay) {
        if (destroyed || newDisplay == null) return;
        if (targetDisplay != null && targetDisplay.getDisplayId() == newDisplay.getDisplayId()) return;
        long nowRb = android.os.SystemClock.uptimeMillis();
        if (lastRebuildAt != 0 && nowRb - lastRebuildAt < REBUILD_COOLDOWN_MS) return;
        lastRebuildAt = nowRb;
        dbg("REBUILD overlay -> display " + newDisplay.getDisplayId());

        hideRestScreen(); // [REST]
        removeTouchWatcher();

        try {
            if (!targetPackage.isEmpty() && !batchLoading) savePresetToCloud();
            saveSettings();

            stopRecoil();
            if (dPadController != null) { dPadController.release(); dPadController = null; }
            stopAllRapidTaps();
            TouchSimulator.releaseTouch();
            mouseLeftToken = 0;
            if (isWaitingForKey) cancelKeyWait();
            if (isWaitingToggleKey) cancelToggleKeyWait();
            closeSubWindows();
            closeButtonSettings();
            closeWarningDialog();

            isMenuShown = false;
            isTypingMode = false;
            isMouseMode = false;
            targetUiView = null;
            swallowMouseUp = false;

            removeViewSafely(editModeBackgroundView);
            removeEditXyPad();
            removeViewSafely(floatingView);
            removeViewSafely(menuView);
            removeViewSafely(addMenuView);
            removeViewSafely(iconSettingsView);
            removeViewSafely(cloudView);
            removeCrosshair(); // [AIM]
            endScreenDrag(false); removeScreenText(); // [TEXT]
            removeUrume(); // [URUME]
            closeCrosshairSettings();
            closeCursorSettings();
            closeRatioPage();
            for (View btn : new ArrayList<>(mappingButtons)) removeViewSafely(btn);

            mappingButtons.clear();
            buttonKeyMap.clear();
            buttonTextViewMap.clear();
            buttonSizeDpMap.clear();
            buttonAlphaMap.clear();
            buttonSensXMap.clear();
            buttonSensYMap.clear(); buttonSensYDownMap.clear(); buttonSensYDownOnMap.clear();
            buttonDelayMap.clear(); buttonHzMap.clear(); buttonSteadyMap.clear();
            buttonFlickMap.clear();
            clearAllRapidData();

            if (mouseController != null) {
                mouseController.destroy();
                mouseController = null;
            }

            targetDisplay = newDisplay;
            displayContext = buildDisplayContext(targetDisplay);
            windowManager = (WindowManager) displayContext.getSystemService(WINDOW_SERVICE);
            int[] sz = realScreenSize();
            maxScreenWidth = sz[0];
            maxScreenHeight = sz[1];
            pushDisplayIdToSimulator(targetDisplay.getDisplayId());
            loadSettings();

            createEditModeBackground();
            createFloatingIcon();
            createMenuWindow();
            createAddMenuWindow();
            createIconSettingsWindow();
            createCloudWindow();
            refreshCrosshair(); // [AIM]
            refreshScreenText(); // [TEXT]
            refreshUrume(); // [URUME]

            mouseController = new MouseController(ui(), windowManager, maxScreenWidth, maxScreenHeight,
                    cursorSize, mouseSensitivity, this);
            applyVsyncInject();
            scheduleCursorModeOnEntry(); // [CURSOR ON ENTRY]
            startVipCheck(); // [VIP] the new MouseController starts locked, so check VIP status again

            if (!targetPackage.isEmpty()) {
                handler.post(this::loadPresetFromCloud);
            }

            if (!isTargetInForeground) {
                handler.post(() -> applyForegroundChange(false));
            }
            updateKbGrab(); // [KB]
        } catch (Exception e) {
            Log.e("OVERLAY", "rebuildOverlayForDisplay failed", e);
        }
        // [LOGO FIX] whatever happened above, make sure the logo is attached and on top of the new buttons
        handler.postDelayed(this::bringLogoToFront, 600);
    }

    private void removeViewSafely(View v) {
        try {
            if (v != null && v.getParent() != null && windowManager != null) {
                windowManager.removeView(v);
            }
        } catch (Exception ignored) {}
    }

    // ===== [CURSOR ON ENTRY] =====
    // When the game is entered the mouse must be the normal cursor (NOT view/lock mode), without needing a right click.
    // The MouseController can switch itself into lock mode a moment after it is created / resumed, so this is checked
    // right after entry (scheduleCursorModeOnEntry) and then again by the focus guard (enforceCursorModeGuard).
    // It never overrides a mode the user chose by hand (userChangedMouseMode is set in toggleMouseLock()).
    private void ensureCursorModeOnEntry() {
        if (destroyed || mouseController == null || userChangedMouseMode || isTypingMode) return;
        try {
            if (mouseController.isMouseActive()) {
                releaseAllTapHolds();
                TouchSimulator.releaseTouch();
                mouseLeftToken = 0;
                mouseController.toggleMouseMode(); // leave view mode -> normal cursor
                bringCursorToFront();
            }
            isMouseMode = mouseController.isMouseActive();
        } catch (Throwable t) {
            Log.w("OVERLAY", "ensureCursorModeOnEntry failed: " + t);
        }
    }

    private void scheduleCursorModeOnEntry() {
        userChangedMouseMode = false;
        holdCursorActive = false; // [HOLD CURSOR]
        cursorEnforceCount = 0;
        lastCursorEnforceAt = 0;
        final long[] delays = {100, 400, 900, 1600, 2600, 4000};
        for (long d : delays) {
            handler.postDelayed(this::ensureCursorModeOnEntry, d);
        }
    }

    // Called from the focus guard (every 400 ms). While the user has not changed the mode by hand,
    // a controller that slipped into lock mode is put back to the normal cursor (throttled, so it never flip-flops).
    // With no view button on screen this has no limit (nothing can legitimately lock the mouse);
    // with a view button it gives up after a few tries so it can never fight the user.
    private void enforceCursorModeGuard() {
        if (destroyed || mouseController == null || userChangedMouseMode || isTypingMode) return;
        if (!isTargetInForeground) return;
        if (hasViewButtonOnScreen() && cursorEnforceCount >= 12) return;
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastCursorEnforceAt < 700) return;
        try {
            if (mouseController.isMouseActive()) {
                lastCursorEnforceAt = now;
                cursorEnforceCount++;
                ensureCursorModeOnEntry();
            }
        } catch (Throwable ignored) {}
    }

    private boolean hasViewButtonOnScreen() {
        for (View b : mappingButtons) {
            if (b == null) continue;
            String tag = String.valueOf(b.getTag());
            if ("HIDE_MOUSE".equals(tag) || "MOUSE_LOCK".equals(tag)) return true;
        }
        return false;
    }

    @Override
    public void onMouseMoved(float dx, float dy) {
        if (urume != null) urume.onMouseMove(dx, dy); // [URUME]
    }

    @Override
    public boolean onMouseClickUI(float x, float y, int action) {
        // [URUME] คลิกตอนเป็นเคอร์เซอร์ปกติ
        if (urume != null && action == MotionEvent.ACTION_DOWN) urume.onMouse(true);
        if (urume != null && action == MotionEvent.ACTION_UP) urume.onMouse(false);
        return dispatchTouchToUi(x, y, action);
    }

    @Override
    public void onMouseLockedLeftDown() {
        if (urume != null) urume.onMouse(true); // [URUME]
        markActivity(); // [REST]
        if (restView != null) { hideRestScreen(); return; }
        if (destroyed || isEditModeActive() || !isTargetInForeground || !isMouseMode) return;

        // [SCOPE->FIRE FIX] right click (scope) and fire used to overlap within a few ms: the game lost the look finger.
        // If the scope tap was just sent, wait until SCOPE_FIRE_GAP_MS has passed before pressing fire.
        // [FIRE DELAY] user setting 1-150 ms (1 = no added delay)
        final View fb = findFireButton();
        final int fireDelay = delayMsOf(fb != null ? fb : findMouseLeftButton());
        final long waitMs = Math.max(fireDelay > 1 ? fireDelay : 0,
                lastScopeClickAt + SCOPE_FIRE_GAP_MS - android.os.SystemClock.uptimeMillis());
        if (waitMs > 0) {
            cancelPendingFire();
            pendingFireReleased = false;
            pendingFireDown = () -> {
                pendingFireDown = null;
                if (destroyed || isEditModeActive() || !isTargetInForeground || !isMouseMode) {
                    pendingFireReleased = false;
                    return;
                }
                performFireDown();
                if (pendingFireReleased) { // the button was already let go: send a short tap
                    pendingFireReleased = false;
                    handler.postDelayed(this::onMouseLockedLeftUp, 30);
                }
            };
            handler.postDelayed(pendingFireDown, waitMs);
            return;
        }
        performFireDown();
    }

    // [SCOPE->FIRE FIX] a fire press that is waiting for the scope tap to finish
    private static final long SCOPE_FIRE_GAP_MS = 80L; // [FASTER FIRE] เดิม 150 (แตะสโคปใช้จริง 20ms) ถ้านิ้วกล้องหลุดตอนสโคปแล้วยิงทันทีให้เพิ่มกลับ 100-150
    private volatile long lastScopeClickAt = 0;
    private Runnable pendingFireDown = null;
    private boolean pendingFireReleased = false;

    private void cancelPendingFire() {
        if (pendingFireDown != null) handler.removeCallbacks(pendingFireDown);
        pendingFireDown = null;
        pendingFireReleased = false;
    }

    private int delayMsOf(View b) {
        Integer d = b != null ? buttonDelayMap.get(b) : null;
        return d != null ? d : 8; // ค่าเริ่มต้นดีเลย์ปุ่ม (ms)
    }

    private void addDelayRow(LinearLayout layout, final View container) {
        final TextView tv = createSettingsLabel("Button delay: " + delayMsOf(container) + " ms");
        layout.addView(tv);
        LinearLayout row = new LinearLayout(ui());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final SeekBar bar = new SeekBar(ui());
        bar.setMax(149); // 1..150 ms
        bar.setProgress(delayMsOf(container) - 1);
        bar.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                tv.setText("Button delay: " + (progress + 1) + " ms");
                buttonDelayMap.put(container, progress + 1);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) { savePresetToCloud(); }
        });
        TextView minus = createStepButton("-");
        minus.setOnClickListener(v -> { bar.setProgress(Math.max(0, bar.getProgress() - 1)); savePresetToCloud(); });
        TextView plus = createStepButton("+");
        plus.setOnClickListener(v -> { bar.setProgress(Math.min(bar.getMax(), bar.getProgress() + 1)); savePresetToCloud(); });
        row.addView(minus);
        row.addView(bar);
        row.addView(plus);
        layout.addView(row);
    }

    private void performFireDown() {
        startRecoil(); // [RECOIL] fire held -> start pulling the view

        View fireBtn = findFireButton();
        if (fireBtn != null) {
            if (fireRapidKeyId == -1 && Boolean.TRUE.equals(buttonFireRapidMap.get(fireBtn))) { // กดค้าง = แตะรัว
                rapidMouseHeld = fireBtn;
                rapidStart(fireBtn);
                return;
            }
            if (mouseLeftToken != 0) return; // [FIRE GUARD] กัน down ซ้อน (เหมือนทางปุ่มอื่น) ไม่ให้นิ้วยิงค้าง
            int[] ml = new int[2];
            fireBtn.getLocationOnScreen(ml);
            mouseLeftX = ml[0] + fireBtn.getWidth() / 2;
            mouseLeftY = ml[1] + fireBtn.getHeight() / 2;
            mouseLeftToken = TouchSimulator.simulateDown(MOUSE_LEFT_POINTER, mouseLeftX, mouseLeftY);
            return;
        }

        if (mouseLeftToken != 0) return;
        View mapped = findMouseLeftButton();
        if (mapped == null) return;
        if ("RAPID_FIRE".equals(String.valueOf(mapped.getTag()))) {
            rapidMouseHeld = mapped;
            rapidPress(mapped);
            return;
        }
        int[] ml = new int[2];
        mapped.getLocationOnScreen(ml);
        mouseLeftX = ml[0] + mapped.getWidth() / 2;
        mouseLeftY = ml[1] + mapped.getHeight() / 2;
        mouseLeftToken = TouchSimulator.simulateDown(MOUSE_LEFT_POINTER, mouseLeftX, mouseLeftY);
    }

    @Override
    public void onMouseLockedLeftUp() {
        if (urume != null) urume.onMouse(false); // [URUME]
        // [SCOPE->FIRE FIX] released while fire was still waiting: remember it, the waiting press sends a short tap
        if (pendingFireDown != null) { pendingFireReleased = true; return; }
        // [RECOIL] stop pulling, then put the virtual finger back where it was before the recoil
        boolean wasRecoil = recoilRunning;
        stopRecoil();
        if (wasRecoil && mouseController != null) {
            try { mouseController.endRecoil(); } catch (Throwable ignored) {}
        }

        if (rapidMouseHeld != null) {
            rapidRelease(rapidMouseHeld);
            rapidMouseHeld = null;
            return;
        }
        if (!isMouseMode || mouseLeftToken == 0) return;
        long token = mouseLeftToken;
        mouseLeftToken = 0;
        TouchSimulator.simulateUp(token, MOUSE_LEFT_POINTER, mouseLeftX, mouseLeftY);
    }

    // Extra mouse buttons: 60003 = middle, 60004 = side back, 60005 = side forward
    @Override
    public void onMouseExtraButton(int code, boolean down) {
        if (urume != null) urume.onButton(code, down); // [URUME]
        markActivity(); // [REST]
        if (restView != null) { hideRestScreen(); return; }
        dispatchMouseKey(code, down);
    }

    // Mouse wheel: amount > 0 = wheel forward (up), < 0 = wheel backward (down).
    // The wheel has no "release" event, so it is handled as a quick press + release.
    @Override
    public void onMouseScroll(float amount) {
        if (urume != null) urume.flash(60006); // [URUME]
        markActivity(); // [REST]
        if (restView != null) { hideRestScreen(); return; }
        if (destroyed || amount == 0f) return;
        final int code = amount > 0f ? KEY_WHEEL_UP : KEY_WHEEL_DOWN;
        if (isWaitingForKey && pendingMappingButton != null) {
            assignMouseCodeToPending(code);
            return;
        }
        if (scrollOpenWindow(amount)) return;
        // โหมดเคอร์เซอร์: ลูกกลิ้ง = ปัดจอขึ้นลงตรงตำแหน่งเคอร์เซอร์
        if (!isMouseMode && mouseController != null) {
            wheelSwipe(amount);
            return;
        }
        if (tapDebounced(0x8000 + code)) return;
        dispatchMouseKey(code, true);
        dispatchMouseKey(code, false);
    }

    // ===== ลูกกลิ้งเลื่อนจอ: วางนิ้วเสมือนที่เคอร์เซอร์ ลากตามจังหวะลูกกลิ้ง แล้วยกเมื่อหยุดหมุน =====
    private int wheelPtr = -1;
    private long wheelToken;
    private float wheelX, wheelY, wheelTargetY;
    private long wheelLastMs;

    private void wheelSwipe(float amount) {
        final float top = maxScreenHeight * 0.08f, bottom = maxScreenHeight * 0.92f;
        final float step = amount > 0 ? dpToPx(70) : -dpToPx(70); // หมุนขึ้น = นิ้วลากลง
        // นิ้วสุดขอบแล้ว ยกก่อน แล้วเริ่มลากรอบใหม่
        if (wheelPtr != -1 && (step > 0 ? wheelY >= bottom - 1 : wheelY <= top + 1)) wheelRelease();
        if (wheelPtr == -1) {
            wheelPtr = allocTapPtr();
            delayedPtrs.add(wheelPtr); // จองหมายเลขนิ้วไว้ ไม่ให้ปุ่มอื่นใช้ซ้ำ
            wheelX = mouseController.getCursorX();
            wheelY = Math.max(top, Math.min(bottom, mouseController.getCursorY()));
            wheelTargetY = wheelY;
            wheelToken = TouchSimulator.simulateDown(wheelPtr, Math.round(wheelX), Math.round(wheelY));
            handler.postDelayed(wheelStep, 8);
        }
        wheelTargetY = Math.max(top, Math.min(bottom, wheelTargetY + step));
        wheelLastMs = android.os.SystemClock.uptimeMillis();
    }

    private final Runnable wheelStep = new Runnable() {
        @Override
        public void run() {
            if (wheelPtr == -1) return;
            float diff = wheelTargetY - wheelY;
            if (Math.abs(diff) >= 1f) {
                wheelY += diff * 0.25f;
                TouchSimulator.simulateMoveF(wheelToken, wheelPtr, wheelX, wheelY);
            } else if (destroyed || android.os.SystemClock.uptimeMillis() - wheelLastMs > 120) {
                wheelRelease();
                return;
            }
            handler.postDelayed(this, 8);
        }
    };

    private void wheelRelease() {
        handler.removeCallbacks(wheelStep);
        if (wheelPtr == -1) return;
        TouchSimulator.simulateUp(wheelToken, wheelPtr, Math.round(wheelX), Math.round(wheelY));
        delayedPtrs.remove(wheelPtr);
        wheelPtr = -1;
    }

    // Trigger every on-screen button that is mapped to the given mouse code (no scan code)
    private void dispatchMouseKey(int code, boolean down) {
        if (destroyed) return;

        // Waiting for a key in edit mode: assign this mouse button to the pending button
        if (down && isWaitingForKey && pendingMappingButton != null) {
            assignMouseCodeToPending(code);
            return;
        }
        if (down && hkWait == 4) {
            saveFireRapidKey(makeKeyId(code, 0));
            cancelHkWait();
            return;
        }
        if (fireRapidKeyId != -1 && idScan(fireRapidKeyId) == 0 && idKeyCode(fireRapidKeyId) == code) {
            View fire = findFireButton();
            if (fire != null && Boolean.TRUE.equals(buttonFireRapidMap.get(fire))) {
                if (!down) rapidStop(fire);
                else if (!isEditModeActive() && isTargetInForeground) rapidStart(fire);
                return;
            }
        }
        if (isEditModeActive() || !isTargetInForeground) return;

        for (Map.Entry<View, Integer> e : new ArrayList<>(buttonKeyMap.entrySet())) {
            Integer v = e.getValue();
            View b = e.getKey();
            if (v == null || b == null) continue;
            if (idScan(v) != 0 || idKeyCode(v) != code) continue;
            String tag = String.valueOf(b.getTag());
            if ("DPAD".equals(tag)) continue;

            if ("HOLD_CURSOR".equals(tag)) {
                setHoldCursor(down);
            } else if ("HIDE_MOUSE".equals(tag)) {
                if (down) toggleViewModeFromKey();
            } else if ("MOUSE_LOCK".equals(tag)) {
                if (down) toggleMouseLock();
            } else if ("RAPID_FIRE".equals(tag)) {
                if (down) rapidPress(b); else rapidRelease(b);
            } else if ("NORMAL".equals(tag)) {
                if (down) {
                    Integer cur = tapHeldPtr.get(b);
                    if (cur == null || !TouchSimulator.isHeld(cur)) {
                        int[] l = new int[2];
                        b.getLocationOnScreen(l);
                        int hptr = allocTapPtr();
                        tapHeldPtr.put(b, hptr);
                        delayedPress(b, hptr, l[0] + b.getWidth() / 2, l[1] + b.getHeight() / 2);
                    }
                } else {
                    Integer hp = tapHeldPtr.remove(b);
                    if (hp != null) delayedRelease(b, hp);
                }
            } else {
                if (down && !tapDebounced(code * 31 + System.identityHashCode(b))) {
                    int[] loc = new int[2];
                    b.getLocationOnScreen(loc);
                    int ptr = TAP_PTR_BASE + (tapPtrCounter++ % TAP_PTR_POOL);
                    delayedClick(b, ptr, loc[0] + b.getWidth() / 2, loc[1] + b.getHeight() / 2);
                }
            }
        }
    }

    // Assign a mouse code (middle / side buttons / wheel) to the button waiting for a key
    private void assignMouseCodeToPending(int code) {
        if (pendingMappingButton == null) return;
        final int id = makeKeyId(code, 0);
        for (Map.Entry<View, Integer> entry : buttonKeyMap.entrySet()) {
            if (entry.getKey() != pendingMappingButton && entry.getValue() != null
                    && entry.getValue() == id) {
                Toast.makeText(this, Lang.tr("Cannot assign a duplicate button!"), Toast.LENGTH_SHORT).show();
                cancelKeyWait();
                return;
            }
        }
        finishAssign(id, "");
    }

    @Override
    public void onRightClick() {
        if (urume != null) urume.flash(60002); // [URUME]
        markActivity(); // [REST]
        if (restView != null) { hideRestScreen(); return; }
        if (destroyed) return;
        if (isWaitingForKey && pendingMappingButton != null) {
            assignMouseRightToPending();
            return;
        }

        final int rightId = makeKeyId(60002, 0);
        // [RAPID] คลิกขวาถูกเลือกเป็นปุ่มแตะรัว: กดค้าง = แตะรัว ไม่ทำพฤติกรรมคลิกขวาปกติ
        if (fireRapidKeyId == rightId) {
            View fire = findFireButton();
            if (fire != null && Boolean.TRUE.equals(buttonFireRapidMap.get(fire))
                    && !isEditModeActive() && isTargetInForeground) {
                rapidStart(fire);
                return;
            }
        }
        Boolean tapBlocked = null;
        for (Map.Entry<View, Integer> e : new ArrayList<>(buttonKeyMap.entrySet())) {
            Integer v = e.getValue();
            View b = e.getKey();
            if (v == null || b == null || v.intValue() != rightId) continue;
            String tag = String.valueOf(b.getTag());
            if ("DPAD".equals(tag)) continue;
            if (isEditModeActive() || !isTargetInForeground) continue;
            if ("HOLD_CURSOR".equals(tag)) {
                setHoldCursor(!holdCursorActive); // right click has no release event
            } else if ("HIDE_MOUSE".equals(tag)) {
                toggleViewModeFromKey();
            } else if ("MOUSE_LOCK".equals(tag)) {
                toggleMouseLock();
            } else {
                if (tapBlocked == null) tapBlocked = tapDebounced(60002);
                if (tapBlocked) continue;
                int[] loc = new int[2];
                b.getLocationOnScreen(loc);
                // [FIX] use a pooled pointer id (like every other path) instead of pointer 0
                lastScopeClickAt = android.os.SystemClock.uptimeMillis(); // [SCOPE->FIRE FIX]
                int rptr = TAP_PTR_BASE + (tapPtrCounter++ % TAP_PTR_POOL);
                delayedClick(b, rptr, loc[0] + b.getWidth() / 2, loc[1] + b.getHeight() / 2);
            }
        }

        // [FIX] A right click used to fall back to toggleMouseLock() when nothing was mapped to it.
        // That is removed: the mouse mode (view/lock) can now only be changed by a view button that the user
        // assigned a key to. With no view button set, a right click does nothing and never touches the buttons.
    }

    private View findFireButton() {
        for (Map.Entry<View, Integer> e : buttonKeyMap.entrySet()) {
            View b = e.getKey();
            if (b != null && "FIRE".equals(String.valueOf(b.getTag()))) {
                return b;
            }
        }
        return null;
    }

    private void assignMouseRightToPending() {
        if (pendingMappingButton == null) return;
        final int id = makeKeyId(60002, 0);
        int used = 0;
        for (Map.Entry<View, Integer> entry : buttonKeyMap.entrySet()) {
            if (entry.getKey() != pendingMappingButton && entry.getValue() != null
                    && entry.getValue() == id) used++;
        }
        if (used >= 2) {
            Toast.makeText(this, "คลิกขวาตั้งได้สูงสุด 2 ปุ่ม", Toast.LENGTH_SHORT).show();
            cancelKeyWait();
            return;
        }
        finishAssign(id, "");
    }

    @Override
    public boolean onKeyEvent(KeyEvent event) {
        return handleKey(event);
    }

    @Override
    public void onRightReleased() {
        final int rightId = makeKeyId(60002, 0);
        if (fireRapidKeyId == rightId) {
            View fire = findFireButton();
            if (fire != null) rapidStop(fire);
        }
    }

    @Override
    public void onWindowFocusLost() {
        cancelPendingFire(); // [SCOPE->FIRE FIX]
        stopRecoil(); // [RECOIL]
        releaseAllTapHolds();
        if (dPadController != null) dPadController.release();
        stopAllRapidTaps();
        onMouseLockedLeftUp();
    }

    private void startForegroundServiceForAndroid16() {
        String CHANNEL_ID = "MynovoOverlayService";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "Blue Mouse Pro", NotificationManager.IMPORTANCE_LOW);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ?
                new Notification.Builder(this, CHANNEL_ID) : new Notification.Builder(this);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent stopIntent = new Intent(this, FloatingService.class).setAction(ACTION_STOP);
            android.app.PendingIntent stopPi = android.app.PendingIntent.getService(
                    this, 0, stopIntent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(new Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                    Lang.tr("Close app"), stopPi).build());
        }

        Notification notification = builder
                .setContentTitle(Lang.tr("Blue Mouse Pro is running"))
                .setContentText(Lang.tr("Keymapper is ready"))
                .setSmallIcon(getDrawableId("app_b", android.R.drawable.ic_menu_compass))
                .build();

        if (Build.VERSION.SDK_INT >= 34) {
            int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
            // [REC] after the user accepted the capture dialog the service must also declare the mediaProjection type
            if (recProjectionGranted) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
            startForeground(1, notification, type);
        } else if (Build.VERSION.SDK_INT >= 29 && recProjectionGranted) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(1, notification);
        }
    }

    public void showWarningDialog(String titleText, String messageText, Runnable onConfirm) {
        if (destroyed) return;
        try {
            if (warningDialogView != null && warningDialogView.getParent() != null) {
                windowManager.removeView(warningDialogView);
            }

            LinearLayout dialogLayout = new LinearLayout(ui());
            dialogLayout.setOrientation(LinearLayout.VERTICAL);
            dialogLayout.setPadding(dpToPx(20), dpToPx(20), dpToPx(20), dpToPx(20));

            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.parseColor("#151823"));
            bg.setCornerRadius(dpToPx(20));
            bg.setStroke(dpToPx(1), Color.parseColor("#2E3447"));
            dialogLayout.setBackground(bg);

            TextView tvTitle = new TextView(ui());
            tvTitle.setText(titleText);
            tvTitle.setTextColor(Color.WHITE);
            tvTitle.setTextSize(14f);
            tvTitle.setPadding(0, 0, 0, dpToPx(10));
            dialogLayout.addView(tvTitle);

            TextView tvMessage = new TextView(ui());
            tvMessage.setText(messageText);
            tvMessage.setTextColor(Color.parseColor("#D0D5DD"));
            tvMessage.setTextSize(13f);
            tvMessage.setLineSpacing(dpToPx(3), 1.0f);
            tvMessage.setPadding(0, 0, 0, dpToPx(20));
            dialogLayout.addView(tvMessage);

            LinearLayout btnLayout = new LinearLayout(ui());
            btnLayout.setOrientation(LinearLayout.HORIZONTAL);
            btnLayout.setGravity(Gravity.END);

            Button btnCancel = new Button(ui());
            btnCancel.setText(Lang.tr("Close"));
            btnCancel.setTextColor(Color.parseColor("#FF5555"));
            btnCancel.setTextSize(13f);
            btnCancel.setAllCaps(false);
            GradientDrawable cancelBg = new GradientDrawable();
            cancelBg.setColor(Color.parseColor("#2D1B22"));
            cancelBg.setCornerRadius(dpToPx(10));
            btnCancel.setBackground(cancelBg);
            LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(dpToPx(90), dpToPx(38));
            cancelParams.rightMargin = dpToPx(10);
            btnCancel.setLayoutParams(cancelParams);
            btnCancel.setOnClickListener(v -> closeWarningDialog());
            btnLayout.addView(btnCancel);

            Button btnConfirm = new Button(ui());
            btnConfirm.setText(Lang.tr("OK"));
            btnConfirm.setTextColor(Color.WHITE);
            btnConfirm.setTextSize(13f);
            btnConfirm.setAllCaps(false);
            GradientDrawable confirmBg = new GradientDrawable();
            confirmBg.setColor(Color.parseColor("#50FA7B"));
            confirmBg.setCornerRadius(dpToPx(10));
            btnConfirm.setBackground(confirmBg);
            LinearLayout.LayoutParams confirmParams = new LinearLayout.LayoutParams(dpToPx(90), dpToPx(38));
            btnConfirm.setLayoutParams(confirmParams);
            btnConfirm.setOnClickListener(v -> {
                closeWarningDialog();
                if (onConfirm != null) onConfirm.run();
            });
            btnLayout.addView(btnConfirm);

            dialogLayout.addView(btnLayout);
            warningDialogView = dialogLayout;

            warningParams = new WindowManager.LayoutParams(
                    dpToPx(320), WindowManager.LayoutParams.WRAP_CONTENT, overlayType(),
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT
            );
            warningParams.gravity = Gravity.CENTER;

            windowManager.addView(warningDialogView, warningParams);
            bringCursorToFront();
        } catch (Exception e) {}
    }

    private void closeWarningDialog() {
        try {
            if (warningDialogView != null && warningDialogView.getParent() != null) {
                windowManager.removeView(warningDialogView);
            }
        } catch (Exception ignored) {}
        warningDialogView = null;
    }

    private void checkFirstTimeLaunch() {
    }

    // [fix buttons not tappable] This full-screen window used to stay attached with alpha 0.3 even while hidden.
    // Android 12+ combines the alpha of ALL overlay windows of this app that cover a touch point
    // (button 0.79 + background 0.3 -> ~0.85 > 0.8) and blocks the touch. So outside edit mode the window now has
    // alpha 0 and is not touchable (see setEditBgActive). It stays attached so its z-order stays BELOW the buttons/menus.
    private void createEditModeBackground() {
        try {
            editModeBackgroundView = new FrameLayout(ui());
            editModeBackgroundView.setBackgroundColor(Color.parseColor("#26000000"));

            editBgParams = new WindowManager.LayoutParams(
                    1, 1, overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT
            );
            editBgParams.gravity = Gravity.TOP | Gravity.START;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                editBgParams.alpha = 0f;
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                editBgParams.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            }

            editModeBackgroundView.setVisibility(View.GONE);
            editModeBackgroundView.setOnTouchListener((v, event) -> {
                if (event.getAction() == MotionEvent.ACTION_DOWN) {
                    // [1-TAP ADD] nothing is visible yet: a mouse click on the same spot = assign that mouse button,
                    // a finger tap or a click somewhere else = move the new button there
                    if (hiddenNewButton != null) {
                        WindowManager.LayoutParams hp = (WindowManager.LayoutParams) hiddenNewButton.getLayoutParams();
                        float half = dpToPx(globalBtnSizeDp) / 2f + dpToPx(10);
                        boolean sameSpot = hp != null
                                && Math.abs(event.getRawX() - (hp.x + half)) <= half
                                && Math.abs(event.getRawY() - (hp.y + half)) <= half;
                        if (!sameSpot || event.getToolType(0) != MotionEvent.TOOL_TYPE_MOUSE) cancelKeyWait();
                    }
                    if (isWaitingForKey && pendingMappingButton != null) {
                        if ((event.getButtonState() & MotionEvent.BUTTON_SECONDARY) != 0) {
                            assignMouseRightToPending();
                        } else {
                            assignMouseLeftToPending();
                        }
                        return true;
                    }
                    if (isWaitingForKey) cancelKeyWait();

                    // [1-TAP ADD] one click on an empty spot adds a tap button there and waits for its key
                    int btnSize = dpToPx(globalBtnSizeDp);
                    int spawnX = (int) event.getRawX() - (btnSize / 2) - dpToPx(10); // 10dp = container padding
                    int spawnY = (int) event.getRawY() - (btnSize / 2) - dpToPx(10);
                    addNewMappingButton("NORMAL", spawnX, spawnY, true, -1, false);
                    if (pendingMappingButton != null) {
                        hiddenNewButton = pendingMappingButton;
                        hiddenNewButton.setVisibility(View.INVISIBLE);
                    }
                }
                return true;
            });

            windowManager.addView(editModeBackgroundView, editBgParams);
        } catch (Exception e) {
            Log.e("OVERLAY", "createEditModeBackground failed", e);
        }
    }

    // [fix buttons not tappable] edit mode ON  -> alpha 0.3 + touchable (dims the screen, catches double-tap)
    //                            edit mode OFF -> alpha 0   + not touchable (does not count for the occlusion check)
    private void setEditBgActive(boolean on) {
        try {
            if (editModeBackgroundView == null || editBgParams == null
                    || editModeBackgroundView.getParent() == null || windowManager == null) return;
            boolean touchable = (editBgParams.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0;
            int wantSize = on ? WindowManager.LayoutParams.MATCH_PARENT : 1;
            boolean sizeOk = editBgParams.width == wantSize && editBgParams.height == wantSize;
            float wantAlpha = on ? 0.3f : 0f;
            boolean alphaOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                    || editBgParams.alpha == wantAlpha;
            if (touchable == on && alphaOk && sizeOk) return;

            if (on) editBgParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            else editBgParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            editBgParams.width = wantSize;
            editBgParams.height = wantSize;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) editBgParams.alpha = wantAlpha;
            windowManager.updateViewLayout(editModeBackgroundView, editBgParams);
        } catch (Exception ignored) {}
    }

    // [fix buttons not tappable while playing] Android 12+ drops touches that pass through an "untrusted" overlay
    // whose window alpha is above maximum_obscuring_opacity_for_touch (default 0.8). The buttons inject taps into the
    // game underneath them, so those taps were being dropped. Through Shizuku we turn the check off AND raise the
    // opacity limit to 1.0 (some ROMs ignore one of the two). Both are system-wide settings and are
    // deleted again in restoreNavBlocking() when the service stops.
    private void unblockUntrustedTouches() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        new Thread(() -> {
            for (int i = 0; i < 6 && !destroyed; i++) {
                runShizukuShell("settings put global block_untrusted_touches 0");
                runShizukuShell("settings put global maximum_obscuring_opacity_for_touch 1.0");
                String m = cleanSetting(runShizukuShell("settings get global block_untrusted_touches"));
                String o = cleanSetting(runShizukuShell("settings get global maximum_obscuring_opacity_for_touch"));
                Log.i("UNTRUSTED", "mode=" + m + " maxOpacity=" + o);
                if ("0".equals(m) && o != null && o.startsWith("1")) return;
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
            }
        }, "UnblockTouches").start();
    }

    // [REC] Skip the screen-capture consent dialog: with Shizuku the PROJECT_MEDIA appop can be set to allow,
    // so the system grants the MediaProjection without asking (Android 14+ asks again for every recording otherwise).
    private void allowProjectionSync() {
        try {
            runShizukuShell("appops set " + getPackageName() + " PROJECT_MEDIA allow");
            runShizukuShell("cmd appops set --user 0 " + getPackageName() + " PROJECT_MEDIA allow");
            // microphone permission for recording sound (removes the "Allow the Microphone permission" toast)
            runShizukuShell("pm grant " + getPackageName() + " android.permission.RECORD_AUDIO");
            runShizukuShell("appops set " + getPackageName() + " RECORD_AUDIO allow");
        } catch (Throwable ignored) {}
    }

    private void allowProjectionViaShizuku() {
        new Thread(this::allowProjectionSync, "AllowProjection").start();
    }

    // Apply the current btnWindowAlpha to every button window that already exists
    private void applyButtonWindowAlpha() {
        if (destroyed || windowManager == null) return;
        for (View b : new ArrayList<>(mappingButtons)) {
            if (b == null) continue;
            try {
                WindowManager.LayoutParams lp = (WindowManager.LayoutParams) b.getLayoutParams();
                if (lp == null || lp.alpha == btnWindowAlpha) continue;
                lp.alpha = btnWindowAlpha;
                windowManager.updateViewLayout(b, lp);
            } catch (Exception ignored) {}
        }
    }

    private void loadSettings() {
        SharedPreferences prefs = getSharedPreferences(settingsPrefsName(), MODE_PRIVATE);
        currentAlpha = Math.max(0.4f, prefs.getFloat("alpha", 0.9f));
        mouseSensitivity = prefs.getFloat("sensitivity", 4.0f);
        viewXBoost = prefs.getFloat("viewXBoost", 1.0f);
        cursorSize = prefs.getInt("cursorSize", dpToPx(36));
        dpadSizeDp = prefs.getInt("dpadSizeDp", 160);
        dpadSize = dpToPx(dpadSizeDp);
        globalBtnSizeDp = Math.max(20, Math.min(96, prefs.getInt("btnSizeDp", 32)));
        globalBtnAlpha = Math.max(BTN_MIN_ALPHA, Math.min(1.0f, prefs.getFloat("btnViewAlpha2", 0.5f)));
    }

    private void saveSettings() {
        SharedPreferences prefs = getSharedPreferences(settingsPrefsName(), MODE_PRIVATE);
        prefs.edit()
             .putFloat("alpha", currentAlpha)
             .putFloat("sensitivity", mouseSensitivity)
             .putFloat("viewXBoost", viewXBoost)
             .putInt("cursorSize", cursorSize)
             .putInt("dpadSizeDp", dpadSizeDp)
             .putInt("btnSizeDp", globalBtnSizeDp)
             .putFloat("btnViewAlpha2", globalBtnAlpha)
             .apply();
    }

    private void rememberExternal(int id) {
        if (id > 0 && id != lastExtDisplayId) {
            lastExtDisplayId = id;
            try {
                getSharedPreferences("MynovoCore", MODE_PRIVATE).edit()
                        .putInt("last_ext_display", id).apply();
            } catch (Exception ignored) {}
        }
    }

    // real: 0 = phone, >0 = external display, <0 = unknown  -> returns the display to place the buttons on
    // [changed] display swapping removed; returns the detected display directly
    private int mapDisplay(int real) {
        if (real > 0) rememberExternal(real);
        return real;
    }

    private int detectInitialDisplaySync(final String pkg) {
        if (pkg == null || pkg.isEmpty()) return android.view.Display.DEFAULT_DISPLAY;
        final int[] result = {android.view.Display.DEFAULT_DISPLAY};
        Thread t = new Thread(() -> {
            try {
                int q = queryGameDisplay(pkg);
                if (q >= 0) {
                    int m = mapDisplay(q);
                    if (m > 0) result[0] = m;
                }
            } catch (Throwable ignored) {}
        });
        t.start();
        try { t.join(400); } catch (InterruptedException ignored) {}
        return result[0];
    }

    // [lag fix] ตรวจจอเกมแบบไม่มี timeout สำหรับเรียกจากเธรดเบื้องหลังเท่านั้น
    private int detectInitialDisplayBlocking(final String pkg) {
        int result = android.view.Display.DEFAULT_DISPLAY;
        if (pkg == null || pkg.isEmpty()) return result;
        try {
            int q = queryGameDisplay(pkg);
            if (q >= 0) {
                int m = mapDisplay(q);
                if (m > 0) result = m;
            }
        } catch (Throwable ignored) {}
        return result;
    }

    // ส่วนท้ายของ onStartCommand (เรียกบน main thread หลังรู้ว่าเกมอยู่จอไหน)
    private void finishRestartAfterDisplayKnown() {
        if (targetDisplay != null) {
            android.view.Display want = findTargetDisplay();
            if (want != null && want.getDisplayId() != targetDisplay.getDisplayId()) {
                rebuildOverlayForDisplay(want);
            }
        }

        startAppMonitor();
        handler.post(this::loadPresetFromCloud);
    }

    private volatile boolean displayConfirmed = false;

    // [changed] returns ONLY "the display the game is actually resumed on"
    //   0  = phone screen, >0 = DeX/external display, -1 = unknown/ambiguous
    // Previously it used non-resumed ActivityRecords (stale records left on the other display), which caused wrong display switches
    private int queryGameDisplay(String pkg) {
        int a = queryDisplayViaWindow(pkg);
        if (a >= 0) {
            Log.i("DISPLAY", "window -> " + a);
            return a;
        }
        int b = queryDisplayViaActivities(pkg);
        Log.i("DISPLAY", "activities -> " + b);
        return b;
    }

    // [new] primary method: dumpsys window displays identifies the display clearly with "mDisplayId=N" and mFocusedApp/mCurrentFocus per display
    private int queryDisplayViaWindow(String pkg) {
        Process proc = null;
        java.util.concurrent.ScheduledFuture<?> killer = null;
        try {
            if (pkg == null || pkg.isEmpty() || !Shizuku.pingBinder()) return -1;
            if (shizukuNewProcess == null) {
                shizukuNewProcess = Shizuku.class.getDeclaredMethod(
                        "newProcess", String[].class, String[].class, String.class);
                shizukuNewProcess.setAccessible(true);
            }
            proc = (Process) shizukuNewProcess.invoke(null, new Object[]{
                    new String[]{"sh", "-c",
                            "dumpsys window displays | grep -E 'mDisplayId=|mFocusedApp=|mCurrentFocus='"},
                    null, null});
            killer = killAfterTimeout(proc);
            java.util.regex.Pattern pat = java.util.regex.Pattern.compile("u\\d+\\s+([A-Za-z0-9_.]+)/");
            java.util.regex.Pattern dispPat = java.util.regex.Pattern.compile("mDisplayId=(\\d+)");
            int cur = -1;
            int other = -1;
            boolean onZero = false;
            java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(proc.getInputStream()));
            String line;
            while ((line = reader.readLine()) != null) {
                boolean isFocus = line.contains("mFocusedApp=") || line.contains("mCurrentFocus=");
                java.util.regex.Matcher dm2 = dispPat.matcher(line);
                if (dm2.find()) {
                    cur = Integer.parseInt(dm2.group(1));
                    if (!isFocus) continue;
                }
                if (!isFocus) continue;
                java.util.regex.Matcher m = pat.matcher(line);
                if (!m.find()) continue;
                if (cur >= 0 && pkg.equals(m.group(1))) {
                    if (cur == 0) onZero = true;
                    else other = cur;
                }
            }
            try { reader.close(); } catch (Exception ignored) {}
            try { proc.waitFor(); } catch (Exception ignored) {}

            if (other > 0 && !onZero) return other;
            if (onZero && other <= 0) return 0;
            return -1;
        } catch (Throwable t) {
            return -1;
        } finally {
            closeShell(proc, killer);
        }
    }

    // Fallback method: dumpsys activity activities
    private int queryDisplayViaActivities(String pkg) {
        Process proc = null;
        java.util.concurrent.ScheduledFuture<?> killer = null;
        try {
            if (pkg == null || pkg.isEmpty() || !Shizuku.pingBinder()) return -1;
            if (shizukuNewProcess == null) {
                shizukuNewProcess = Shizuku.class.getDeclaredMethod(
                        "newProcess", String[].class, String[].class, String.class);
                shizukuNewProcess.setAccessible(true);
            }
            proc = (Process) shizukuNewProcess.invoke(null, new Object[]{
                    new String[]{"sh", "-c", "dumpsys activity activities | grep -E 'Display #|ResumedActivity'"},
                    null, null});
            killer = killAfterTimeout(proc);
            java.util.regex.Pattern pat = java.util.regex.Pattern.compile("u\\d+\\s+([A-Za-z0-9_.]+)/");
            java.util.regex.Pattern dispPat = java.util.regex.Pattern.compile("Display #(\\d+)");
            int curDisplay = -1;
            int other = -1;
            boolean onZero = false;
            java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(proc.getInputStream()));
            String line;
            while ((line = reader.readLine()) != null) {
                java.util.regex.Matcher dm2 = dispPat.matcher(line);
                if (dm2.find()) {
                    curDisplay = Integer.parseInt(dm2.group(1));
                    continue;
                }
                java.util.regex.Matcher m = pat.matcher(line);
                if (!m.find()) continue;
                boolean isGlobalLine = line.contains("topResumedActivity") || line.contains("mLastResumed");
                if (!isGlobalLine && curDisplay >= 0 && pkg.equals(m.group(1))) {
                    if (curDisplay == 0) onZero = true;
                    else other = curDisplay;
                }
            }
            try { reader.close(); } catch (Exception ignored) {}
            try { proc.waitFor(); } catch (Exception ignored) {}

            if (other > 0 && !onZero) return other;
            if (onZero && other <= 0) return 0;
            return -1;
        } catch (Throwable t) {
            return -1;
        } finally {
            closeShell(proc, killer);
        }
    }

    private volatile boolean probeActive = false;

    // [STABILITY] a hung shell command must not block its thread forever, and every process must be released
    private static final long SHELL_TIMEOUT_MS = 10000;
    private static final java.util.concurrent.ScheduledExecutorService shellWatchdog =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor();

    private static java.util.concurrent.ScheduledFuture<?> killAfterTimeout(final Process p) {
        return shellWatchdog.schedule(() -> {
            try { p.destroy(); } catch (Throwable ignored) {}
        }, SHELL_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    private static void closeShell(Process p, java.util.concurrent.ScheduledFuture<?> killer) {
        if (killer != null) killer.cancel(false);
        if (p != null) {
            try { p.destroy(); } catch (Throwable ignored) {}
        }
    }

    private String runShizukuShell(String cmd) {
        if (cmd.startsWith("wm size ")) wmSizeCache = null; // size is changing
        Process proc = null;
        java.util.concurrent.ScheduledFuture<?> killer = null;
        try {
            if (!Shizuku.pingBinder()) return null;
            if (shizukuNewProcess == null) {
                shizukuNewProcess = Shizuku.class.getDeclaredMethod(
                        "newProcess", String[].class, String[].class, String.class);
                shizukuNewProcess.setAccessible(true);
            }
            proc = (Process) shizukuNewProcess.invoke(null, new Object[]{
                    new String[]{"sh", "-c", cmd + " 2>&1"}, null, null});
            killer = killAfterTimeout(proc);
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(proc.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String l;
            while ((l = r.readLine()) != null) sb.append(l).append('\n');
            try { r.close(); } catch (Exception ignored) {}
            try { proc.waitFor(); } catch (Exception ignored) {}
            if (cmd.startsWith("wm size ")) wmSizeCache = null;
            return sb.toString();
        } catch (Throwable t) {
            return null;
        } finally {
            closeShell(proc, killer);
        }
    }

    // Start InputServer through Shizuku (same as running activate.sh in adb shell).
    // Injection via InputServer is much faster than the Shizuku binder path (via=shizuku).
    private void showInputServerStatus() {
        handler.post(() -> {
            if (destroyed) return;
            Toast.makeText(this, ShellServerClient.isConnected()
                    ? "InputServer: ต่อแล้ว" : "InputServer: ยังไม่ต่อ", Toast.LENGTH_LONG).show();
        });
    }

    private void ensureInputServerViaShizuku() {
        new Thread(() -> {
            try {
                // already running? (activate.sh was run before)
                for (int i = 0; i < 4 && !ShellServerClient.isConnected() && !destroyed; i++) {
                    ShellServerClient.ensureConnectedAsync();
                    Thread.sleep(500);
                }
                if (ShellServerClient.isConnected() || destroyed) { showInputServerStatus(); return; }

                if (!Shizuku.pingBinder() || Shizuku.checkSelfPermission()
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    Log.w("InputServer", "Shizuku not ready, cannot start InputServer");
                    showInputServerStatus();
                    return;
                }

                String cmd = ShellServerSetup.prepare(this); // writes activate.sh + token
                String out = runShizukuShell(cmd);
                Log.i("InputServer", "activate: " + out);

                for (int i = 0; i < 12 && !ShellServerClient.isConnected() && !destroyed; i++) {
                    ShellServerClient.ensureConnectedAsync();
                    Thread.sleep(500);
                }
                Log.i("InputServer", "connected=" + ShellServerClient.isConnected());
                showInputServerStatus();
            } catch (Throwable t) {
                Log.w("InputServer", "start failed: " + t);
            }
        }, "InputServerBoot").start();
    }

    private void ensureDisplayAccessible(int id) {
        try {
            if (id <= 0) return;
            android.hardware.display.DisplayManager dm =
                    (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
            if (dm == null || dm.getDisplay(id) != null) return;

            runShizukuShell("am start --display " + id
                    + " --activity-no-animation -n " + getPackageName()
                    + "/com.mynovo.mynovo1.DisplayProbeActivity");
            probeActive = true;

            long end = android.os.SystemClock.uptimeMillis() + 3000;
            while (android.os.SystemClock.uptimeMillis() < end && !destroyed) {
                if (dm.getDisplay(id) != null) return;
                try { Thread.sleep(150); } catch (InterruptedException ignored) {}
            }
        } catch (Throwable t) {}
    }

    // [changed] display selection order at startup:
    //   1) check which display the game is really resumed on (two identical reads in a row) -> use it
    //   2) if the game is not seen yet -> use the display passed by the Intent as a hint (GAME_DISPLAY)
    //   3) if there is no hint -> phone screen
    private void waitForGameDisplayThenBuild(final String pkg) {
        new Thread(() -> {
            final int hint = forcedDisplayId;
            int id = -1;
            int last = -2;
            int same = 0;

            long deadline = android.os.SystemClock.uptimeMillis() + 4000;
            while (!destroyed && android.os.SystemClock.uptimeMillis() < deadline) {
                int q = queryGameDisplay(pkg);
                if (q >= 0) {
                    if (q == last) same++;
                    else { last = q; same = 1; }
                    if (same >= 2) { id = q; break; }
                }
                try { Thread.sleep(100); } catch (InterruptedException ignored) {}
            }

            if (id >= 0) { lastObservedReal = id; id = mapDisplay(id); }
            else id = hint;

            if (id > 0 && !destroyed) {
                ensureDisplayAccessible(id);
            }

            final int finalId = id;
            handler.post(() -> {
                if (destroyed) return;
                displayConfirmed = finalId >= 0;
                gameDisplayId = (finalId > 0) ? finalId : -1;
                handler.postDelayed(() -> tryBuild(0), BUILD_DELAY_MS);
            });
        }).start();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || ACTION_STOP.equals(intent.getAction())) {
            killOnDestroy = true;
            stopSelf();
            return START_NOT_STICKY;
        }

        if (intent.hasExtra("GAME_PACKAGE")) {
            targetPackage = intent.getStringExtra("GAME_PACKAGE");
            if (targetPackage == null) targetPackage = "";

            forcedDisplayId = intent.getIntExtra("GAME_DISPLAY", -1);
            Log.i("OVERLAY", "onStartCommand pkg=" + targetPackage + " display=" + forcedDisplayId
                    + " sdk=" + Build.VERSION.SDK_INT);
            dbg("onStartCommand overlayInit=" + overlayInitialized + " built=" + overlayBuilt);
            targetSeen = false;
            ownAppCount = 0;
            awaySince = 0;
            pendingExtId = -1;
            pendingExtCount = 0;
            pendingDefaultCount = 0;

            if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "ยังไม่ได้เปิดสิทธิ์ แสดงทับแอปอื่น", Toast.LENGTH_LONG).show();
            }

            unblockUntrustedTouches();
            allowProjectionViaShizuku(); // [REC] no consent dialog on every recording

            if (!overlayInitialized) {
                overlayInitialized = true;
                try { startForegroundServiceForAndroid16(); } catch (Exception ignored) {}
                if (forcedDisplayId == 0) {
                    // [FIX] game was launched on the phone screen (no DeX): build the overlay right away
                    // instead of waiting up to 4 s for dumpsys polling
                    gameDisplayId = -1;
                    displayConfirmed = true;
                    handler.postDelayed(() -> tryBuild(0), BUILD_DELAY_MS);
                } else {
                    waitForGameDisplayThenBuild(targetPackage);
                }
                return START_NOT_STICKY;
            }

            if (!overlayBuilt && targetDisplay != null) {
                tryBuild(0);
                return START_NOT_STICKY;
            }

            if (forcedDisplayId > 0) {
                gameDisplayId = forcedDisplayId;
            } else if (forcedDisplayId == 0) {
                gameDisplayId = -1;
            } else {
                // [lag fix] เดิมรอผลตรวจจอบน main thread (join 400ms) ตอนนี้ตรวจในเธรดแยกแล้วค่อยกลับมาทำต่อ
                final String pkgDetect = targetPackage;
                new Thread(() -> {
                    final int detected = detectInitialDisplayBlocking(pkgDetect);
                    handler.post(() -> {
                        if (destroyed) return;
                        gameDisplayId = (detected != android.view.Display.DEFAULT_DISPLAY) ? detected : -1;
                        finishRestartAfterDisplayKnown();
                    });
                }, "DetectDisplay").start();
                return START_NOT_STICKY;
            }

            finishRestartAfterDisplayKnown();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (mouseController != null) mouseController.refreshScreenSize();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        killOnDestroy = true;
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private boolean isEditModeActive() {
        return isMenuShown
                || (addMenuView != null && addMenuView.getVisibility() == View.VISIBLE)
                || (iconSettingsView != null && iconSettingsView.getVisibility() == View.VISIBLE)
                || (cloudView != null && cloudView.getVisibility() == View.VISIBLE)
                || (buttonSettingsView != null && buttonSettingsView.getParent() != null)
                || (recView != null && recView.getParent() != null)
                || restSetView != null
                || crosshairSetView != null // [AIM]
                || cursorSetView != null
                || ratioPageView != null // [16:9 PAGE]
                || isWaitingForKey;
    }

    // [fix: buttons not appearing together] Work out the visibility every button should have, then apply it to
    // ALL buttons in one tight pass on the main thread, so they show/hide in the same frame.
    //   not in the game -> GONE, hidden by hotkey -> INVISIBLE, otherwise VISIBLE
    private boolean buttonsSoftHidden = false;

    private void syncButtonsVisibility() {
        // hide/show by the hotkey changes only the alpha: the windows stay VISIBLE, so the system does not
        // have to lay them out again one by one and all buttons change together
        // [NO-BLINK] never use GONE for the button windows: GONE destroys the window surface and every window then
        // re-creates/draws it on its own schedule when shown again (= buttons popping in one by one). Use alpha only.
        final int want = View.VISIBLE;
        buttonsSoftHidden = buttonsHidden && !isEditModeActive() && toggleBtnsKeyId != -1;
        for (View b : mappingButtons) {
            if (b == null) continue;
            Float own = buttonAlphaMap.get(b);
            b.setAlpha((buttonsSoftHidden || revealPending || !isTargetInForeground) ? 0f : ("DPAD".equals(b.getTag()) && !isEditModeActive() ? 0f : (own != null ? own : globalBtnAlpha)));
            if (b.getVisibility() != want) b.setVisibility(want);
        }
        // [REC] the bottom replay bar follows the same rule as the buttons
        if (replayBarView != null) {
            // [BAR vs WINDOW] the bar is hidden while the recording window is open so the two never overlap
            int barWant = (replayBarOpen && isTargetInForeground && isEditModeActive() && recView == null)
                    ? View.VISIBLE : View.GONE;
            if (replayBarView.getVisibility() != barWant) replayBarView.setVisibility(barWant);
        }
    }

    // [LOGO HIDE] hide = alpha 0 + not touchable (the window stays attached so nothing else breaks)
    private void applyLogoHidden(boolean hide) {
        if (floatingView == null || floatingParams == null || windowManager == null
                || floatingView.getParent() == null) return;
        try {
            floatingView.setAlpha(hide ? 0f : currentAlpha);
            if (hide) floatingParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            else floatingParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            windowManager.updateViewLayout(floatingView, floatingParams);
        } catch (Exception ignored) {}
    }

    // [HOLD HIDE] Shared by both hold triggers (holding the logo / holding the show-hide hotkey, LOGO_HIDE_HOLD_MS):
    // hides the logo AND all buttons together. A single press of the hotkey (toggleButtonsHidden) then restores both,
    // because buttonsHidden and logoHiddenByUser are both set here.
    private void hideLogoAndButtonsByHold() {
        logoHiddenByUser = true;
        applyLogoHidden(true);
        buttonsHidden = true;
        saveButtonsHidden();
        applyButtonsHiddenState();
    }

    // [changed] buttons can be hidden only when a hotkey is set in system settings (the on-screen "hide buttons" button was removed)
    private void applyButtonsHiddenState() {
        if (destroyed) return;
        // [LOGO HIDE] the logo comes back when edit mode opens, or when the hotkey is cleared
        // (the hotkey itself brings it back in toggleButtonsHidden())
        if (logoHiddenByUser && (isEditModeActive() || toggleBtnsKeyId == -1)) {
            logoHiddenByUser = false;
            applyLogoHidden(false);
        }
        if (!isTargetInForeground) return;
        syncButtonsVisibility();
    }

    // [HIDE REMEMBER] stays hidden across games / restarts until the hotkey is pressed again
    private void saveButtonsHidden() {
        getSharedPreferences("MynovoCore", MODE_PRIVATE).edit()
                .putBoolean("buttons_hidden", buttonsHidden).apply();
    }

    // [BAR HIDE] the top menu bar is hidden while a window is open. Alpha + not touchable (not GONE),
    // because this window also receives the key presses while a button waits for a key.
    private boolean menuBarHidden() {
        return (buttonSettingsView != null && buttonSettingsView.getParent() != null)
                || (recView != null && recView.getParent() != null)
                || restSetView != null || crosshairSetView != null || cursorSetView != null
                || gifChooseView != null || ratioPageView != null;
    }

    private void syncMenuBar() {
        if (destroyed || menuView == null || menuParams == null || menuView.getParent() == null) return;
        boolean hide = menuBarHidden();
        boolean hidden = (menuParams.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0;
        menuView.setAlpha(hide ? 0f : 1f);
        if (hide == hidden) return;
        if (hide) menuParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else menuParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try {
            windowManager.updateViewLayout(menuView, menuParams);
        } catch (Exception ignored) {}
    }

    private void toggleButtonsHidden() {
        if (destroyed || isEditModeActive() || !isTargetInForeground) return;
        // [LOGO HIDE] the hotkey also brings back a logo that was hidden by holding it.
        // If the buttons were visible the hotkey only restores the logo; if they were hidden it restores both.
        if (logoHiddenByUser) {
            logoHiddenByUser = false;
            applyLogoHidden(false);
            if (!buttonsHidden) return;
        }
        buttonsHidden = !buttonsHidden;
        saveButtonsHidden();
        applyButtonsHiddenState();
    }

    // ===== Hotkey to show/hide all buttons =====

    private String toggleKeyButtonText() {
        if (isWaitingToggleKey) return Lang.tr("Press a hotkey... (BACK = cancel)");
        return Lang.tr("Hotkey: ") + (toggleBtnsKeyId == -1
                ? Lang.tr("not set (tap to choose)") : labelOfId(toggleBtnsKeyId));
    }

    private void refreshToggleKeyButton() {
        if (btnToggleKeyRef != null) btnToggleKeyRef.setText(toggleKeyButtonText());
    }

    private void startToggleKeyWait() {
        if (isWaitingForKey) cancelKeyWait();
        if (dpadWaitSlot >= 0) cancelDpadWait();
        isWaitingToggleKey = true;
        refreshToggleKeyButton();
        syncKeyListening(); // [GAME PAUSE FIX] take window focus only while waiting for a key press
        if (cancelToggleKeyRunnable != null) handler.removeCallbacks(cancelToggleKeyRunnable);
        cancelToggleKeyRunnable = this::cancelToggleKeyWait;
        handler.postDelayed(cancelToggleKeyRunnable, 10000);
    }

    private void cancelToggleKeyWait() {
        if (cancelToggleKeyRunnable != null) handler.removeCallbacks(cancelToggleKeyRunnable);
        cancelToggleKeyRunnable = null;
        isWaitingToggleKey = false;
        refreshToggleKeyButton();
        syncKeyListening();
    }

    private void setToggleKey(int id) {
        toggleBtnsKeyId = id;
        try {
            getSharedPreferences("MynovoCore", MODE_PRIVATE).edit()
                    .putInt("toggle_btns_key", id).apply();
        } catch (Exception ignored) {}
        if (id == -1) {
            buttonsHidden = false;
            saveButtonsHidden();
            applyButtonsHiddenState();
        }
        refreshToggleKeyButton();
    }

    private void assignToggleKey(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.KEYCODE_UNKNOWN && e.getScanCode() == 0) {
            cancelToggleKeyWait();
            return;
        }
        if (dpadKeyOf(e) != -1) {
            Toast.makeText(this, Lang.tr("This key is used by the D-Pad (walk buttons)"), Toast.LENGTH_SHORT).show();
            cancelToggleKeyWait();
            return;
        }
        if (holdCursorKeyId != -1 && keyMatches(holdCursorKeyId, e)) {
            Toast.makeText(this, Lang.tr("This key is used to unlock the mouse"), Toast.LENGTH_SHORT).show();
            cancelToggleKeyWait();
            return;
        }
        for (Integer v : buttonKeyMap.values()) {
            if (v != null && keyMatches(v, e)) {
                Toast.makeText(this, Lang.tr("This key is already used by an on-screen button"), Toast.LENGTH_SHORT).show();
                cancelToggleKeyWait();
                return;
            }
        }
        cancelToggleKeyWait();
        setToggleKey(makeKeyId(e.getKeyCode(), e.getScanCode()));
        Toast.makeText(this, Lang.tr("Hotkey set to ") + labelOfId(toggleBtnsKeyId),
                Toast.LENGTH_SHORT).show();
    }

    // ===== [KB] Exclusive keyboard grab =====

    private static final android.util.SparseIntArray SCAN_TO_KEYCODE = new android.util.SparseIntArray();
    static {
        SparseFill.fill(SCAN_TO_KEYCODE);
    }

    // Linux scancode -> Android keycode table (standard keyboard keys only)
    private static final class SparseFill {
        static void fill(android.util.SparseIntArray m) {
            m.put(1, KeyEvent.KEYCODE_ESCAPE);
            for (int i = 0; i < 9; i++) m.put(2 + i, KeyEvent.KEYCODE_1 + i);
            m.put(11, KeyEvent.KEYCODE_0);
            m.put(12, KeyEvent.KEYCODE_MINUS);
            m.put(13, KeyEvent.KEYCODE_EQUALS);
            m.put(14, KeyEvent.KEYCODE_DEL);
            m.put(15, KeyEvent.KEYCODE_TAB);
            int[] r1 = {KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_R,
                    KeyEvent.KEYCODE_T, KeyEvent.KEYCODE_Y, KeyEvent.KEYCODE_U, KeyEvent.KEYCODE_I,
                    KeyEvent.KEYCODE_O, KeyEvent.KEYCODE_P};
            for (int i = 0; i < r1.length; i++) m.put(16 + i, r1[i]);
            m.put(26, KeyEvent.KEYCODE_LEFT_BRACKET);
            m.put(27, KeyEvent.KEYCODE_RIGHT_BRACKET);
            m.put(28, KeyEvent.KEYCODE_ENTER);
            m.put(29, KeyEvent.KEYCODE_CTRL_LEFT);
            int[] r2 = {KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_F,
                    KeyEvent.KEYCODE_G, KeyEvent.KEYCODE_H, KeyEvent.KEYCODE_J, KeyEvent.KEYCODE_K,
                    KeyEvent.KEYCODE_L};
            for (int i = 0; i < r2.length; i++) m.put(30 + i, r2[i]);
            m.put(39, KeyEvent.KEYCODE_SEMICOLON);
            m.put(40, KeyEvent.KEYCODE_APOSTROPHE);
            m.put(41, KeyEvent.KEYCODE_GRAVE);
            m.put(42, KeyEvent.KEYCODE_SHIFT_LEFT);
            m.put(43, KeyEvent.KEYCODE_BACKSLASH);
            int[] r3 = {KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_X, KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_V,
                    KeyEvent.KEYCODE_B, KeyEvent.KEYCODE_N, KeyEvent.KEYCODE_M};
            for (int i = 0; i < r3.length; i++) m.put(44 + i, r3[i]);
            m.put(51, KeyEvent.KEYCODE_COMMA);
            m.put(52, KeyEvent.KEYCODE_PERIOD);
            m.put(53, KeyEvent.KEYCODE_SLASH);
            m.put(54, KeyEvent.KEYCODE_SHIFT_RIGHT);
            m.put(55, KeyEvent.KEYCODE_NUMPAD_MULTIPLY);
            m.put(56, KeyEvent.KEYCODE_ALT_LEFT);
            m.put(57, KeyEvent.KEYCODE_SPACE);
            m.put(58, KeyEvent.KEYCODE_CAPS_LOCK);
            for (int i = 0; i < 10; i++) m.put(59 + i, KeyEvent.KEYCODE_F1 + i);
            m.put(69, KeyEvent.KEYCODE_NUM_LOCK);
            m.put(70, KeyEvent.KEYCODE_SCROLL_LOCK);
            for (int i = 0; i < 3; i++) m.put(71 + i, KeyEvent.KEYCODE_NUMPAD_7 + i);
            m.put(74, KeyEvent.KEYCODE_NUMPAD_SUBTRACT);
            for (int i = 0; i < 3; i++) m.put(75 + i, KeyEvent.KEYCODE_NUMPAD_4 + i);
            m.put(78, KeyEvent.KEYCODE_NUMPAD_ADD);
            for (int i = 0; i < 3; i++) m.put(79 + i, KeyEvent.KEYCODE_NUMPAD_1 + i);
            m.put(82, KeyEvent.KEYCODE_NUMPAD_0);
            m.put(83, KeyEvent.KEYCODE_NUMPAD_DOT);
            m.put(87, KeyEvent.KEYCODE_F11);
            m.put(88, KeyEvent.KEYCODE_F12);
            m.put(96, KeyEvent.KEYCODE_NUMPAD_ENTER);
            m.put(97, KeyEvent.KEYCODE_CTRL_RIGHT);
            m.put(98, KeyEvent.KEYCODE_NUMPAD_DIVIDE);
            m.put(99, KeyEvent.KEYCODE_SYSRQ);
            m.put(100, KeyEvent.KEYCODE_ALT_RIGHT);
            m.put(102, KeyEvent.KEYCODE_MOVE_HOME);
            m.put(103, KeyEvent.KEYCODE_DPAD_UP);
            m.put(104, KeyEvent.KEYCODE_PAGE_UP);
            m.put(105, KeyEvent.KEYCODE_DPAD_LEFT);
            m.put(106, KeyEvent.KEYCODE_DPAD_RIGHT);
            m.put(107, KeyEvent.KEYCODE_MOVE_END);
            m.put(108, KeyEvent.KEYCODE_DPAD_DOWN);
            m.put(109, KeyEvent.KEYCODE_PAGE_DOWN);
            m.put(110, KeyEvent.KEYCODE_INSERT);
            m.put(111, KeyEvent.KEYCODE_FORWARD_DEL);
            m.put(119, KeyEvent.KEYCODE_BREAK);
            m.put(125, KeyEvent.KEYCODE_META_LEFT);
            m.put(126, KeyEvent.KEYCODE_META_RIGHT);
            m.put(127, KeyEvent.KEYCODE_MENU);
        }
    }

    // Frames from kbgrab (called from the ShellServerClient reader thread, so always forwarded to the main handler)
    private final ShellServerClient.KeyListener kbListener = new ShellServerClient.KeyListener() {
        @Override public void onKey(final int scanCode, final int value) {
            // [lag fix] drop key-repeat frames (value==2) at the source, no need to post to the main thread
            // (mapped buttons only use down/up anyway)
            if (value == 2) return;
            final long at = android.os.SystemClock.uptimeMillis(); // [PROBE]
            handler.post(() -> onKbKey(scanCode, value));
        }
        @Override public void onMouseMove(final int dx, final int dy) {
            handler.post(() -> {
                if (!destroyed && mouseController != null) mouseController.onGrabMouseMove(dx, dy);
            });
        }
        @Override public void onMouseButton(final int code, final int value) {
            handler.post(() -> {
                if (!destroyed && mouseController != null) mouseController.onGrabMouseButton(code, value != 0);
            });
        }
        @Override public void onMouseWheel(final int amount) {
            handler.post(() -> {
                if (!destroyed && mouseController != null) onMouseScroll(amount);
            });
        }
        @Override public void onEscape() {
            handler.post(() -> onKbEscape());
        }
        @Override public void onGrabState(final int grabbedCount) {
            handler.post(() -> {
                kbGrabCount = grabbedCount;
                refreshKbGrabButton();
            });
        }
        @Override public void onDisconnected() {
            handler.post(() -> {
                kbGrabCount = 0;
                refreshKbGrabButton();
            });
        }
    };

    private void onKbKey(int scanCode, int value) {
        if (destroyed || !kbGrabRequested) return;
        if (value < 0 || value > 2) return;
        int kc = SCAN_TO_KEYCODE.get(scanCode, KeyEvent.KEYCODE_UNKNOWN);
        long now = android.os.SystemClock.uptimeMillis();
        if (value == 1 || kbDownTime == 0) kbDownTime = now;
        int action = (value == 0) ? KeyEvent.ACTION_UP : KeyEvent.ACTION_DOWN;
        int repeat = (value == 2) ? 1 : 0;
        KeyEvent ev = new KeyEvent(kbDownTime, now, action, kc, repeat, 0, 0, scanCode);
        handleKey(ev);
    }

    // User pressed Ctrl+Esc: temporarily give the keyboard back to the system
    private void onKbEscape() {
        if (destroyed) return;
        kbEscaped = true;
        updateKbGrab();
        Toast.makeText(this, Lang.tr("Keyboard released to the system (re-enable in system settings)"),
                Toast.LENGTH_LONG).show();
    }

    private final Runnable kbGrabRetry = new Runnable() {
        @Override public void run() { if (!destroyed) updateKbGrab(); }
    };

    // Work out whether we should grab right now, and issue the command when the state changes
    private void updateKbGrab() {
        // [ENTRY DELAY] do not grab the keyboard right after entering the game
        long nowGrab = android.os.SystemClock.uptimeMillis();
        if (kbGrabNotBefore == 0) kbGrabNotBefore = nowGrab + ENTRY_DELAY_MS;
        if (nowGrab < kbGrabNotBefore) {
            handler.removeCallbacks(kbGrabRetry);
            handler.postDelayed(kbGrabRetry, kbGrabNotBefore - nowGrab + 50);
            return;
        }
        boolean want = kbGrabEnabled && !kbEscaped && !destroyed && overlayBuilt
                && isTargetInForeground && !isTypingMode && !settingsTextEditing;
        if (want == kbGrabRequested) {
            refreshKbGrabButton();
            return;
        }
        kbGrabRequested = want;
        if (!want) {
            kbGrabCount = 0;
            // a grab lost midway may never deliver a "key up", so clear any stuck keys
            releaseAllTapHolds();
            if (dPadController != null) dPadController.release();
            stopAllRapidTaps();
        }
        ShellServerClient.requestKbGrab(want);
        refreshKbGrabButton();
    }

    private String kbGrabButtonText() {
        if (!kbGrabEnabled) return "Keyboard grab: OFF (tap to enable)";
        if (kbEscaped) return "Released temporarily (tap to grab again)";
        if (!ShellServerClient.isConnected()) return "Keyboard grab: ON (waiting for activate.sh)";
        if (kbGrabCount > 0) return "Keyboard grab: ON (grabbing " + kbGrabCount + ")";
        return "Keyboard grab: ON (no keyboard found)";
    }

    private void refreshKbGrabButton() {
        if (btnKbGrabRef != null) btnKbGrabRef.setText(kbGrabButtonText());
    }

    private void onKbGrabButtonClick() {
        if (kbGrabEnabled && kbEscaped) {
            kbEscaped = false;
        } else {
            kbGrabEnabled = !kbGrabEnabled;
            kbEscaped = false;
            try {
                getSharedPreferences("MynovoCore", MODE_PRIVATE).edit()
                        .putBoolean("kb_grab_enabled", kbGrabEnabled).apply();
            } catch (Exception ignored) {}
        }
        updateKbGrab();
        refreshKbGrabButton();
    }

    // ===== [FPS] Toggle the floating FPS display =====

    private String fpsToggleButtonText() {
        return Lang.tr("Show FPS: ") + (fpsOverlay != null && fpsOverlay.isShowing() ? Lang.tr("ON") : Lang.tr("OFF"));
    }

    private String fakeFpsText() {
        int v = fpsOverlay == null ? 0 : fpsOverlay.getFake();
        return "FPS จำลอง: " + (v == 0 ? "ปิด" : String.valueOf(v));
    }

    private void refreshFpsToggleButton() {
        if (btnFpsToggleRef == null) return;
        btnFpsToggleRef.setText(fpsToggleButtonText());
        styleModeButton(btnFpsToggleRef, fpsOverlay != null && fpsOverlay.isShowing());
    }

    private void onFpsToggleButtonClick() {
        if (fpsOverlay == null) return;
        if (fpsOverlay.isShowing()) {
            stopFpsFeature();
        } else {
            startFpsFeature();
        }
        refreshFpsToggleButton();
    }

    private void startFpsFeature() {
        if (fpsOverlay == null) return;
        fpsOverlay.show();
        if (realFpsMonitor != null) realFpsMonitor.stop();
        realFpsMonitor = new RealFpsMonitor(targetPackage, handler,
                (fps, source) -> { if (fpsOverlay != null) fpsOverlay.updateValue(fps, source); });
        realFpsMonitor.start();
        try {
            getSharedPreferences("MynovoCore", MODE_PRIVATE).edit()
                    .putBoolean("fps_overlay_enabled", true).apply();
        } catch (Exception ignored) {}
    }

    private void stopFpsFeature() {
        if (realFpsMonitor != null) { realFpsMonitor.stop(); realFpsMonitor = null; }
        if (fpsOverlay != null) fpsOverlay.hide();
        try {
            getSharedPreferences("MynovoCore", MODE_PRIVATE).edit()
                    .putBoolean("fps_overlay_enabled", false).apply();
        } catch (Exception ignored) {}
    }

    // ===== [VIP] helpers: true only when the MouseController is really unlocked =====

    private boolean vipOk() {
        return mouseController != null && mouseController.isVipUnlocked();
    }

    private void toastVipOnly() {
        Toast.makeText(this, "ฟีเจอร์นี้ใช้ได้เฉพาะ VIP", Toast.LENGTH_SHORT).show();
    }

    // ===== [RECOIL] Recoil compensation (VIP only) =====

    private void saveRecoil() {
        try {
            getSharedPreferences("MynovoCore", MODE_PRIVATE).edit()
                    .putBoolean("recoil_on", recoilOn)
                    .putInt("recoil_dir", recoilDir)
                    .putInt("recoil_strength", recoilStrength)
                    .putString("recoil_pattern", recoilPatternText)
                    .apply();
        } catch (Exception ignored) {}
    }

    private void refreshRecoilUi() {
        if (btnRecoilToggle == null) return;
        boolean on = recoilOn && vipOk();
        btnRecoilToggle.setText((on ? Lang.tr("Recoil: ON") : Lang.tr("Recoil: OFF"))
                + (vipOk() ? "" : " (VIP)"));
        styleModeButton(btnRecoilToggle, on);
        if (btnRecoilDown != null) styleModeButton(btnRecoilDown, recoilDir == 1);
        if (btnRecoilUp != null) styleModeButton(btnRecoilUp, recoilDir == -1);
    }

    private View createRecoilRow() {
        LinearLayout box = new LinearLayout(ui());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dpToPx(6), dpToPx(6), dpToPx(6), dpToPx(6));

        GradientDrawable boxBg = new GradientDrawable();
        boxBg.setColor(Color.parseColor("#1B1F2D"));
        boxBg.setCornerRadius(dpToPx(10));
        boxBg.setStroke(dpToPx(1), Color.parseColor("#2E3447"));
        box.setBackground(boxBg);
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        boxLp.setMargins(dpToPx(3), dpToPx(3), dpToPx(3), dpToPx(3));
        box.setLayoutParams(boxLp);

        // ON/OFF
        LinearLayout r1 = cloudRow();
        btnRecoilToggle = createSubMenuOption("", "#2E3447", v -> {
            if (!vipOk()) { toastVipOnly(); return; }
            recoilOn = !recoilOn;
            saveRecoil();
            refreshRecoilUi();
            if (!recoilOn) stopRecoil();
        });
        r1.addView(btnRecoilToggle);
        box.addView(r1);

        // Direction
        LinearLayout r2 = cloudRow();
        btnRecoilDown = createSubMenuOption(Lang.tr("ลากลง"), "#2E3447", v -> {
            if (!vipOk()) { toastVipOnly(); return; }
            recoilDir = 1;
            saveRecoil();
            refreshRecoilUi();
        });
        btnRecoilUp = createSubMenuOption(Lang.tr("ลากขึ้น"), "#2E3447", v -> {
            if (!vipOk()) { toastVipOnly(); return; }
            recoilDir = -1;
            saveRecoil();
            refreshRecoilUi();
        });
        r2.addView(btnRecoilDown);
        r2.addView(btnRecoilUp);
        LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        r2Lp.topMargin = dpToPx(6);
        r2.setLayoutParams(r2Lp);
        box.addView(r2);

        // Strength 0-100
        final TextView tv = createSettingsLabel(Lang.tr("ความแรง: ") + recoilStrength);
        box.addView(tv);
        SeekBar bar = new SeekBar(ui());
        bar.setMax(100);
        bar.setProgress(recoilStrength);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (!vipOk()) {
                    if (fromUser) { toastVipOnly(); s.setProgress(recoilStrength); }
                    return;
                }
                recoilStrength = p;
                tv.setText(Lang.tr("ความแรง: ") + p);
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) { if (vipOk()) saveRecoil(); }
        });
        box.addView(bar);

        addRecoilPatternRow(box); // [RECOIL PATTERN]

        refreshRecoilUi();
        return box;
    }

    // [RECOIL PATTERN] "20 40 30 50" -> {20, 40, 30, 50}; anything that is not a digit separates values
    private static int[] parseRecoilPattern(String text) {
        if (text == null) return new int[0];
        int[] tmp = new int[RECOIL_PATTERN_MAX];
        int n = 0;
        for (String part : text.split("[^0-9]+")) {
            if (part.isEmpty() || n >= tmp.length) continue;
            // more than 3 digits is above the limit anyway (also avoids a parse overflow)
            tmp[n++] = part.length() > 3 ? 200 : Math.min(200, Integer.parseInt(part));
        }
        return java.util.Arrays.copyOf(tmp, n);
    }

    private String recoilPatternInfo() {
        int n = recoilPattern.length;
        return n == 0 ? "ว่าง = ใช้แถบความแรง"
                : n + " ค่า (" + (n * RECOIL_STEP_MS) + " ms) หลังจากนั้นใช้ค่าสุดท้าย";
    }

    private void addRecoilPatternRow(LinearLayout box) {
        box.addView(createSettingsLabel("ชุดแรงลาก (0-200) ค่าละ 50 ms คั่นด้วยเว้นวรรค"));

        final EditText et = new EditText(ui());
        et.setText(recoilPatternText);
        et.setHint("20 40 30 50 50 50");
        et.setHintTextColor(Color.parseColor("#5C6280"));
        et.setTextColor(Color.WHITE);
        et.setTextSize(14f);
        et.setMaxLines(4);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        et.setPadding(dpToPx(10), dpToPx(8), dpToPx(10), dpToPx(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#151823"));
        bg.setCornerRadius(dpToPx(8));
        bg.setStroke(dpToPx(1), Color.parseColor("#44496B"));
        et.setBackground(bg);
        box.addView(et, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final TextView info = createSettingsLabel(recoilPatternInfo());
        box.addView(info);

        et.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                if (!vipOk()) return;
                recoilPatternText = s.toString();
                recoilPattern = parseRecoilPattern(recoilPatternText);
                info.setText(recoilPatternInfo());
                saveRecoil();
            }
        });
        et.setOnFocusChangeListener((v, has) -> { if (!has) setSettingsFocusable(false); });
        et.setOnTouchListener((v, ev) -> {
            if (!vipOk()) {
                if (ev.getAction() == MotionEvent.ACTION_DOWN) toastVipOnly();
                return true;
            }
            if (ev.getAction() == MotionEvent.ACTION_DOWN) {
                setSettingsFocusable(true); // let the keyboard type into this field
                et.post(et::requestFocus);
            }
            return false;
        });
    }

    private int recoilLogN = 0;
    private long recoilLastNs = 0;
    private final Runnable recoilTick = new Runnable() {
        @Override public void run() {
            if (!recoilRunning || !recoilOn || destroyed) return;
            if (!vipOk()) { stopRecoil(); return; } // VIP expired / not VIP: stop pulling
            if ((recoilLogN++ % 30) == 0 && mouseController != null) {
                Log.d("RCL", "down2=" + TouchSimulator.isPointerDown(2)
                        + " " + mouseController.dbg());
            }
            long now = System.nanoTime();
            float dtMs = recoilLastNs == 0 ? 8f
                    : Math.min(40f, (now - recoilLastNs) / 1_000_000f);
            recoilLastNs = now;
            int strength = recoilStrength;
            final int[] pattern = recoilPattern; // [RECOIL PATTERN]
            if (pattern.length > 0) {
                long step = (now - recoilStartNs) / (RECOIL_STEP_MS * 1_000_000L);
                strength = pattern[(int) Math.min(step, pattern.length - 1)];
            }
            injectRecoil(0f, recoilDir * strength * 0.0125f * dtMs);
            handler.postDelayed(this, 8);
        }
    };

    private void startRecoil() {
        if (!vipOk() || !recoilOn || recoilRunning || destroyed) return;
        recoilLastNs = 0;
        recoilStartNs = System.nanoTime(); // [RECOIL PATTERN] every new burst starts at the first value
        recoilRunning = true;
        handler.post(recoilTick);
    }

    private void stopRecoil() {
        if (recoilRunning) Log.w("RCL", "stopRecoil", new Throwable());
        recoilRunning = false;
        handler.removeCallbacks(recoilTick);
    }

    // Sends a relative view movement into MouseController (the virtual finger of the view mode)
    private void injectRecoil(float dx, float dy) {
        if (mouseController == null) return;
        try {
            mouseController.injectMove(dx, dy);
        } catch (Throwable ignored) {}
    }

    // ===================== [REC] Screen recording + instant replay =====================
    // Uses ScreenRecorder.java + CaptureConsentActivity.java. None of this touches the DeX code path.
    private ScreenRecorder recorder;
    private Runnable pendingCaptureAction;
    private boolean recProjectionGranted = false;
    private volatile int recKeyId = -1;      // hotkey: start / stop recording
    private volatile int fireRapidKeyId = -1; // ปุ่มแตะรัวที่เลือกเอง (-1 = คลิกซ้าย)
    private Button btnFireRapidKey;
    private volatile int holdCursorKeyId = -1; // [HOLD CURSOR] hold = show cursor, release = back to view
    private Button btnHoldCursorKey = null;
    private volatile int replayKeyId = -1;   // hotkey: save the last N seconds
    private int replaySecsPref = 30;
    // [REPLAY TEST] false = normal recording is switched off, only instant replay works
    private static final boolean NORMAL_REC_ON = true;
    private boolean recNormalPage = false;   // true = normal-recording settings window
    private int hkWait = 0;                  // 1 = waiting for the record hotkey, 2 = for the save-clip hotkey
    private Runnable cancelHkWaitRunnable = null;
    private Button btnRecToggle, btnReplayToggle, btnReplaySave, btnRecKey, btnReplayKey;
    private final Button[] btnReplaySecs = new Button[3];
    private static final int[] REPLAY_SECS = {15, 30, 60};

    private ScreenRecorder rec() {
        if (recorder == null) {
            recorder = new ScreenRecorder(getApplicationContext());
            recorder.setReplaySeconds(replaySecsPref);
            RecQuality.apply(getApplicationContext(), recorder, false);
            recorder.setListener(new ScreenRecorder.Listener() {
                @Override public void onStateChanged() { refreshRecUi(); }
                @Override public void onSaved(String fileName) {
                    Toast.makeText(FloatingService.this,
                            Lang.tr("Saved: Movies/BlueMouse/") + fileName, Toast.LENGTH_LONG).show();
                }
                @Override public void onError(String message) {
                    Toast.makeText(FloatingService.this, message, Toast.LENGTH_LONG).show();
                }
            });
        }
        return recorder;
    }

    // Run `action` once we hold a MediaProjection (asks the user through CaptureConsentActivity if we do not)
    private void withCapture(Runnable action) {
        if (destroyed) return;
        if (rec().hasProjection()) { action.run(); return; }
        pendingCaptureAction = action;
        recConsentAsked = true;
        if (REC_DEBUG && action != null) {
            Toast.makeText(this, "[debug] ขอสิทธิ์จับจอใหม่ (เกมจะโดนดันออกชั่วคราว)", Toast.LENGTH_SHORT).show();
        }
        pickerOpen = true; // the monitor must not think the game was closed while the system dialog is open
        // set the appop first (off the main thread), then open the consent activity: it now returns by itself on most phones
        new Thread(() -> {
            allowProjectionSync();
            handler.post(() -> { if (!destroyed) launchCaptureConsent(); });
        }, "CaptureAllow").start();
    }

    private void launchCaptureConsent() {
        try {
            Intent i = new Intent(this, CaptureConsentActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            startActivity(i);
            handler.postDelayed(() -> pickerOpen = false, 60000); // anti-stuck
        } catch (Exception e) {
            pickerOpen = false;
            pendingCaptureAction = null;
            Toast.makeText(this, Lang.tr("Cannot open the screen capture dialog"), Toast.LENGTH_LONG).show();
        }
    }

    // Called by CaptureConsentActivity with the result of the system dialog
    // [GAME PAUSE FIX 2] The capture-consent screen covers the game, the game pauses and (on some phones) does not resume
    // by itself when that screen closes: the person had to leave and re-enter the game. After the consent screen
    // is gone we bring the game task back to the front exactly like tapping its icon (no restart), on its own display.
    private void bringGameBack() {
        final String pkg = targetPackage;
        if (pkg == null || pkg.isEmpty() || destroyed) return;
        final int disp = gameDisplayId > 0 ? gameDisplayId : 0;
        new Thread(() -> {
            try {
                try { Thread.sleep(350); } catch (InterruptedException ignored) {}
                if (destroyed) return;
                String comp = null;
                String out = runShizukuShell("cmd package resolve-activity --brief -c android.intent.category.LAUNCHER " + pkg);
                if (out != null) {
                    for (String line : out.split("\n")) {
                        String t = line.trim();
                        if (t.startsWith(pkg + "/")) comp = t;
                    }
                }
                if (comp != null) {
                    runShizukuShell("am start --display " + disp + " --activity-no-animation -n " + comp);
                } else {
                    runShizukuShell("monkey -p " + pkg + " -c android.intent.category.LAUNCHER 1");
                }
            } catch (Throwable t) {
                Log.w("REC", "bringGameBack failed: " + t);
            }
        }, "BringGameBack").start();
    }

    public void onCaptureResult(final int resultCode, final Intent data) {
        handler.post(() -> {
            pickerOpen = false;
            bringGameBack(); // [GAME PAUSE FIX 2]
            final Runnable action = pendingCaptureAction;
            pendingCaptureAction = null;
            if (destroyed) return;
            if (resultCode != android.app.Activity.RESULT_OK || data == null) {
                Toast.makeText(this, Lang.tr("Screen capture was not allowed"), Toast.LENGTH_SHORT).show();
                refreshRecUi();
                return;
            }
            try {
                // Android 14+: the service must run with the mediaProjection type AFTER the user accepted
                // and BEFORE getMediaProjection() is called
                recProjectionGranted = true;
                startForegroundServiceForAndroid16();

                android.media.projection.MediaProjectionManager mpm =
                        (android.media.projection.MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
                android.media.projection.MediaProjection p = mpm.getMediaProjection(resultCode, data);
                if (p == null) throw new IllegalStateException("projection == null");

                // MediaProjection always captures the default (phone) display
                android.hardware.display.DisplayManager dmg =
                        (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
                android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
                dmg.getDisplay(android.view.Display.DEFAULT_DISPLAY).getRealMetrics(dm);
                rec().attachProjection(p, dm.widthPixels, dm.heightPixels, dm.densityDpi);

                if (action != null) action.run();
            } catch (Throwable t) {
                Log.e("REC", "capture setup failed", t);
                Toast.makeText(this, Lang.tr("Cannot start screen capture: ") + t.getMessage(),
                        Toast.LENGTH_LONG).show();
            }
        });
    }

    private volatile boolean recStopping = false;
    // [REC DEBUG] shows small toasts so a screen recording tells us what happened at the moment recording starts.
    // Set to false when the "game stops at start of recording" problem is solved.
    private static final boolean REC_DEBUG = false;
    private volatile boolean recConsentAsked = false;

    private void toggleRecording() {
        if (destroyed || recStopping || !NORMAL_REC_ON) return;
        final ScreenRecorder r = rec();
        if (r.isRecording()) {
            // stopping closes the encoder + the mp4 file: do it off the main thread so the overlay/keys never freeze,
            // and turn Instant replay off too so the screen capture really ends
            recStopping = true;
            Toast.makeText(this, Lang.tr("Stopping recording..."), Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                try {
                    r.stopRecording();
                } catch (Throwable t) {
                    Log.e("REC", "stop failed", t);
                } finally {
                    recStopping = false;
                }
            }, "RecStop").start();
            return;
        }
        // [GAME PAUSE FIX] starting the encoder / virtual display / audio takes a few hundred ms. It used to run on the
        // main thread of this service, which also handles every key and mouse event, so input froze while it ran.
        // Now it runs on its own thread and only the banner is shown on the main thread.
        withCapture(() -> new Thread(() -> {
            final boolean asked = recConsentAsked;
            recConsentAsked = false;
            final long t0 = android.os.SystemClock.uptimeMillis();
            RecQuality.apply(getApplicationContext(), rec(), true); // used only if the encoder is not running yet
            final boolean ok = rec().startRecording();

            final long took = android.os.SystemClock.uptimeMillis() - t0;
            handler.post(() -> {
                if (destroyed) return;
                if (ok) RecordBanner.show(FloatingService.this); // slide-in "Bluemousepro" banner
                if (REC_DEBUG) {
                    Toast.makeText(FloatingService.this, "[debug] เริ่มอัดใช้ " + took + " ms | "
                            + (asked ? "ขอสิทธิ์ใหม่" : "ใช้สิทธิ์เดิม"), Toast.LENGTH_LONG).show();
                }
            });
        }, "RecStart").start());
    }

    private void toggleReplay() {
        if (destroyed) return;
        if (rec().isReplayOn()) { rec().setReplayEnabled(false); return; }
        withCapture(() -> new Thread(() -> {
            RecQuality.apply(getApplicationContext(), rec(), false);
            rec().setReplayEnabled(true);
        }, "ReplayStart").start());
    }

    private void saveReplayNow() {
        if (destroyed) return;
        if (!rec().isReplayOn()) {
            Toast.makeText(this, Lang.tr("Turn Instant replay ON first"), Toast.LENGTH_SHORT).show();
            return;
        }
        rec().saveReplay();
        Toast.makeText(this, Lang.tr("Saving the last clip..."), Toast.LENGTH_SHORT).show();
    }

    private void setReplaySecs(int s) {
        replaySecsPref = s;
        if (recorder != null) recorder.setReplaySeconds(s);
        try {
            getSharedPreferences("MynovoCore", MODE_PRIVATE).edit().putInt("replay_seconds", s).apply();
        } catch (Exception ignored) {}
        refreshRecUi();
    }

    private String hkText(int which) {
        String name = which == 1 ? Lang.tr("Record key: ") : Lang.tr("Save clip key: ");
        if (hkWait == which) return name + "...";
        int id = which == 1 ? recKeyId : replayKeyId;
        return name + (id == -1 ? "-" : labelOfId(id));
    }

    private void refreshRecUi() {
        boolean isRec = recorder != null && recorder.isRecording();
        boolean isRep = recorder != null && recorder.isReplayOn();
        if (btnRecToggle != null) {
            btnRecToggle.setText(isRec ? Lang.tr("Stop recording") : Lang.tr("Start recording"));
            styleModeButton(btnRecToggle, isRec);
        }
        if (btnReplayToggle != null) {
            btnReplayToggle.setText(isRep ? Lang.tr("Instant replay: ON") : Lang.tr("Instant replay: OFF"));
            styleModeButton(btnReplayToggle, isRep);
        }
        if (btnReplaySave != null) btnReplaySave.setAlpha(isRep ? 1f : 0.4f);
        for (int i = 0; i < 3; i++) {
            if (btnReplaySecs[i] != null) styleModeButton(btnReplaySecs[i], REPLAY_SECS[i] == replaySecsPref);
        }
        if (btnRecKey != null) btnRecKey.setText(hkText(1));
        if (btnReplayKey != null) btnReplayKey.setText(hkText(2));
        refreshReplayBar();
    }

    // ===== [REC] Bottom bar with the instant-replay button =====
    // Images (res/drawable): bar_bottom.png = the bar, btn_replay_15 / btn_replay_30 / btn_replay_60 .png = the icon
    // for each clip length. Tap the icon: replay OFF -> turns it ON, replay ON -> saves the last clip.
    private View replayBarView;
    private boolean replayBarOpen = false; // hidden until the gear button (btn_gear2) is tapped
    private ImageView replayBarBtn;
    private WindowManager replayBarWm;

    private void ensureReplayBar() {
        if (destroyed || !overlayBuilt || windowManager == null) return;
        if (replayBarView != null && replayBarWm != windowManager) removeReplayBar(); // overlay moved to another display
        if (replayBarView == null) createReplayBar();
    }

    private void removeReplayBar() {
        try {
            if (replayBarView != null && replayBarView.getParent() != null && replayBarWm != null) {
                replayBarWm.removeView(replayBarView);
            }
        } catch (Exception ignored) {}
        replayBarView = null;
        replayBarBtn = null;
        replayBarWm = null;
    }

    private void createReplayBar() {
        try {
            final int barW = Math.round(maxScreenWidth * 0.24f); // [BAR SMALLER] was 0.32
            final int barH = Math.round(barW * 263f / 1024f);   // same ratio as bar_bottom.png

            FrameLayout bar = new FrameLayout(ui());
            bar.setBackground(windowBg()); // same background as the top menu

            ImageView btn = new ImageView(ui());
            btn.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int iconSize = Math.round(barH * 0.86f);
            FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(iconSize, iconSize);
            ilp.gravity = Gravity.CENTER;
            ilp.rightMargin = Math.round(iconSize * 0.55f);
            btn.setLayoutParams(ilp);
            btn.setClickable(true);
            btn.setOnClickListener(v -> onReplayBarClick());
            bar.addView(btn);

            // crosshair icon to the right of the camera (image: res/drawable/btn_aim.png), opens crosshair settings
            int aimRes = getDrawableId("btn_aim", 0);
            if (aimRes != 0) {
                ImageView aim = new ImageView(ui());
                aim.setScaleType(ImageView.ScaleType.FIT_CENTER);
                aim.setImageResource(aimRes);
                FrameLayout.LayoutParams alp = new FrameLayout.LayoutParams(iconSize, iconSize);
                alp.gravity = Gravity.CENTER;
                alp.leftMargin = Math.round(iconSize * 0.55f);
                aim.setLayoutParams(alp);
                aim.setClickable(true);
                aim.setContentDescription("เป้ากลางจอ");
                aim.setOnClickListener(v -> openCrosshairSettings()); // [AIM]
                bar.addView(aim);
            }

            // [REST] ปุ่มตั้งค่าพักหน้าจอ ทางซ้ายของกล้อง (res/drawable/btn_rest.png)
            ImageView restBtn = new ImageView(ui());
            restBtn.setScaleType(ImageView.ScaleType.FIT_CENTER);
            restBtn.setImageResource(getDrawableId("btn_rest", android.R.drawable.ic_lock_power_off));
            restBtn.setContentDescription("พักหน้าจอ");
            FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(iconSize, iconSize);
            rlp.gravity = Gravity.CENTER;
            rlp.rightMargin = Math.round(iconSize * 1.65f);
            restBtn.setLayoutParams(rlp);
            restBtn.setOnClickListener(v -> openRestSettings());
            bar.addView(restBtn);

            // [CURSOR WINDOW] cursor picker button (res/drawable/btn_cursor.png)
            ImageView cursorBtn = new ImageView(ui());
            cursorBtn.setScaleType(ImageView.ScaleType.FIT_CENTER);
            byte[] cursorIcon = android.util.Base64.decode(BTN_CURSOR_PNG, android.util.Base64.DEFAULT);
            cursorBtn.setImageBitmap(android.graphics.BitmapFactory.decodeByteArray(cursorIcon, 0, cursorIcon.length));
            cursorBtn.setContentDescription("เคอร์เซอร์เมาส์");
            FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(iconSize, iconSize);
            clp.gravity = Gravity.CENTER;
            clp.leftMargin = Math.round(iconSize * 1.65f);
            cursorBtn.setLayoutParams(clp);
            final int cursorPad = Math.round(iconSize * 0.21f); // PNG has no margin: match the other icons
            cursorBtn.setPadding(cursorPad, cursorPad, cursorPad, cursorPad);
            cursorBtn.setOnClickListener(v -> openCursorSettings());
            bar.addView(cursorBtn);

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    barW, barH, overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.x = 0;
            lp.y = -Math.round(barH * 0.15f); // negative = pushed a bit further down
            lp.alpha = 1.0f;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            }

            windowManager.addView(bar, lp);
            replayBarView = bar;
            replayBarBtn = btn;
            replayBarWm = windowManager;
            refreshReplayBar();
            syncButtonsVisibility();
            bringCursorToFront(); // the virtual mouse pointer must stay above the bar
        } catch (Throwable t) {
            Log.e("REC", "createReplayBar failed", t);
            replayBarView = null;
            replayBarBtn = null;
            replayBarWm = null;
        }
    }

    private void refreshReplayBar() {
        if (replayBarBtn == null) return;
        try {
            boolean on = recorder != null && recorder.isReplayOn();
            int res = getDrawableId("btn_replay_" + replaySecsPref, getDrawableId("btn_replay_30", 0));
            if (res != 0) {
                replayBarBtn.setBackground(null);
                replayBarBtn.setImageResource(res);
            } else {
                replayBarBtn.setBackground(makeButtonBg());
            }
            replayBarBtn.setAlpha(1f); // dim = instant replay is OFF
        } catch (Throwable ignored) {}
    }

    private void onReplayBarClick() {
        recNormalPage = false;
        openRecWindow();
    }

    private void onReplayBarClickOld() {
        if (destroyed || isEditModeActive()) return;
        if (rec().isReplayOn()) saveReplayNow();
        else toggleReplay();
    }

    private void startHkWait(int which) {
        if (isWaitingForKey) cancelKeyWait();
        if (isWaitingToggleKey) cancelToggleKeyWait();
        if (dpadWaitSlot >= 0) cancelDpadWait();
        hkWait = which;
        refreshRecUi();
        refreshHoldCursorKeyUi();
        syncKeyListening(); // [GAME PAUSE FIX] take window focus only while waiting for a key press
        if (cancelHkWaitRunnable != null) handler.removeCallbacks(cancelHkWaitRunnable);
        cancelHkWaitRunnable = this::cancelHkWait;
        handler.postDelayed(cancelHkWaitRunnable, 10000);
        Toast.makeText(this, Lang.tr("Press a key... (BACK = cancel)"), Toast.LENGTH_SHORT).show();
    }

    private void cancelHkWait() {
        if (cancelHkWaitRunnable != null) handler.removeCallbacks(cancelHkWaitRunnable);
        cancelHkWaitRunnable = null;
        hkWait = 0;
        refreshRecUi();
        refreshHoldCursorKeyUi();
        syncKeyListening();
    }

    private void refreshFireRapidKeyUi() {
        if (btnFireRapidKey == null) return;
        String key = hkWait == 4 ? "..." : (fireRapidKeyId == -1 ? "MS_L" : labelOfId(fireRapidKeyId));
        btnFireRapidKey.setText("ปุ่มแตะรัว: " + key);
    }

    private void saveFireRapidKey(int id) {
        View fire = findFireButton();
        if (fire != null) rapidStop(fire);
        fireRapidKeyId = id;
        getSharedPreferences("MynovoCore", MODE_PRIVATE).edit().putInt("fire_rapid_key", id).apply();
    }

    private void refreshHoldCursorKeyUi() {
        refreshFireRapidKeyUi();
        if (btnHoldCursorKey == null) return;
        String key = hkWait == 3 ? "..." : (holdCursorKeyId == -1 ? "-" : labelOfId(holdCursorKeyId));
        btnHoldCursorKey.setText(Lang.tr("คีย์ปลดเมาส์ (กดค้าง): ") + key);
    }

    private void saveHoldCursorKey() {
        try {
            getSharedPreferences("MynovoCore", MODE_PRIVATE).edit()
                    .putInt("hold_cursor_key", holdCursorKeyId).apply();
        } catch (Exception ignored) {}
    }

    private void assignHkKey(KeyEvent e) {
        final int which = hkWait;
        if (which == 0) return;
        if (e.getKeyCode() == KeyEvent.KEYCODE_UNKNOWN && e.getScanCode() == 0) { cancelHkWait(); return; }
        if (dpadKeyOf(e) != -1) {
            Toast.makeText(this, Lang.tr("This key is used by the D-Pad (walk buttons)"), Toast.LENGTH_SHORT).show();
            cancelHkWait();
            return;
        }
        if (toggleBtnsKeyId != -1 && keyMatches(toggleBtnsKeyId, e)) {
            Toast.makeText(this, Lang.tr("This key is already the show/hide buttons hotkey"), Toast.LENGTH_SHORT).show();
            cancelHkWait();
            return;
        }
        if (which != 3 && holdCursorKeyId != -1 && keyMatches(holdCursorKeyId, e)) {
            Toast.makeText(this, Lang.tr("This key is used to unlock the mouse"), Toast.LENGTH_SHORT).show();
            cancelHkWait();
            return;
        }
        if ((which == 3 || which == 4) && ((recKeyId != -1 && keyMatches(recKeyId, e))
                || (replayKeyId != -1 && keyMatches(replayKeyId, e)))) {
            Toast.makeText(this, Lang.tr("This key is used by a recording hotkey"), Toast.LENGTH_SHORT).show();
            cancelHkWait();
            return;
        }
        int other = which == 1 ? replayKeyId : which == 2 ? recKeyId : -1;
        if (other != -1 && keyMatches(other, e)) {
            Toast.makeText(this, Lang.tr("This key is used by a recording hotkey"), Toast.LENGTH_SHORT).show();
            cancelHkWait();
            return;
        }
        for (Integer v : buttonKeyMap.values()) {
            if (v != null && keyMatches(v, e)) {
                Toast.makeText(this, Lang.tr("This key is already used by another button"), Toast.LENGTH_SHORT).show();
                cancelHkWait();
                return;
            }
        }
        int id = makeKeyId(e.getKeyCode(), e.getScanCode());
        if (which == 4) saveFireRapidKey(id);
        else if (which == 3) { holdCursorKeyId = id; saveHoldCursorKey(); }
        else {
            if (which == 1) recKeyId = id; else replayKeyId = id;
            saveRecKeys();
        }
        cancelHkWait();
    }

    private void saveRecKeys() {
        try {
            getSharedPreferences("MynovoCore", MODE_PRIVATE).edit()
                    .putInt("rec_key", recKeyId)
                    .putInt("replay_key", replayKeyId)
                    .apply();
        } catch (Exception ignored) {}
    }

    private View createRecRow() {
        LinearLayout box = new LinearLayout(ui());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dpToPx(6), dpToPx(6), dpToPx(6), dpToPx(6));
        GradientDrawable boxBg = new GradientDrawable();
        boxBg.setColor(Color.parseColor("#1B1F2D"));
        boxBg.setCornerRadius(dpToPx(10));
        boxBg.setStroke(dpToPx(1), Color.parseColor("#2E3447"));
        box.setBackground(boxBg);
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        boxLp.setMargins(dpToPx(3), dpToPx(12), dpToPx(3), dpToPx(3));
        box.setLayoutParams(boxLp);

        // menu for normal recording: always at the very top
        LinearLayout r1 = cloudRow();
        r1.addView(createSubMenuOption("ตั้งค่าอัดคลิปปกติ", "#2E3447", v -> showRecPage(true)));
        box.addView(r1);

        LinearLayout r2 = cloudRow();
        LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        r2Lp.topMargin = dpToPx(6);
        r2.setLayoutParams(r2Lp);
        btnReplayToggle = createSubMenuOption("", "#2E3447", v -> toggleReplay());
        btnReplaySave = createSubMenuOption(Lang.tr("Save last clip"), "#2E3447", v -> saveReplayNow());
        r2.addView(btnReplayToggle);
        r2.addView(btnReplaySave);
        box.addView(r2);

        box.addView(createSettingsLabel(Lang.tr("Replay length (seconds)")));
        LinearLayout r3 = cloudRow();
        for (int i = 0; i < 3; i++) {
            final int s = REPLAY_SECS[i];
            btnReplaySecs[i] = createSubMenuOption(String.valueOf(s), "#2E3447", v -> setReplaySecs(s));
            r3.addView(btnReplaySecs[i]);
        }
        box.addView(r3);

        box.addView(createSettingsLabel(Lang.tr("Recording quality")));
        box.addView(RecQuality.view(ui(), rec(), false));

        box.addView(createSettingsLabel(Lang.tr("Recording hotkeys")));
        LinearLayout r4 = cloudRow();
        btnReplayKey = createSubMenuOption("", "#2E3447", v -> startHkWait(2));
        btnReplayKey.setTextSize(12f);
        r4.addView(btnReplayKey);
        box.addView(r4);

        LinearLayout r5 = cloudRow();
        LinearLayout.LayoutParams r5Lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        r5Lp.topMargin = dpToPx(6);
        r5.setLayoutParams(r5Lp);
        r5.addView(createSubMenuOption(Lang.tr("Clear hotkeys"), "#FF5555", v -> {
            cancelHkWait();
            replayKeyId = -1;
            saveRecKeys();
            refreshRecUi();
        }));
        box.addView(r5);

        refreshRecUi();
        return box;
    }

    // second window: normal recording = quality + start/stop hotkey only
    private View createNormalRecRow() {
        LinearLayout box = new LinearLayout(ui());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dpToPx(6), dpToPx(12), dpToPx(6), dpToPx(6));
        box.addView(createSettingsLabel(Lang.tr("Recording quality")));
        box.addView(RecQuality.view(ui(), rec(), true));
        box.addView(createSettingsLabel(Lang.tr("Recording hotkeys")));
        LinearLayout r1 = cloudRow();
        btnRecKey = createSubMenuOption("", "#2E3447", v -> startHkWait(1));
        btnRecKey.setTextSize(12f);
        r1.addView(btnRecKey);
        box.addView(r1);
        LinearLayout r2 = cloudRow();
        r2.addView(createSubMenuOption(Lang.tr("Clear hotkeys"), "#FF5555", v -> {
            cancelHkWait();
            recKeyId = -1;
            saveRecKeys();
            refreshRecUi();
        }));
        box.addView(r2);
        refreshRecUi();
        return box;
    }

    private void showRecPage(boolean normal) {
        handler.post(() -> {
            final View old = recView;
            recView = null; // keep the old page on screen while the new one draws
            closeRecWindow();
            recNormalPage = normal;
            openRecWindow();
            handler.postDelayed(() -> removeViewSafely(old), 80);
        });
    }

    // ===== [Z-ORDER] menu / settings windows must float ABOVE the mapping buttons =====
    // WindowManager stacks windows in the order they were added. The permanent windows (menu, system settings,
    // cloud...) are added once at startup, so every mapping button added later ends up on top of them.
    // Whenever the set of open windows changes (or a button is added) we re-add the open ones, back to front.
    private int lastRaiseMask = 0, lastRaiseCount = 0;
    private boolean raisePosted = false;
    private int buttonGen = 0; // [NO-BLINK] +1 every time a button window is added
    private final java.util.WeakHashMap<View, Integer> raisedGen = new java.util.WeakHashMap<>();

    private boolean winOpen(View v) {
        return v != null && v.getParent() != null && v.getVisibility() == View.VISIBLE;
    }

    private void raiseWindowsAboveButtons() {
        if (destroyed || batchLoading || windowManager == null) return;
        final View[] order = {
                menuView, addMenuView, iconSettingsView, cloudView,
                restSetView, crosshairSetView, cursorSetView, gifChooseView, buttonSettingsView, recView, ratioPageView };
        int sig = 0, bit = 1;
        for (View v : order) { if (winOpen(v)) sig |= bit; bit <<= 1; }
        // [LAG FIX] raise only when a window was newly opened or a button was added (removing never covers a window)
        final int count = mappingButtons.size();
        final boolean need = sig != 0 && ((sig & ~lastRaiseMask) != 0 || count > lastRaiseCount);
        final int opened = sig & ~lastRaiseMask;
        final boolean buttonAdded = sig != 0 && count > lastRaiseCount;
        lastRaiseMask = sig;
        lastRaiseCount = count;
        if (!need) return;
        // [NO-BLINK MENU] a window that was just opened has not drawn its first frame yet, so re-attach it
        // right now. Doing it later (posted) removed an already visible window and made it blink.
        if (opened != 0 && !buttonAdded) {
            int b = 1;
            for (View v : order) {
                boolean permanent = v == menuView || v == iconSettingsView || v == cloudView;
                Integer g = raisedGen.get(v);
                // other windows were just added, so they are already on top
                if ((opened & b) != 0 && permanent && (g == null || g != buttonGen)) reattachWindow(v, true);
                b <<= 1;
            }
            bringCursorToFront();
            return;
        }
        if (raisePosted) return;
        raisePosted = true;
        handler.post(() -> {
            raisePosted = false;
            if (destroyed || windowManager == null) return;
            for (View v : order) {
                if (winOpen(v)) reattachWindow(v, false);
            }
            bringCursorToFront();
        });
    }

    private void reattachWindow(View v, boolean immediate) {
        android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (!(lp instanceof WindowManager.LayoutParams)) return;
        try {
            if (immediate) windowManager.removeViewImmediate(v);
            else windowManager.removeView(v);
            windowManager.addView(v, (WindowManager.LayoutParams) lp);
            raisedGen.put(v, buttonGen);
        } catch (Exception e) {
            Log.w("OVERLAY", "raise window failed: " + e);
        }
    }

    private void updateEditModeUI() {
        if (destroyed) return;
        raiseWindowsAboveButtons(); // [Z-ORDER]
        boolean editMode = isEditModeActive();

        if (editMode) { stopAllRapidTaps(); releaseAllTapHolds(); stopRecoil(); }

        if (editModeBackgroundView != null) {
            int wantBgVis = editMode ? View.VISIBLE : View.GONE;
            if (editModeBackgroundView.getVisibility() != wantBgVis) {
                editModeBackgroundView.setVisibility(wantBgVis);
            }
        }
        // [fix buttons not tappable] alpha 0 + not touchable when not editing
        setEditBgActive(editMode);

        setListeningForKey(editMode && waitingForAnyKey()); // [GAME PAUSE FIX]
        if (!editMode && hiddenNewButton != null) cancelKeyWait(); // [1-TAP ADD]

        for (View container : mappingButtons) {
            if (container == null) continue;
            container.setAlpha((revealPending || !isTargetInForeground) ? 0f : (editMode ? 1.0f : ("DPAD".equals(container.getTag()) ? 0f : globalBtnAlpha)));

            if ("MOUSE_LOCK".equals(String.valueOf(container.getTag()))) {
                TextView mtv = buttonTextViewMap.get(container);
                int circleRes = getDrawableId("ic_circle", 0);
                int eyeRes = getDrawableId("btn_fps_eye", 0);
                if (mtv != null) {
                    if (editMode) {
                        if (circleRes != 0) mtv.setBackgroundResource(circleRes);
                        else mtv.setBackground(makeButtonBg());
                        if (!(isWaitingForKey && pendingMappingButton == container)) {
                            restoreLabel(container);
                        }
                    } else if (eyeRes != 0) {
                        mtv.setBackgroundResource(eyeRes);
                        mtv.setText("");
                    }
                }
            }

            if ("HIDE_MOUSE".equals(String.valueOf(container.getTag()))) {
                TextView htv = buttonTextViewMap.get(container);
                if (htv != null) {
                    if (editMode) {
                        if (!(isWaitingForKey && pendingMappingButton == container)) {
                            restoreLabel(container);
                        }
                    } else {
                        htv.setText("");
                    }
                }
            }

            View closeBtn = container.findViewWithTag("BTN_CLOSE");
            int wantVis = editMode ? View.VISIBLE : View.GONE;
            if (closeBtn != null && closeBtn.getVisibility() != wantVis) {
                closeBtn.setVisibility(wantVis);
            }

            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) container.getLayoutParams();
            if (lp == null) continue;

            boolean touchableNow = (lp.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0;
            if (touchableNow == editMode) continue;

            if (editMode) lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            else lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try {
                windowManager.updateViewLayout(container, lp);
            } catch (Exception ignored) {}
        }

        applyButtonsHiddenState();
        syncEditXyPad(); // [EDIT XY PAD]
        syncMenuBar(); // [BAR HIDE]
    }

    private void setTypingMode(boolean typing) {
        if (destroyed || mouseController == null || isTypingMode == typing) return;
        if (typing) {
            if (isWaitingForKey) cancelKeyWait();
            stopRecoil();
            if (dPadController != null) dPadController.release();
            stopAllRapidTaps();
            releaseAllTapHolds();
            TouchSimulator.releaseTouch();
            mouseLeftToken = 0;
            closeSubWindows();
            if (menuView != null) menuView.setVisibility(View.GONE);
            isMenuShown = false;
            if (floatingView != null) floatingView.setVisibility(View.VISIBLE);
            updateEditModeUI();
            isTypingMode = true;
            mouseController.setTypingMode(true);
            isMouseMode = false;
            if (floatingView instanceof ImageView) {
                ((ImageView) floatingView).setColorFilter(
                        Color.parseColor("#9950FA7B"), PorterDuff.Mode.SRC_ATOP);
            }
            Toast.makeText(this, Lang.tr("Typing mode: tap the icon to go back"), Toast.LENGTH_SHORT).show();
            updateKbGrab(); // [KB] typing mode = release the keyboard to the system
        } else {
            isTypingMode = false;
            mouseController.setTypingMode(false);
            isMouseMode = mouseController.isMouseActive();
            if (floatingView instanceof ImageView) ((ImageView) floatingView).clearColorFilter();
            updateKbGrab(); // [KB]
        }
    }

    // [logo fix] re-attach the floating logo on top of the window stack
    // [LOGO FIX] skipped while the finger is on the logo (dragging); also re-shows it if it should be visible
    // [BLINK FIX] throttle for raising the logo from applyForegroundChange()
    private long lastLogoRaiseAt = 0;
    private static final long LOGO_RAISE_MIN_GAP_MS = 30000;

    // [NO-BLINK] The logo is no longer removed and re-added on every call (that made it blink and, on Free Fire,
    // eventually disappear). If it is already attached we only make sure it is visible; it is added again ONLY
    // when it is really detached, and a failed addView is retried a few times instead of being given up on.
    private int logoAddRetry = 0;
    private static final boolean LOGO_HALF_HIDDEN = true;
    private void bringLogoToFront() {
        if (destroyed || floatingView == null || floatingParams == null || windowManager == null) return;
        if (logoTouching) return;
        try {
            if (floatingView.getParent() == null) {
                addLogoView();
                logoAddRetry = 0;
                bringCursorToFront();
            }
        } catch (Exception e) {
            Log.w("OVERLAY", "bringLogoToFront addView failed: " + e);
            dbg("re-add failed: " + e.getClass().getSimpleName());
            if (logoAddRetry < 6 && handler != null) {
                logoAddRetry++;
                handler.postDelayed(this::bringLogoToFront, 700);
            }
        }
        try {
            if (!isEditModeActive() && !logoHiddenByUser && floatingView.getVisibility() != View.VISIBLE) {
                floatingView.setVisibility(View.VISIBLE);
            }
        } catch (Exception ignored) {}
    }

    // [A11Y LOGO] Some games hide normal overlay windows while they have focus. Windows of type
    // TYPE_ACCESSIBILITY_OVERLAY (added through the accessibility service this app already enables) are not hidden that way.
    // The logo is attached through KeyBlockService when it is available (phone screen only) and falls back to the normal
    // overlay otherwise. Only addView needs the matching WindowManager; update/remove work with any WindowManager.
    private boolean logoOnA11y = false;
    private boolean logoMigrationTried = false;

    private android.accessibilityservice.AccessibilityService findA11yService() {
        return KeyBlockService.instance;
    }

    // [DEBUG TOAST] Shows what the logo code is doing as an on-screen toast (toasts are still visible over Free Fire),
    // so it can be diagnosed without adb. Set LOGO_DEBUG = false to switch it off.
    private static final boolean LOGO_DEBUG = false;
    private int logoAddCount = 0;

    // [LOGO] debug toasts removed: nothing is shown on screen any more
    private void dbg(final String m) {
        if (!LOGO_DEBUG) return;
        Log.i("LOGO", m);
    }

    // Attaches the logo: accessibility overlay first, normal overlay as the fallback. Throws if both fail.
    private void addLogoView() throws Exception {
        logoAddCount++;
        final int n = logoAddCount;
        String why = "";
        if (!onExternalDisplay() && Build.VERSION.SDK_INT >= 22) {
            android.accessibilityservice.AccessibilityService svc = findA11yService();
            if (svc != null) {
                try {
                    WindowManager awm = (WindowManager) svc.getSystemService(WINDOW_SERVICE);
                    floatingParams.type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
                    awm.addView(floatingView, floatingParams);
                    logoOnA11y = true;
                    dbg("add #" + n + " = A11Y overlay OK");
                    return;
                } catch (Throwable t) {
                    why = "A11Y failed: " + t.getClass().getSimpleName();
                    Log.w("LOGO", "accessibility overlay failed, using normal overlay: " + t);
                }
            } else {
                why = "A11Y service not connected";
            }
        } else {
            why = onExternalDisplay() ? "external display" : "sdk<22";
        }
        floatingParams.type = overlayType();
        logoOnA11y = false;
        windowManager.addView(floatingView, floatingParams);
        dbg("add #" + n + " = normal overlay (" + why + ")");
    }

    // [DIAG] Logs the logo window state (tag LOGO) only when it changes. If the log says shown=true / attached=true
    // while nothing is visible on screen, the system or the game is hiding the window, not this app.
    private String lastLogoState = "";
    private void logLogoState() {
        try {
            View v = floatingView;
            int[] loc = new int[2];
            if (v != null) v.getLocationOnScreen(loc);
            String st = "attached=" + (v != null && v.getParent() != null)
                    + " shown=" + (v != null && v.isShown())
                    + " vis=" + (v == null ? -1 : v.getVisibility())
                    + " alpha=" + (v == null ? -1 : v.getAlpha())
                    + " winVis=" + (v == null ? -1 : v.getWindowVisibility())
                    + " size=" + (v == null ? 0 : v.getWidth()) + "x" + (v == null ? 0 : v.getHeight())
                    + " pos=" + loc[0] + "," + loc[1]
                    + " fg=" + isTargetInForeground
                    + " hiddenByUser=" + logoHiddenByUser
                    + " edit=" + isEditModeActive()
                    + " display=" + (targetDisplay == null ? -1 : targetDisplay.getDisplayId());
            if (!st.equals(lastLogoState)) {
                lastLogoState = st;
                Log.i("LOGO", st);
                dbg("state shown=" + (v != null && v.isShown()) + " vis=" + (v == null ? -1 : v.getVisibility())
                        + " a11y=" + logoOnA11y + " fg=" + isTargetInForeground);
            }
        } catch (Throwable ignored) {}
    }

    // [LOGO FIX] Watchdog (called from focusGuardRunnable): if the logo was removed by the system, or left hidden
    // while no menu is open, bring it back. Without this the logo could stay gone until the service was restarted.
    private void ensureLogoVisible() {
        if (destroyed || floatingView == null || floatingParams == null || windowManager == null) return;
        if (logoTouching || batchLoading) return;
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastLogoGuardAt < 1500) return;
        lastLogoGuardAt = now;
        logLogoState(); // [DIAG] writes to logcat only when the logo state changes
        try {
            if (floatingView.getParent() == null) {
                addLogoView();
                Log.w("OVERLAY", "logo was detached, re-attached");
                bringCursorToFront();
            } else if (!logoOnA11y && !logoMigrationTried && !onExternalDisplay() && findA11yService() != null) {
                // the accessibility service became available after the logo was created: move the logo over once
                logoMigrationTried = true;
                try { windowManager.removeViewImmediate(floatingView); } catch (Exception ignored) {}
                addLogoView();
                bringCursorToFront();
            }
            if (!isEditModeActive() && !logoHiddenByUser && floatingView.getVisibility() != View.VISIBLE) {
                floatingView.setVisibility(View.VISIBLE);
            }
        } catch (Exception e) {
            Log.w("OVERLAY", "ensureLogoVisible failed: " + e);
        }
    }

    private void createFloatingIcon() {
        try {
            ImageView imgOverlayIcon = new ImageView(ui());
            imgOverlayIcon.setImageResource(getDrawableId("btn_b", R.drawable.btn_b));
            imgOverlayIcon.setScaleType(ImageView.ScaleType.CENTER_CROP);
            imgOverlayIcon.setAlpha(currentAlpha);

            GradientDrawable circleDrawable = new GradientDrawable();
            circleDrawable.setShape(GradientDrawable.OVAL);
            circleDrawable.setColor(Color.parseColor("#161925"));
            imgOverlayIcon.setBackground(circleDrawable);
            imgOverlayIcon.setClipToOutline(true);

            final int iconSize = dpToPx(42);

            floatingParams = new WindowManager.LayoutParams(
                    iconSize, iconSize, overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
            );

            floatingParams.gravity = Gravity.TOP | Gravity.START;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                floatingParams.alpha = 0.8f;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                floatingParams.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            }
            // [LOGO] do not let the system push y = 0 below the status bar (Android 11+),
            // otherwise more than half of the logo shows up
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    floatingParams.setFitInsetsTypes(0);
                    floatingParams.setFitInsetsSides(0);
                } catch (Throwable ignored) {}
            }
            floatingParams.x = dpToPx(140);

            // [LOGO] resting position: exactly half of the logo is hidden above the top edge.
            // While touched/dragged the logo shows fully (fullY).
            // [FREE FIRE FIX] LOGO_HALF_HIDDEN = true restores the old behaviour (half of the logo above the screen edge).
            // On Free Fire the half that sits above the edge (y < 0) made the whole logo vanish, so by default the
            // logo now rests fully on screen, a few dp below the top edge.
            // the window never goes above the screen (y < 0 hid the whole logo on Free Fire);
            // only the picture inside it is shifted up by half
            final int halfY = LOGO_HALF_HIDDEN ? 0 : dpToPx(6);
            final int fullY = halfY;
            final float restShift = LOGO_HALF_HIDDEN ? -(iconSize / 2f) : 0f;
            imgOverlayIcon.setTranslationY(restShift);
            floatingParams.y = halfY;

            logoHiddenByUser = false;
            logoLongPressFired = false;

            floatingView = imgOverlayIcon;
            floatingView.setVisibility(View.VISIBLE);

            floatingView.setOnTouchListener(new View.OnTouchListener() {
                private int initialX, initialY;
                private float initialTouchX, initialTouchY;
                private boolean isMoved = false;

                @Override
                public boolean onTouch(View v, MotionEvent event) {
                    switch (event.getAction()) {
                        case MotionEvent.ACTION_DOWN:
                            logoTouching = true;
                            v.setTranslationY(0f); // show the whole logo while touched
                            initialX = floatingParams.x;
                            initialY = fullY;
                            initialTouchX = event.getRawX();
                            initialTouchY = event.getRawY();
                            isMoved = false;
                            logoLongPressFired = false;
                            // [LOGO HIDE] hold for LOGO_HIDE_HOLD_MS (0.5 s) -> hide the logo and all buttons
                            // (needs the show/hide hotkey to be set)
                            handler.removeCallbacks(logoLongPressRunnable);
                            if (toggleBtnsKeyId != -1 && !isEditModeActive()) {
                                handler.postDelayed(logoLongPressRunnable, LOGO_HIDE_HOLD_MS);
                            }
                            floatingParams.y = fullY;
                            windowManager.updateViewLayout(floatingView, floatingParams);
                            return true;

                        case MotionEvent.ACTION_MOVE:
                            int deltaX = (int) (event.getRawX() - initialTouchX);
                            int deltaY = (int) (event.getRawY() - initialTouchY);
                            if (Math.abs(deltaX) > dpToPx(5) || Math.abs(deltaY) > dpToPx(5)) {
                                isMoved = true;
                                handler.removeCallbacks(logoLongPressRunnable);
                                // [LOGO] keep the logo inside the screen while dragging
                                int maxX = Math.max(0, (int) maxScreenWidth - iconSize);
                                int maxY = Math.max(0, (int) maxScreenHeight - iconSize);
                                floatingParams.x = Math.max(0, Math.min(maxX, initialX + deltaX));
                                floatingParams.y = Math.max(0, Math.min(maxY, initialY + deltaY));
                                windowManager.updateViewLayout(floatingView, floatingParams);
                            }
                            return true;

                        case MotionEvent.ACTION_UP:
                        case MotionEvent.ACTION_CANCEL:
                            logoTouching = false;
                            v.setTranslationY(restShift);
                            handler.removeCallbacks(logoLongPressRunnable);
                            try {
                                if (!isMoved && !logoLongPressFired) {
                                if (isTypingMode) {
                                    setTypingMode(false);
                                } else {
                                    if (isWaitingForKey) cancelKeyWait();
                                    long clickTime = System.currentTimeMillis();
                                    if (clickTime - lastClickTime < DOUBLE_CLICK_TIME_DELTA) {
                                        if (menuView != null) menuView.setVisibility(View.GONE);
                                        if (addMenuView != null) showAddMenu();
                                        if (floatingView != null) floatingView.setVisibility(View.GONE);
                                        updateEditModeUI();
                                        isMenuShown = false;
                                    } else {
                                        toggleMenu();
                                    }
                                    lastClickTime = clickTime;
                                }
                            }
                            } catch (Exception ex) {
                                Log.e("OVERLAY", "logo click failed", ex);
                                isMenuShown = false;
                                if (floatingView != null) floatingView.setVisibility(View.VISIBLE);
                                android.widget.Toast.makeText(getApplicationContext(),
                                        "เมนูเปิดไม่ได้: " + ex, android.widget.Toast.LENGTH_LONG).show();
                            }
                            logoLongPressFired = false;
                            // [LOGO] go back to the half-hidden resting position (X stays where it was dropped)
                            floatingParams.y = halfY;
                            if (floatingView != null && floatingView.getParent() != null) {
                                windowManager.updateViewLayout(floatingView, floatingParams);
                            }
                            return true;
                    }
                    return false;
                }
            });

            logoOnA11y = false;
            logoMigrationTried = false;
            if (windowManager != null) addLogoView();
        } catch (Exception e) {
            Log.e("OVERLAY", "createFloatingIcon failed", e);
        }
    }

    // ===== [REST] พักหน้าจอ (จอดำ + หรี่ไฟ) เปิดเองเมื่อไม่มีการใช้งาน =====
    private int restMinutes = 2; // 0 = ปิดพักอัตโนมัติ
    // [REST PRESET] 3 พรีเช็ต แต่ละช่องเก็บ: เวลาพัก / ความเข้มของการหรี่ / ไฟล์ GIF
    private int restPreset = 0;               // 0..2
    private int restDim = 100;                // 0-100 (100 = มืดสนิทเหมือนเดิม)
    private String restGifPath = null;        // ไฟล์ GIF ของพรีเช็ตนี้ (null = ไม่มี)
    private int restGifAlpha = 100;           // [REST GIF] ความทึบของ GIF 10-100 (100 = ชัดเต็ม, ต่ำ = จาง)
    private android.graphics.drawable.Drawable restGifDrawable = null;
    private Runnable restRefreshUi = null;    // อัปเดตหน้าตั้งค่าโดยไม่ต้องเปิดใหม่
    private static final int[] REST_CHOICES = {0, 1, 2, 5, 10};
    private View restSetView = null;
    private View restView = null;
    private long lastRestTap = 0;
    private long lastActivityAt = android.os.SystemClock.uptimeMillis();
    private View touchWatchView = null;
    private WindowManager touchWatchWm = null;

    private void markActivity() {
        lastActivityAt = android.os.SystemClock.uptimeMillis();
    }

    // หน้าต่าง 1x1 px คอยรับ ACTION_OUTSIDE เพื่อรู้ว่ามีการแตะจอ
    private void ensureTouchWatcher() {
        if (destroyed || !overlayBuilt || windowManager == null) return;
        if (touchWatchView != null && touchWatchWm == windowManager
                && touchWatchView.getParent() != null) return;
        removeTouchWatcher();
        View v = new View(ui());
        v.setOnTouchListener((view, ev) -> {
            markActivity();
            return false;
        });
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                1, 1, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        try {
            windowManager.addView(v, lp);
            touchWatchView = v;
            touchWatchWm = windowManager;
        } catch (Exception e) {
            Log.w("REST", "touch watcher failed: " + e);
        }
    }

    private void removeTouchWatcher() {
        try {
            if (touchWatchView != null && touchWatchView.getParent() != null && touchWatchWm != null) {
                touchWatchWm.removeView(touchWatchView);
            }
        } catch (Exception ignored) {}
        touchWatchView = null;
        touchWatchWm = null;
    }

    private void checkIdleRest() {
        ensureTouchWatcher();
        updateTapDots();
        // ไม่นับเวลาตอนอยู่นอกเกม เปิดเมนู หรือกำลังพิมพ์
        if (!isTargetInForeground || isEditModeActive() || isTypingMode) {
            markActivity();
            return;
        }
        if (restView == null && restMinutes > 0
                && android.os.SystemClock.uptimeMillis() - lastActivityAt >= restMinutes * 60_000L) {
            showRestScreen();
        }
    }

    private void showRestScreen() {
        if (destroyed || windowManager == null || restView != null) return;
        stopRecoil();
        stopAllRapidTaps();
        releaseAllTapHolds();
        if (dPadController != null) dPadController.release();
        if (mouseController != null && mouseController.isMouseActive()) toggleMouseLock();

        FrameLayout v = new FrameLayout(ui());
        v.setBackgroundColor(Color.TRANSPARENT); // see-through: darkness is controlled by restDim only

        // [REST GIF] แสดง GIF ถ้าพรีเช็ตนี้มีไฟล์
        if (restGifPath != null && vipOk()) { // [VIP] เฉพาะ GIF
            ImageView iv = new ImageView(ui());
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            v.addView(iv, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            iv.setAlpha(restGifAlpha / 100f); // [REST GIF] ความจางของ GIF
            loadGifInto(iv, restGifPath);
        }

        // [REST DIM] ชั้นดำทับ GIF: restDim 0 = สว่างเต็ม, 100 = มืดสนิท
        View dimLayer = new View(ui());
        dimLayer.setBackgroundColor(Color.BLACK);
        dimLayer.setAlpha(restDim / 100f);
        v.addView(dimLayer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // [REST INFO] เวลา + แถบแบตเตอรี่ ล่างกลาง (อยู่เหนือชั้นหรี่ จึงมองเห็นเสมอ)
        v.addView(buildRestInfoPanel());

        v.setOnClickListener(x -> { // แตะ 2 ครั้งเพื่อปลุก
            long now = android.os.SystemClock.uptimeMillis();
            if (now - lastRestTap < DOUBLE_CLICK_TIME_DELTA) hideRestScreen();
            lastRestTap = now;
        });

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT);
        // ความสว่างจริงของจอ ตามความเข้มที่ตั้ง (ต่ำสุด 0.01 เหมือนเดิม)
        lp.screenBrightness = Math.max(0.01f, 1f - (restDim / 100f) * 0.99f);
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        if (Build.VERSION.SDK_INT >= 30) lp.setFitInsetsTypes(0);

        try {
            windowManager.addView(v, lp);
            restView = v;
            bringCursorToFront();
        } catch (Exception e) {
            stopRestGif();
            Log.e("REST", "showRestScreen failed", e);
        }
    }

    // ===== [REST INFO] เวลา + แถบแบตเตอรี่ บนหน้าจอพัก =====
    private Runnable restInfoTick = null;

    private void stopRestInfo() {
        if (restInfoTick != null) handler.removeCallbacks(restInfoTick);
        restInfoTick = null;
    }

    private TextView restInfoLine() {
        TextView t = new TextView(ui());
        t.setTextColor(Color.parseColor("#CCFFFFFF"));
        t.setTextSize(13f);
        t.setShadowLayer(6f, 0f, 0f, Color.BLACK);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dpToPx(4), 0, 0);
        return t;
    }

    // keyboards, mice, gamepads and headphones currently connected (no extra permission needed)
    private String connectedDevicesText() {
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        for (int id : android.view.InputDevice.getDeviceIds()) {
            android.view.InputDevice d = android.view.InputDevice.getDevice(id);
            if (d == null || d.isVirtual()) continue;
            if (Build.VERSION.SDK_INT >= 29 && !d.isExternal()) continue;
            if (d.getKeyboardType() == android.view.InputDevice.KEYBOARD_TYPE_ALPHABETIC)
                names.add("คีย์บอร์ด: " + d.getName());
            if (d.supportsSource(android.view.InputDevice.SOURCE_MOUSE))
                names.add("เมาส์: " + d.getName());
            if (d.supportsSource(android.view.InputDevice.SOURCE_GAMEPAD))
                names.add("จอย: " + d.getName());
        }
        android.media.AudioManager am =
                (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            for (android.media.AudioDeviceInfo a :
                    am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)) {
                int type = a.getType();
                if (type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET
                        || type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                        || type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET
                        || type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
                    names.add("เสียง: " + a.getProductName());
            }
        }
        return names.isEmpty() ? "ไม่มีอุปกรณ์ที่เชื่อมต่อ" : android.text.TextUtils.join("\n", names);
    }

    private View buildRestInfoPanel() {
        final LinearLayout panel = new LinearLayout(ui());
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);

        final TextView tvTime = new TextView(ui());
        tvTime.setTextColor(Color.parseColor("#CCFFFFFF"));
        tvTime.setTextSize(30f);
        tvTime.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTime.setShadowLayer(8f, 0f, 0f, Color.BLACK);
        tvTime.setGravity(Gravity.CENTER);
        panel.addView(tvTime);

        LinearLayout batRow = new LinearLayout(ui());
        batRow.setOrientation(LinearLayout.HORIZONTAL);
        batRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams brp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        brp.topMargin = dpToPx(6);
        batRow.setLayoutParams(brp);

        // แถบแบต: พื้นหลังเทาเข้ม + แท่งสีตามระดับ
        final FrameLayout barBox = new FrameLayout(ui());
        GradientDrawable barBg = new GradientDrawable();
        barBg.setColor(Color.parseColor("#55FFFFFF"));
        barBg.setCornerRadius(dpToPx(4));
        barBox.setBackground(barBg);
        barBox.setLayoutParams(new LinearLayout.LayoutParams(dpToPx(120), dpToPx(8)));
        final View barFill = new View(ui());
        barBox.addView(barFill, new FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT));
        batRow.addView(barBox);

        final TextView tvBat = new TextView(ui());
        tvBat.setTextColor(Color.parseColor("#CCFFFFFF"));
        tvBat.setTextSize(14f);
        tvBat.setTypeface(null, android.graphics.Typeface.BOLD);
        tvBat.setShadowLayer(6f, 0f, 0f, Color.BLACK);
        tvBat.setPadding(dpToPx(8), 0, 0, 0);
        batRow.addView(tvBat);
        panel.addView(batRow);

        final TextView tvTemp = restInfoLine();
        panel.addView(tvTemp);
        final TextView tvDev = restInfoLine();
        panel.addView(tvDev);

        restInfoTick = new Runnable() {
            @Override public void run() {
                if (destroyed || restView == null) return;
                try {
                    tvTime.setText(new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
                            .format(new java.util.Date()));
                    Intent b = registerReceiver(null,
                            new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                    if (b != null) {
                        int level = b.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
                        int scale = b.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
                        int status = b.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1);
                        boolean charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING
                                || status == android.os.BatteryManager.BATTERY_STATUS_FULL;
                        int pct = (level >= 0 && scale > 0) ? Math.round(level * 100f / scale) : 0;
                        pct = Math.max(0, Math.min(100, pct));
                        tvBat.setText(pct + "%");
                        int t10 = b.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, -1);
                        if (t10 > 0) {
                            tvTemp.setText(String.format(java.util.Locale.US,
                                    "อุณหภูมิแบต %.1f°C", t10 / 10f));
                            tvTemp.setTextColor(Color.parseColor(t10 >= 450 ? "#FF5555"
                                    : t10 >= 400 ? "#FFB86C" : "#CCFFFFFF"));
                        }
                        int color = charging ? Color.parseColor("#50FA7B")
                                : pct <= 20 ? Color.parseColor("#FF5555")
                                : Color.parseColor("#8BE9FD");
                        GradientDrawable fg = new GradientDrawable();
                        fg.setColor(color);
                        fg.setCornerRadius(dpToPx(4));
                        barFill.setBackground(fg);
                        FrameLayout.LayoutParams flp = (FrameLayout.LayoutParams) barFill.getLayoutParams();
                        flp.width = Math.round(dpToPx(120) * pct / 100f);
                        barFill.setLayoutParams(flp);
                    }
                    tvDev.setText(connectedDevicesText());
                } catch (Throwable t) {
                    Log.w("REST", "info tick failed: " + t);
                }
                handler.postDelayed(this, 5000);
            }
        };
        handler.post(restInfoTick);

        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        plp.bottomMargin = dpToPx(40);
        panel.setLayoutParams(plp);
        return panel;
    }

    private void hideRestScreen() {
        stopRestInfo();
        stopRestGif();
        removeViewSafely(restView);
        restView = null;
        markActivity();
    }

    // [REST GIF] โหลด GIF ลง ImageView (Android 9+ เล่นเคลื่อนไหว, ต่ำกว่านั้นแสดงเฟรมแรก)
    private void loadGifInto(ImageView iv, String path) {
        try {
            java.io.File f = new java.io.File(path);
            if (!f.exists()) return;
            if (Build.VERSION.SDK_INT >= 28) {
                android.graphics.ImageDecoder.Source src = android.graphics.ImageDecoder.createSource(f);
                android.graphics.drawable.Drawable d = android.graphics.ImageDecoder.decodeDrawable(src,
                        (decoder, info, source) -> {
                            // จำกัดขนาดไม่ให้กิน RAM เกินไป
                            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                            int max = 1280;
                            if (Math.max(w, h) > max) {
                                float k = max / (float) Math.max(w, h);
                                decoder.setTargetSize(Math.round(w * k), Math.round(h * k));
                            }
                        });
                iv.setImageDrawable(d);
                restGifDrawable = d;
                if (d instanceof android.graphics.drawable.AnimatedImageDrawable) {
                    android.graphics.drawable.AnimatedImageDrawable ad =
                            (android.graphics.drawable.AnimatedImageDrawable) d;
                    ad.setRepeatCount(android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE);
                    ad.start();
                }
            } else {
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inSampleSize = 2;
                iv.setImageBitmap(android.graphics.BitmapFactory.decodeFile(path, o));
            }
        } catch (Throwable t) {
            Log.w("REST", "loadGif failed: " + t);
        }
    }

    private void stopRestGif() {
        try {
            if (Build.VERSION.SDK_INT >= 28
                    && restGifDrawable instanceof android.graphics.drawable.AnimatedImageDrawable) {
                ((android.graphics.drawable.AnimatedImageDrawable) restGifDrawable).stop();
            }
        } catch (Throwable ignored) {}
        restGifDrawable = null;
    }

    // [REST PRESET] โหลด/บันทึกค่าของพรีเช็ตแต่ละช่อง
    private void loadRestPreset(int slot) {
        restPreset = Math.max(0, Math.min(2, slot));
        SharedPreferences cp = getSharedPreferences("MynovoCore", MODE_PRIVATE);
        String k = "rest_p" + restPreset + "_";
        restMinutes = cp.getInt(k + "minutes", cp.getInt("rest_minutes", 2));
        restDim = Math.max(0, Math.min(100, cp.getInt(k + "dim", 100)));
        restGifAlpha = Math.max(10, Math.min(100, cp.getInt(k + "galpha", 100)));
        String g = cp.getString(k + "gif", "");
        restGifPath = (g == null || g.isEmpty() || !new java.io.File(g).exists()) ? null : g;
    }

    private void saveRestPreset() {
        String k = "rest_p" + restPreset + "_";
        getSharedPreferences("MynovoCore", MODE_PRIVATE).edit()
                .putInt("rest_preset", restPreset)
                .putInt(k + "minutes", restMinutes)
                .putInt(k + "dim", restDim)
                .putInt(k + "galpha", restGifAlpha)
                .putString(k + "gif", restGifPath == null ? "" : restGifPath)
                .apply();
    }

    // [REST GIF] คลัง GIF ที่อัปโหลดไว้จากหน้า Main (filesDir/rest_gifs/*.gif)
    private View gifChooseView = null;

    private java.io.File[] listGifLibrary() {
        java.io.File dir = new java.io.File(getFilesDir(), "rest_gifs");
        java.io.File[] fs = dir.listFiles((d, n) -> n.toLowerCase().endsWith(".gif"));
        if (fs == null) return new java.io.File[0];
        java.util.Arrays.sort(fs, (x, y) -> x.getName().compareToIgnoreCase(y.getName()));
        return fs;
    }

    private String gifDisplayName(String path) {
        if (path == null) return "";
        String n = new java.io.File(path).getName();
        return n.toLowerCase().endsWith(".gif") ? n.substring(0, n.length() - 4) : n;
    }

    private void closeGifChooser() {
        removeViewSafely(gifChooseView);
        gifChooseView = null;
    }

    // เลือก GIF ให้พรีเช็ตปัจจุบัน จากคลังที่อัปโหลดไว้
    private void showGifChooser() {
        if (destroyed || windowManager == null) return;
        if (!vipOk()) { toastVipOnly(); return; }
        closeGifChooser();
        try {
            LinearLayout card = sidePanel(Lang.tr("เลือก GIF สำหรับพรีเช็ต ") + (restPreset + 1),
                    v -> closeGifChooser());

            java.io.File[] files = listGifLibrary();
            LinearLayout list = new LinearLayout(ui());
            list.setOrientation(LinearLayout.VERTICAL);
            addSideScroll(card, list);

            if (files.length == 0) {
                TextView empty = restLabel(Lang.tr("ยังไม่มี GIF ที่อัปโหลด\nไปที่หน้าแรกของแอป กดปุ่มปากกา แล้วกด \"อัปโหลด GIF\""));
                list.addView(empty);
            }
            for (final java.io.File f : files) {
                LinearLayout r = cloudRow();
                boolean sel = f.getAbsolutePath().equals(restGifPath);
                Button pick = createSubMenuOption(gifDisplayName(f.getAbsolutePath()),
                        sel ? "#8BE9FD" : "#2E3447", v -> {
                    restGifPath = f.getAbsolutePath();
                    saveRestPreset();
                    closeGifChooser();
                    if (restRefreshUi != null) restRefreshUi.run();
                });
                pick.setTextColor(sel ? Color.parseColor("#1B1E2E") : Color.WHITE);
                pick.setSingleLine(true);
                pick.setEllipsize(android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(0, dpToPx(40), 1f);
                pp.setMargins(dpToPx(3), dpToPx(3), dpToPx(3), dpToPx(3));
                pick.setLayoutParams(pp);
                r.addView(pick);

                Button del = createSubMenuOption("X", "#6B2E2E", v -> {
                    deleteGifFromLibrary(f);
                    showGifChooser(); // วาดรายการใหม่
                });
                LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(dpToPx(44), dpToPx(40));
                dp2.setMargins(dpToPx(3), dpToPx(3), dpToPx(3), dpToPx(3));
                del.setLayoutParams(dp2);
                r.addView(del);
                list.addView(r);
            }
            

            windowManager.addView(card, sidePanelParams());
            gifChooseView = card;
            bringCursorToFront();
        } catch (Exception e) {
            Log.e("REST", "showGifChooser failed", e);
        }
    }

    // ลบไฟล์ออกจากคลัง และถอดออกจากพรีเช็ตที่ใช้ไฟล์นั้นอยู่
    private void deleteGifFromLibrary(java.io.File f) {
        String path = f.getAbsolutePath();
        try { f.delete(); } catch (Exception ignored) {}
        SharedPreferences cp = getSharedPreferences("MynovoCore", MODE_PRIVATE);
        SharedPreferences.Editor ed = cp.edit();
        for (int i = 0; i < 3; i++) {
            if (path.equals(cp.getString("rest_p" + i + "_gif", ""))) ed.putString("rest_p" + i + "_gif", "");
        }
        ed.apply();
        if (path.equals(restGifPath)) restGifPath = null;
        if (restRefreshUi != null) restRefreshUi.run();
    }

    // ===== [REST] หน้าต่างตั้งค่าพักหน้าจอ =====
    private TextView restLabel(String text) {
        TextView tv = new TextView(ui());
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#A0A5C0"));
        tv.setTextSize(12f);
        tv.setPadding(dpToPx(6), dpToPx(8), 0, dpToPx(2));
        return tv;
    }

    private void openRestSettings() {
        if (destroyed || windowManager == null) return;
        try {
            if (isWaitingForKey) cancelKeyWait();
            closeSubWindows();
            if (menuView != null) menuView.setVisibility(View.GONE);
            if (floatingView != null) floatingView.setVisibility(View.GONE);

            LinearLayout panel = sidePanel(Lang.tr("ตั้งค่าพักหน้าจอ"), v -> {
                saveRestPreset();
                closeRestSettings();
                if (menuView != null) menuView.setVisibility(View.VISIBLE);
                isMenuShown = true;
                updateEditModeUI();
            });
            LinearLayout card = new LinearLayout(ui());
            card.setOrientation(LinearLayout.VERTICAL);
            addSideScroll(panel, card);

            // ----- พรีเช็ต 1/2/3 -----
            LinearLayout head = cloudRow();
            final Button[] presetBtns = new Button[3];
            for (int i = 0; i < 3; i++) {
                final int slot = i;
                presetBtns[i] = createSubMenuOption(Lang.tr("พรีเช็ต ") + (i + 1), "#2E3447", v -> {
                    if (slot == restPreset) return;
                    saveRestPreset();
                    loadRestPreset(slot);
                    saveRestPreset();
                    if (restRefreshUi != null) restRefreshUi.run();
                });
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dpToPx(36), 1f);
                p.setMargins(dpToPx(3), 0, dpToPx(3), 0);
                presetBtns[i].setLayoutParams(p);
                presetBtns[i].setPadding(0, 0, 0, 0);
                presetBtns[i].setTextSize(12f);
                head.addView(presetBtns[i]);
            }
            card.addView(head);

            // ----- เวลาพักอัตโนมัติ -----
            card.addView(restLabel(Lang.tr("พักอัตโนมัติเมื่อไม่ได้แตะ (นาที)")));
            LinearLayout row = cloudRow();
            final Button[] opts = new Button[REST_CHOICES.length];
            for (int i = 0; i < REST_CHOICES.length; i++) {
                final int min = REST_CHOICES[i];
                opts[i] = createSubMenuOption(min == 0 ? Lang.tr("ปิด") : String.valueOf(min),
                        "#2E3447", v -> {
                    restMinutes = min;
                    saveRestPreset();
                    for (int j = 0; j < opts.length; j++) {
                        styleModeButton(opts[j], REST_CHOICES[j] == restMinutes);
                    }
                });
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dpToPx(40), 1f);
                p.setMargins(dpToPx(3), 0, dpToPx(3), 0);
                opts[i].setLayoutParams(p);
                opts[i].setPadding(0, 0, 0, 0);
                row.addView(opts[i]);
            }
            card.addView(row);

            // ----- ความเข้มของการหรี่ -----
            final TextView dimLabel = restLabel("");
            card.addView(dimLabel);
            final SeekBar dimBar = new SeekBar(ui());
            dimBar.setMax(100);
            dimBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                    restDim = p;
                    dimLabel.setText(Lang.tr("ความเข้มการหรี่จอ: ") + p + "%");
                }
                @Override public void onStartTrackingTouch(SeekBar sb) {}
                @Override public void onStopTrackingTouch(SeekBar sb) { saveRestPreset(); }
            });
            card.addView(dimBar);

            // ----- GIF -----
            final TextView gifLabel = restLabel("");
            card.addView(gifLabel);
            LinearLayout gifRow = cloudRow();
            Button btnPickGif = createSubMenuOption(Lang.tr("เลือก GIF") + (vipOk() ? "" : " (VIP)"), "#44496B", v -> showGifChooser());
            Button btnClearGif = createSubMenuOption(Lang.tr("ไม่ใช้ GIF"), "#2E3447", v -> {
                restGifPath = null;
                saveRestPreset();
                if (restRefreshUi != null) restRefreshUi.run();
            });
            for (Button b : new Button[]{btnPickGif, btnClearGif}) {
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dpToPx(40), 1f);
                p.setMargins(dpToPx(3), 0, dpToPx(3), 0);
                b.setLayoutParams(p);
                gifRow.addView(b);
            }
            card.addView(gifRow);

            // ----- ความจางของ GIF -----
            final TextView gifAlphaLabel = restLabel("");
            card.addView(gifAlphaLabel);
            final SeekBar gifAlphaBar = new SeekBar(ui());
            gifAlphaBar.setMax(90); // 0..90 -> 10..100%
            gifAlphaBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                    restGifAlpha = 10 + p;
                    gifAlphaLabel.setText(Lang.tr("ความจางของ GIF (ความทึบ): ") + restGifAlpha + "%");
                }
                @Override public void onStartTrackingTouch(SeekBar sb) {}
                @Override public void onStopTrackingTouch(SeekBar sb) { saveRestPreset(); }
            });
            card.addView(gifAlphaBar);

            // ----- ปุ่มล่าง -----
            LinearLayout actions = cloudRow();
            actions.setPadding(0, dpToPx(10), 0, 0);
            actions.addView(createSubMenuOption(Lang.tr("พักจอตอนนี้"), "#44496B", v -> {
                saveRestPreset();
                closeRestSettings();
                updateEditModeUI();
                if (floatingView != null) floatingView.setVisibility(View.VISIBLE);
                showRestScreen();
            }));
            
            card.addView(actions);

            // อัปเดตทุกส่วนของหน้าตามพรีเช็ตปัจจุบัน
            restRefreshUi = () -> {
                for (int i = 0; i < 3; i++) styleModeButton(presetBtns[i], i == restPreset);
                for (int j = 0; j < opts.length; j++) styleModeButton(opts[j], REST_CHOICES[j] == restMinutes);
                dimBar.setProgress(restDim);
                dimLabel.setText(Lang.tr("ความเข้มการหรี่จอ: ") + restDim + "%");
                gifAlphaBar.setProgress(restGifAlpha - 10);
                gifAlphaLabel.setText(Lang.tr("ความจางของ GIF (ความทึบ): ") + restGifAlpha + "%");
                gifLabel.setText(Lang.tr("GIF พักจอ: ") + (restGifPath == null
                        ? Lang.tr("ไม่มี (จอดำ)") : gifDisplayName(restGifPath)));
            };
            restRefreshUi.run();

            windowManager.addView(panel, sidePanelParams());
            restSetView = panel;
            bringCursorToFront();
            updateEditModeUI();
        } catch (Exception e) {
            Log.e("REST", "openRestSettings failed", e);
        }
    }

    private void closeRestSettings() {
        closeGifChooser();
        restRefreshUi = null;
        removeViewSafely(restSetView);
        restSetView = null;
    }

    // ================= [AIM] เป้ากลางจอ =================
    // รูปเป้า: res/drawable/crosshair_1.png ... crosshair_20.png (PNG พื้นหลังโปร่งใส)
    private static final int AIM_MAX_IMAGES = 20;
    private static final int AIM_MIN_DP = 8;
    private static final int AIM_MAX_DP = 120;
    // Android 12+ บล็อกการแตะที่ทะลุหน้าต่างซ้อนที่ทึบเกิน 80% จึงจำกัดไว้ที่ 80
    private static final int AIM_MIN_ALPHA = 10;
    private static final int AIM_MAX_ALPHA = 80;

    private ImageView crosshairView = null;
    private WindowManager crosshairWm = null;
    private View crosshairSetView = null;

    // [URUME] ตัวการ์ตูนขยับตามปุ่ม
    private UrumeOverlay urume;

    private void refreshUrume() {
        if (destroyed || windowManager == null) return;
        try {
            SharedPreferences pet = getSharedPreferences("MynovoCore", MODE_PRIVATE);
            if (!vipOk() || !isTargetInForeground || !pet.getBoolean("pet_on", true)) { removeUrume(); return; } // [VIP]
            if (urume == null) {
                int style = pet.getInt("pet_style", 0);
                urume = style == 0 ? new StandardOverlay(ui())
                        : style == 2 ? new BongoOverlay(ui()) : new UrumeOverlay(ui()); // [BONGO]
            }
            float petScale = Math.max(50, Math.min(200, pet.getInt("pet_size", 100))) / 100f;
            urume.attach(windowManager, overlayType(), ui().getResources().getDisplayMetrics().density * petScale);
            applyPetLock();
        } catch (Throwable t) {
            Log.e("URUME", "show failed", t);
        }
    }

    // [PET MOVE] ล็อค = แตะทะลุไปที่เกม, ปลดล็อค = ลากย้ายได้ (จำตำแหน่งแยกตามแบบ)
    private void applyPetLock() {
        Object o = urume;
        if (!(o instanceof View)) return;
        final View v = (View) o;
        if (!(v.getLayoutParams() instanceof WindowManager.LayoutParams)) return;
        final WindowManager.LayoutParams lp = (WindowManager.LayoutParams) v.getLayoutParams();
        final SharedPreferences pet = getSharedPreferences("MynovoCore", MODE_PRIVATE);
        final boolean locked = pet.getBoolean("pet_lock", true);
        final String key = "_" + pet.getInt("pet_style", 0);

        lp.x = pet.getInt("pet_x" + key, lp.x);
        lp.y = pet.getInt("pet_y" + key, lp.y);
        if (locked) lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;

        // กรอบสีเขียวบอกว่ากำลังลากได้
        if (Build.VERSION.SDK_INT >= 23) {
            android.graphics.drawable.GradientDrawable frame = null;
            if (!locked) {
                frame = new android.graphics.drawable.GradientDrawable();
                frame.setStroke(dpToPx(2), 0xFF00E5C0);
                frame.setCornerRadius(dpToPx(8));
            }
            v.setForeground(frame);
        }

        v.setOnTouchListener(locked ? null : new View.OnTouchListener() {
            private int startX, startY;
            private float downX, downY;

            @Override
            public boolean onTouch(View view, MotionEvent e) {
                // gravity ชิดขวา/ล่าง ค่า x/y จะกลับทิศ
                int g = Gravity.getAbsoluteGravity(lp.gravity, view.getLayoutDirection());
                int signX = (g & Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.RIGHT ? -1 : 1;
                int signY = (g & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.BOTTOM ? -1 : 1;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = lp.x;
                        startY = lp.y;
                        downX = e.getRawX();
                        downY = e.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        lp.x = startX + signX * Math.round(e.getRawX() - downX);
                        lp.y = startY + signY * Math.round(e.getRawY() - downY);
                        try { windowManager.updateViewLayout(view, lp); } catch (Exception ignored) {}
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        pet.edit().putInt("pet_x" + key, lp.x).putInt("pet_y" + key, lp.y).apply();
                        return true;
                }
                return false;
            }
        });
        try { windowManager.updateViewLayout(v, lp); } catch (Exception ignored) {}
    }

    // [URUME] หน้าตั้งค่า: เปิด/ปิด และเลือกแบบ
    private void addPetSettings(LinearLayout layout) {
        final SharedPreferences pet = getSharedPreferences("MynovoCore", MODE_PRIVATE);
        final Button toggle = createSubMenuOption("", "#2E3447", null);
        final Button std = createSubMenuOption("Standar", "#2E3447", null);
        final Button umaru = createSubMenuOption("Umaru", "#2E3447", null);
        final Button bongo = createSubMenuOption("Bongo", "#2E3447", null); // [BONGO]
        final Button lock = createSubMenuOption("", "#2E3447", null);
        final Button reset = createSubMenuOption("รีเซ็ตตำแหน่ง", "#2E3447", null);
        // [PET SIZE] ปรับขนาด Input Overlay (urume/standard/bongo)
        final TextView petSizeLabel = createCompactLabel("");
        final Button petSmaller = createSubMenuOption("เล็กลง", "#2E3447", null);
        final Button petBigger = createSubMenuOption("ใหญ่ขึ้น", "#2E3447", null);
        final Runnable show = () -> {
            boolean locked = pet.getBoolean("pet_lock", true);
            lock.setText(locked ? "ตำแหน่ง: ล็อคอยู่" : "ตำแหน่ง: ลากย้ายได้");
            styleModeButton(lock, locked);
            boolean on = vipOk() && pet.getBoolean("pet_on", true);
            int style = pet.getInt("pet_style", 0);
            toggle.setText((on ? "แสดงคีย์บอร์ด/เมาส์: เปิด" : "แสดงคีย์บอร์ด/เมาส์: ปิด")
                    + (vipOk() ? "" : " (VIP)"));
            styleModeButton(toggle, on);
            styleModeButton(std, style == 0);
            styleModeButton(umaru, style == 1);
            styleModeButton(bongo, style == 2); // [BONGO]
            petSizeLabel.setText("ขนาด Input Overlay: " + pet.getInt("pet_size", 100) + "%");
        };
        final Runnable reload = () -> { removeUrume(); refreshUrume(); bringCursorToFront(); show.run(); };
        toggle.setOnClickListener(v -> {
            if (!vipOk()) { toastVipOnly(); return; }
            pet.edit().putBoolean("pet_on", !pet.getBoolean("pet_on", true)).apply();
            reload.run();
        });
        std.setOnClickListener(v -> {
            if (!vipOk()) { toastVipOnly(); return; }
            pet.edit().putInt("pet_style", 0).apply();
            reload.run();
        });
        umaru.setOnClickListener(v -> {
            if (!vipOk()) { toastVipOnly(); return; }
            pet.edit().putInt("pet_style", 1).apply();
            reload.run();
        });

        bongo.setOnClickListener(v -> { // [BONGO]
            if (!vipOk()) { toastVipOnly(); return; }
            pet.edit().putInt("pet_style", 2).apply();
            reload.run();
        });

        lock.setOnClickListener(v -> {
            if (!vipOk()) { toastVipOnly(); return; }
            pet.edit().putBoolean("pet_lock", !pet.getBoolean("pet_lock", true)).apply();
            applyPetLock();
            show.run();
        });
        reset.setOnClickListener(v -> {
            if (!vipOk()) { toastVipOnly(); return; }
            String key = "_" + pet.getInt("pet_style", 0);
            pet.edit().remove("pet_x" + key).remove("pet_y" + key).apply();
            reload.run();
        });
        petSmaller.setOnClickListener(v -> {
            if (!vipOk()) { toastVipOnly(); return; }
            pet.edit().putInt("pet_size", Math.max(50, pet.getInt("pet_size", 100) - 10)).apply();
            reload.run();
        });
        petBigger.setOnClickListener(v -> {
            if (!vipOk()) { toastVipOnly(); return; }
            pet.edit().putInt("pet_size", Math.min(200, pet.getInt("pet_size", 100) + 10)).apply();
            reload.run();
        });

        layout.addView(createCompactLabel("Input Overlay"));
        LinearLayout first = cloudRow();
        first.addView(toggle);
        layout.addView(first);
        LinearLayout row = cloudRow();
        row.addView(std);
        row.addView(umaru);
        row.addView(bongo); // [BONGO]
        layout.addView(row);
        LinearLayout third = cloudRow();
        third.addView(lock);
        third.addView(reset);
        layout.addView(third);
        layout.addView(petSizeLabel);
        LinearLayout fourth = cloudRow();
        fourth.addView(petSmaller);
        fourth.addView(petBigger);
        layout.addView(fourth);
        show.run();
    }

    private void removeUrume() {
        if (urume != null) urume.detach();
        urume = null;
    }
    private boolean aimOn = false;
    private int aimIndex = 1;
    private int aimSizeDp = 32;
    private int aimAlpha = AIM_MAX_ALPHA;

    private void loadCrosshairSettings() {
        SharedPreferences cp = getSharedPreferences("MynovoCore", MODE_PRIVATE);
        aimOn = cp.getBoolean("aim_on", false);
        aimIndex = cp.getInt("aim_idx", 1);
        aimSizeDp = Math.max(AIM_MIN_DP, Math.min(AIM_MAX_DP, cp.getInt("aim_size", 32)));
        aimAlpha = Math.max(AIM_MIN_ALPHA, Math.min(AIM_MAX_ALPHA, cp.getInt("aim_alpha", AIM_MAX_ALPHA)));
    }

    private void saveCrosshairSettings() {
        getSharedPreferences("MynovoCore", MODE_PRIVATE).edit()
                .putBoolean("aim_on", aimOn)
                .putInt("aim_idx", aimIndex)
                .putInt("aim_size", aimSizeDp)
                .putInt("aim_alpha", aimAlpha)
                .apply();
    }

    private void removeCrosshair() {
        try {
            if (crosshairView != null && crosshairView.getParent() != null && crosshairWm != null) {
                crosshairWm.removeView(crosshairView);
            }
        } catch (Exception ignored) {}
        crosshairView = null;
        crosshairWm = null;
    }

    // แสดง/ซ่อน/อัปเดตเป้าตามค่าปัจจุบัน
    private void refreshCrosshair() {
        if (destroyed || windowManager == null) return;
        try {
            loadCrosshairSettings();
            if (crosshairView != null && crosshairWm != windowManager) removeCrosshair(); // ย้ายจอ
            int res = getDrawableId("crosshair_" + aimIndex, getDrawableId("crosshair_1", 0));
            if (!aimOn || !isTargetInForeground || res == 0) {
                removeCrosshair();
                return;
            }
            int size = dpToPx(aimSizeDp);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    size, size, overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.CENTER;
            lp.alpha = aimAlpha / 100f;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            }
            if (crosshairView == null) {
                ImageView iv = new ImageView(ui());
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setImageResource(res);
                windowManager.addView(iv, lp);
                crosshairView = iv;
                crosshairWm = windowManager;
                bringCursorToFront();
            } else {
                crosshairView.setImageResource(res);
                crosshairWm.updateViewLayout(crosshairView, lp);
            }
        } catch (Throwable t) {
            Log.e("AIM", "refreshCrosshair failed", t);
        }
    }

    private void closeCrosshairSettings() {
        removeViewSafely(crosshairSetView);
        crosshairSetView = null;
    }

    private GradientDrawable aimCellBg(boolean selected) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.parseColor("#2E3447"));
        g.setCornerRadius(dpToPx(10));
        if (selected) g.setStroke(dpToPx(2), Color.parseColor("#8BE9FD"));
        return g;
    }

    private void openCrosshairSettings() {
        if (destroyed || windowManager == null) return;
        try {
            if (isWaitingForKey) cancelKeyWait();
            closeSubWindows();
            if (menuView != null) menuView.setVisibility(View.GONE);
            if (floatingView != null) floatingView.setVisibility(View.GONE);
            loadCrosshairSettings();

            LinearLayout panel = sidePanel(Lang.tr("ตั้งค่าเป้ากลางจอ"), v -> {
                closeCrosshairSettings();
                if (menuView != null) menuView.setVisibility(View.VISIBLE);
                isMenuShown = true;
                updateEditModeUI();
            });
            LinearLayout card = new LinearLayout(ui());
            card.setOrientation(LinearLayout.VERTICAL);
            addSideScroll(panel, card);

            final Button toggle = createSubMenuOption("", "#2E3447", null);
            toggle.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(40)));
            final Runnable styleToggle = () -> {
                toggle.setText(Lang.tr(aimOn ? "เป้า: เปิด" : "เป้า: ปิด"));
                styleModeButton(toggle, aimOn);
            };
            toggle.setOnClickListener(v -> {
                aimOn = !aimOn;
                saveCrosshairSettings();
                styleToggle.run();
                refreshCrosshair();
            });
            styleToggle.run();
            card.addView(toggle);

            card.addView(restLabel(Lang.tr("เลือกเป้า")));
            final List<ImageView> cells = new ArrayList<>();
            final List<Integer> ids = new ArrayList<>();
            LinearLayout gridRow = null;
            for (int i = 1; i <= AIM_MAX_IMAGES; i++) {
                int res = getDrawableId("crosshair_" + i, 0);
                if (res == 0) continue;
                if (cells.size() % 5 == 0) {
                    gridRow = new LinearLayout(ui());
                    gridRow.setOrientation(LinearLayout.HORIZONTAL);
                    card.addView(gridRow);
                }
                final int index = i;
                ImageView cell = new ImageView(ui());
                cell.setScaleType(ImageView.ScaleType.FIT_CENTER);
                cell.setImageResource(res);
                cell.setPadding(dpToPx(7), dpToPx(7), dpToPx(7), dpToPx(7));
                cell.setBackground(aimCellBg(i == aimIndex));
                cell.setClickable(true);
                cell.setOnClickListener(v -> {
                    aimIndex = index;
                    aimOn = true;
                    saveCrosshairSettings();
                    styleToggle.run();
                    for (int j = 0; j < cells.size(); j++) {
                        cells.get(j).setBackground(aimCellBg(ids.get(j) == aimIndex));
                    }
                    refreshCrosshair();
                });
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dpToPx(46), dpToPx(46));
                cp.setMargins(dpToPx(3), dpToPx(3), dpToPx(3), dpToPx(3));
                gridRow.addView(cell, cp);
                cells.add(cell);
                ids.add(i);
            }
            if (cells.isEmpty()) {
                card.addView(restLabel(Lang.tr("ยังไม่มีรูป ใส่ crosshair_1.png ใน res/drawable")));
            }

            final TextView sizeLabel = restLabel(Lang.tr("ขนาด: ") + aimSizeDp);
            card.addView(sizeLabel);
            SeekBar sizeBar = new SeekBar(ui());
            sizeBar.setMax(AIM_MAX_DP - AIM_MIN_DP);
            sizeBar.setProgress(aimSizeDp - AIM_MIN_DP);
            sizeBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                    if (!fromUser) return;
                    aimSizeDp = AIM_MIN_DP + p;
                    sizeLabel.setText(Lang.tr("ขนาด: ") + aimSizeDp);
                    saveCrosshairSettings();
                    refreshCrosshair();
                }
                @Override public void onStartTrackingTouch(SeekBar sb) {}
                @Override public void onStopTrackingTouch(SeekBar sb) {}
            });
            card.addView(sizeBar);

            final TextView alphaLabel = restLabel(Lang.tr("ความเข้ม: ") + aimAlpha + "%");
            card.addView(alphaLabel);
            SeekBar alphaBar = new SeekBar(ui());
            alphaBar.setMax(AIM_MAX_ALPHA - AIM_MIN_ALPHA);
            alphaBar.setProgress(aimAlpha - AIM_MIN_ALPHA);
            alphaBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                    if (!fromUser) return;
                    aimAlpha = AIM_MIN_ALPHA + p;
                    alphaLabel.setText(Lang.tr("ความเข้ม: ") + aimAlpha + "%");
                    saveCrosshairSettings();
                    refreshCrosshair();
                }
                @Override public void onStartTrackingTouch(SeekBar sb) {}
                @Override public void onStopTrackingTouch(SeekBar sb) {}
            });
            card.addView(alphaBar);

            windowManager.addView(panel, sidePanelParams());
            crosshairSetView = panel;
            refreshCrosshair();
            bringCursorToFront();
            updateEditModeUI();
        } catch (Exception e) {
            Log.e("AIM", "openCrosshairSettings failed", e);
        }
    }

    // ===== [CURSOR WINDOW] normal and animated cursors =====
    // icon of the cursor button, embedded so no drawable file is needed
    private static final String BTN_CURSOR_PNG =
            "iVBORw0KGgoAAAANSUhEUgAAAIAAAACACAMAAAD04JH5AAAAwFBMVEUKES37+/sAAAAKEC0DCCYAAB3o6OlmaHjKys+kpK2YmaRW" +
            "WGqFh5PW1to1OE52eIYDAgUnKkMJDisAAFULES1DRlodITuzs7sIDCUJDSkAAH8NEi67vMIFBxQJECwiJTyPkZwGCRkFBxQNDyoI" +
            "CiULESwEBhUIGxMMEis+QFhKTGFucH4AAP9/gZDd3eAGDBsAADMIDiwZGR4EEh0ZGTMfJTUfI0AqHBw1NRozMzNFSlpeYHFmZmaf" +
            "oKvf4OMAAAB5IqsTAAAAQHRSTlP+/wGn/f7/////////////J/+nA5b///+UVQLW/2F4//+UojDRWNESLv///wH//1MKeWOjCjD/" +
            "EhMKMP8K//8ASMbIFQAABPNJREFUeNrFnAl34jgMgOUgJ4GQC8JNC5TpdGbn3Pve//+zNiEHIbZzOHGsV14Lfa/6kGVJFlbBeJRl" +
            "/Pjnr91zNJksJv3l/jei59erwRFgXtlFB1Akh+3u9waAYAuK5RIIAfaGcYER5HJTxbPATwijCD5xLfDHC4wmLxyA4AAjyvugChBQ" +
            "GFVo8AgQIIwtQQlgb7wbXT+8vwMsjRfQIC85wNJ40qE/240xwGcDtQAATQH2xhY0ySW1QIC6ADDeCbDUZwCArbGMLYD6ADBZgh1o" +
            "lG8xwFYnQBQDHHQCHP6ED6BVfoVXvQCv8KOk/w60d54hklIfVw90EIQtTGT0e1PTPcMQBBMZADyZJJbjMAALiSw2JzdxUBfANAX4" +
            "RDUDWCMBIFb23LAAjU6IoWWtUR8AOrHLmw7VtQR4SpWtSspwTAugRTIC1ANAcwDTo3osEJKCALPgi+M6oVUm0LENqV8QhKgDoETw" +
            "X0qA2QsfcaRsmCcfQtxTqvOYPDmPl46xILDT5+BPp3/jiPXA3QZZCmbyg+qCBGcZwHzgVk4rgOTN0ozA0QFQij720GV5h5oQfdud" +
            "pXkZKcXxAYDmpwH0/PkPIzthZoRScD46Srch0sTMt6/0gcUpIK8QiO0McDgRAMSRZvYgZ69QRR1SBEar9xGND4Brl1SlOASgU3rV" +
            "9XtagQ9wD3wlVfka3CuENEXOeyEILHBkAUixCGiTCsJv8ggCgCmr3yxKc3pmfidvBQGAxwLMEXhOUCCs5RAEu4CuNnYirm1n3/1S" +
            "Ubw2CQ9BygrCOJBsL8x/wsfdhhvCE/OLBIJUf+Beo1URum9KuQbFiojkq9+xbyIHAKaQ4BYdVQMUdfkACJIAPqkVu32mnEh2yQgZ" +
            "CEESAFzSiNCuZJEDuBfJdXJsgyAJUBza62WzakSQtUBI2snmYwOCJACTksUy9WoRZAHojJD2CDXxWdoCDukg51BoBWmAE+kk8zUO" +
            "C9DBCbJEKehsywPMSUcCvg3kAVYdAcqNxkEA6lIyN0fCsACiukwYkbyBfaAxJZeXf+ML92EPC3httVunmoZSD4AWKZmYUytEJaG4" +
            "sS67aXfWjc20PgANKdkMUV090CYl551lZQCN0dhWDcCekisyQ8UAjSm5RT+/1xKsG6Nxc0O/D0CLaGwCqgRoEY2PSgHapOSm7no/" +
            "ADYlW1ZHR+wFwEbjfynb4fNQIYBVLTo4UC6gMoBqSk4+YGaz5EYdAKDLRj62UKhzxJ4ADwckV5gmaz7n6WsBh1f2sknCQ1UAIdfQ" +
            "TK9Z7Ig9AUqqyskX4WtbR+wLcN/2D1ZmHfELKrJAHo19Wl+vCU5m/QGylMxUP0wDYYXDXWTipGTWzasFW6jGAllK5lzqym68Ef4S" +
            "DQeAEL/TKXI/cyjp/yTeBRH0JXAEy1u6+yEOhdv4TmVfER4/8sTo1pwQnkHlvebUETd1+XgHV5UA4TH+LKn2gHZVe7EZMVzXFkSH" +
            "NzAiAKUIUH+9XvPl9l0y4AB6r/cvFa9B44DD3tB4vT1Ih1wuoG3IZZ9OWqEuD/icjXrpGXSCp2TCVeOo18+3CVuNw25ve63jfhhU" +
            "Bh5Rj/7SyOeoq/Au4EzdTsZ7+wv+2O/TePtPNHk9SlrYvokGn+Nt+SFS7YzbQOfwe7TLBvzFAMlvv19fk/H/LiP+i0XyveYfBiyi" +
            "5931F0a9YfwPBpY6bd88F7QAAAAASUVORK5CYII=";
    private View cursorSetView = null;

    private void closeCursorSettings() {
        removeViewSafely(cursorSetView);
        cursorSetView = null;
    }

    private void openCursorSettings() {
        if (destroyed || windowManager == null) return;
        try {
            if (isWaitingForKey) cancelKeyWait();
            closeSubWindows();
            if (menuView != null) menuView.setVisibility(View.GONE);
            if (floatingView != null) floatingView.setVisibility(View.GONE);

            LinearLayout panel = sidePanel(Lang.tr("เคอร์เซอร์เมาส์"), v -> {
                closeCursorSettings();
                if (menuView != null) menuView.setVisibility(View.VISIBLE);
                isMenuShown = true;
                updateEditModeUI();
            });
            LinearLayout card = new LinearLayout(ui());
            card.setOrientation(LinearLayout.VERTICAL);
            addSideScroll(panel, card);

            final List<Button> buttons = new ArrayList<>();
            card.addView(restLabel(Lang.tr("เคอร์เซอร์ปกติ")));
            addCursorChoice(card, buttons, "normal", "ค่าเดิมของแอป");
            card.addView(restLabel(Lang.tr("เคอร์เซอร์เคลื่อนไหว")));
            addCursorChoice(card, buttons, "click", "ดำ เด้งตอนคลิก");

            windowManager.addView(panel, sidePanelParams());
            cursorSetView = panel;
            bringCursorToFront();
            updateEditModeUI();
        } catch (Exception e) {
            Log.e("CURSOR", "openCursorSettings failed", e);
        }
    }

    private void addCursorChoice(LinearLayout card, List<Button> buttons, String style, String title) {
        final SharedPreferences cp = getSharedPreferences("MynovoCore", MODE_PRIVATE);
        final Button b = createSubMenuOption(Lang.tr(title), "#2E3447", null);
        b.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(40)));
        b.setTag(style);
        styleModeButton(b, style.equals(cp.getString("cursor_style", "normal")));
        b.setOnClickListener(v -> {
            cp.edit().putString("cursor_style", style).apply();
            for (Button other : buttons) styleModeButton(other, style.equals(other.getTag()));
            if (mouseController != null) {
                mouseController.reloadCursor();
                bringCursorToFront();
            }
        });
        buttons.add(b);
        card.addView(b);
    }

    // ===== [SIDE PANEL] one shared style for every settings window (same as "Add control") =====
    private static final int SIDE_PANEL_DP = 300;

    private LinearLayout sidePanel(String title, View.OnClickListener onClose) {
        LinearLayout panel = new LinearLayout(ui());
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dpToPx(8), dpToPx(4), dpToPx(8), dpToPx(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#151823"));
        bg.setStroke(dpToPx(1), Color.parseColor("#2E3447"));
        panel.setBackground(bg);

        LinearLayout header = new LinearLayout(ui());
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, dpToPx(4));

        TextView tv = new TextView(ui());
        tv.setText(title);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(15f);
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        header.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView x = new TextView(ui());
        x.setText("X");
        x.setTextColor(Color.parseColor("#8C92A4"));
        x.setTextSize(16f);
        x.setGravity(Gravity.CENTER);
        x.setPadding(dpToPx(12), dpToPx(6), dpToPx(6), dpToPx(6));
        x.setOnClickListener(onClose);
        header.addView(x);
        panel.addView(header);
        return panel;
    }

    // the content scrolls and takes all the height left under the header
    private void addSideScroll(LinearLayout panel, View content) {
        ScrollView sv = new ScrollView(ui());
        sv.setFillViewport(true);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        showScrollBar(sv);
        content.setPadding(content.getPaddingLeft(), content.getPaddingTop(), dpToPx(6), content.getPaddingBottom());
        sv.addView(content, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        panel.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    // full height, flush to the left edge
    private WindowManager.LayoutParams sidePanelParams() {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                dpToPx(SIDE_PANEL_DP), WindowManager.LayoutParams.MATCH_PARENT, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        return p;
    }

    private void createMenuWindow() {
        try {
            LinearLayout menuLayout = new LinearLayout(ui()) {
                @Override
                public boolean dispatchKeyEvent(KeyEvent event) {
                    if (handleKey(event)) return true;
                    return super.dispatchKeyEvent(event);
                }
            };
            menuLayout.setOrientation(LinearLayout.VERTICAL);
            menuLayout.setPadding(dpToPx(4), dpToPx(4), dpToPx(4), dpToPx(4));

            GradientDrawable menuBg = new GradientDrawable();
            menuBg.setColor(Color.parseColor("#DD161925"));
            menuBg.setCornerRadius(dpToPx(12));
            menuLayout.setBackground(windowBg());

            LinearLayout rowLayout = new LinearLayout(ui());
            rowLayout.setOrientation(LinearLayout.HORIZONTAL);
            rowLayout.setGravity(Gravity.CENTER);

            rowLayout.addView(createMenuImageButton(getDrawableId("btn_add", R.drawable.btn_b), v -> {
                if (isWaitingForKey) cancelKeyWait();
                menuView.setVisibility(View.GONE);
                showAddMenu();
                if (floatingView != null) floatingView.setVisibility(View.GONE);
                updateEditModeUI();
            }));

            rowLayout.addView(createMenuImageButton(getDrawableId("btn_config", R.drawable.btn_b), v -> {
                if (isWaitingForKey) cancelKeyWait();
                menuView.setVisibility(View.GONE);
                refreshFpsToggleButton(); // [FPS SYNC]
                iconSettingsView.setVisibility(View.VISIBLE);
                if (floatingView != null) floatingView.setVisibility(View.GONE);
                updateEditModeUI();
            }));

            rowLayout.addView(createMenuImageButton(getDrawableId("app_icon_b", R.drawable.btn_b), v -> {
                if (isWaitingForKey) cancelKeyWait();
                closeSubWindows();
                menuView.setVisibility(View.GONE);
                isMenuShown = false;
                if (floatingView != null) floatingView.setVisibility(View.VISIBLE);
                updateEditModeUI();
            }));

            rowLayout.addView(createMenuImageButton(
                    getDrawableId("btn_keyboard", R.drawable.btn_b),
                    v -> setTypingMode(true)));

            rowLayout.addView(createMenuImageButton(getDrawableId("btn_cloud", R.drawable.btn_b), v -> {
                if (isWaitingForKey) cancelKeyWait();
                menuView.setVisibility(View.GONE);
                cloudView.setVisibility(View.VISIBLE);
                if (floatingView != null) floatingView.setVisibility(View.GONE);
                updateEditModeUI();
            }));

            // gear button: show / hide the bottom replay bar (image: res/drawable/btn_gear2.png)
            rowLayout.addView(createMenuImageButton(getDrawableId("btn_gear2", R.drawable.btn_b), v -> {
                replayBarOpen = !replayBarOpen;
                syncButtonsVisibility();
            }, 9)); // bigger padding = the gear is drawn at the same size as the other icons

            menuLayout.addView(rowLayout);

            menuParams = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
            );
            menuParams.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            menuParams.y = 0;

            menuView = menuLayout;
            menuView.setVisibility(View.GONE);
            if (windowManager != null) windowManager.addView(menuView, menuParams);
        } catch (Exception e) {
            Log.e("OVERLAY", "createMenuWindow failed", e);
        }
    }

    private View createMenuImageButton(int imageResId, View.OnClickListener listener) {
        return createMenuImageButton(imageResId, listener, 2);
    }

    // [MENU TIGHT] the icon files have transparent borders, so the icons looked far apart: a negative margin pulls them
    // closer without shrinking them. padDp > 2 makes an icon that fills its whole file (btn_gear2) look as small as the others.
    private View createMenuImageButton(int imageResId, View.OnClickListener listener, int padDp) {
        ImageView imgBtn = new ImageView(ui());
        imgBtn.setImageResource(imageResId);
        imgBtn.setScaleType(ImageView.ScaleType.FIT_CENTER);
        imgBtn.setPadding(dpToPx(padDp), dpToPx(padDp), dpToPx(padDp), dpToPx(padDp));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dpToPx(54), dpToPx(54));
        params.setMargins(-dpToPx(7), 0, -dpToPx(7), 0);
        imgBtn.setLayoutParams(params);
        imgBtn.setOnClickListener(listener);
        return imgBtn;
    }

    private boolean isViewTouched(View view, float x, float y) {
        if (view == null || view.getVisibility() != View.VISIBLE) return false;
        int[] loc = new int[2];
        view.getLocationOnScreen(loc);
        return x >= loc[0] && x <= loc[0] + view.getWidth() &&
                y >= loc[1] && y <= loc[1] + view.getHeight();
    }

    private boolean isButtonHit(View container, float x, float y) {
        if (container == null || buttonsSoftHidden || container.getVisibility() != View.VISIBLE) return false;
        View close = container.findViewWithTag("BTN_CLOSE");
        if (close != null && isViewTouched(close, x, y)) return true;
        TextView tv = buttonTextViewMap.get(container);
        View inner = tv != null ? tv : container;
        int[] loc = new int[2];
        inner.getLocationOnScreen(loc);
        float r = Math.min(inner.getWidth(), inner.getHeight()) / 2f;
        float dx = x - (loc[0] + inner.getWidth() / 2f);
        float dy = y - (loc[1] + inner.getHeight() / 2f);
        return dx * dx + dy * dy <= r * r;
    }

    private long targetUiDownTime = 0;
    private boolean swallowMouseUp = false;

    private View findMouseLeftButton() {
        for (Map.Entry<View, Integer> e : buttonKeyMap.entrySet()) {
            Integer v = e.getValue();
            View b = e.getKey();
            if (v == null || b == null || idKeyCode(v) != 60001) continue;
            String tag = String.valueOf(b.getTag());
            if ("HIDE_MOUSE".equals(tag) || "MOUSE_LOCK".equals(tag) || "HOLD_CURSOR".equals(tag) || "DPAD".equals(tag)) continue;
            return b;
        }
        return null;
    }

    private void assignMouseLeftToPending() {
        if (pendingMappingButton == null) return;
        final int id = makeKeyId(60001, 0);
        for (Map.Entry<View, Integer> entry : buttonKeyMap.entrySet()) {
            if (entry.getKey() != pendingMappingButton && entry.getValue() != null
                    && entry.getValue() == id) {
                Toast.makeText(this, Lang.tr("Cannot assign a duplicate button!"), Toast.LENGTH_SHORT).show();
                cancelKeyWait();
                return;
            }
        }
        finishAssign(id, "");
    }

    private void setLeftClickButton(View container) {
        if (findFireButton() != null) {
            Toast.makeText(this, "มีปุ่มยิงใช้คลิกซ้ายอยู่แล้ว ลบปุ่มยิงก่อน", Toast.LENGTH_LONG).show();
            return;
        }
        if (isWaitingForKey) cancelKeyWait();
        final int id = makeKeyId(60001, 0);
        // move left click away from whichever button holds it now
        for (Map.Entry<View, Integer> e : new ArrayList<>(buttonKeyMap.entrySet())) {
            if (e.getKey() != container && e.getValue() != null && e.getValue() == id) {
                buttonKeyMap.remove(e.getKey());
                restoreLabel(e.getKey());
            }
        }
        buttonKeyMap.put(container, id);
        restoreLabel(container);
        savePresetToCloud();
        closeButtonSettings();
        updateEditModeUI();
    }

    // [EDIT XY PAD] edit mode: Y speed on the left of the view button, X speed on its right
    private View editXyView = null;   // Y (left)
    private View editXyView2 = null;  // X (right)
    private View editXyFor = null;

    private void removeEditXyPad() {
        if (editXyView != null) removeViewSafely(editXyView);
        if (editXyView2 != null) removeViewSafely(editXyView2);
        editXyView = null;
        editXyView2 = null;
        editXyFor = null;
    }

    private void syncEditXyPad() {
        View target = null;
        boolean show = !destroyed && !batchLoading && isMenuShown && isTargetInForeground && !isWaitingForKey
                && (addMenuView == null || addMenuView.getVisibility() != View.VISIBLE)
                && (iconSettingsView == null || iconSettingsView.getVisibility() != View.VISIBLE)
                && (cloudView == null || cloudView.getVisibility() != View.VISIBLE)
                && (buttonSettingsView == null || buttonSettingsView.getParent() == null)
                && (recView == null || recView.getParent() == null)
                && restSetView == null && crosshairSetView == null && cursorSetView == null && ratioPageView == null;
        if (show) {
            for (View b : mappingButtons) {
                if (b != null && "HIDE_MOUSE".equals(String.valueOf(b.getTag()))) { target = b; break; }
            }
        }
        if (target == null || windowManager == null) { removeEditXyPad(); return; }
        WindowManager.LayoutParams bp = (WindowManager.LayoutParams) target.getLayoutParams();
        if (bp == null) { removeEditXyPad(); return; }

        final int w = dpToPx(42), h = dpToPx(52), tuck = dpToPx(10); // tuck into the button's empty padding
        int[] scr = realScreenSize();
        int leftX = bp.x - w + tuck;
        int rightX = bp.x + bp.width - tuck;
        // at a screen edge there is no room on one side: put both columns on the other side
        if (leftX < 0) { leftX = rightX; rightX = leftX + w; }
        else if (rightX + w > scr[0]) { rightX = leftX; leftX = rightX - w; }
        int y = Math.max(0, Math.min(scr[1] - h, bp.y + bp.height / 2 - h / 2));

        try {
            if (editXyView != null && editXyView2 != null && editXyFor == target) {
                moveEditXyColumn(editXyView, leftX, y);
                moveEditXyColumn(editXyView2, rightX, y);
                return;
            }
            removeEditXyPad();
            editXyView = addEditXyColumn(target, 1, "Y", leftX, y, w, h);
            editXyView2 = addEditXyColumn(target, 0, "X", rightX, y, w, h);
            editXyFor = target;
            bringCursorToFront();
        } catch (Exception e) {
            Log.e("OVERLAY", "syncEditXyPad failed", e);
        }
    }

    private void moveEditXyColumn(View v, int x, int y) {
        WindowManager.LayoutParams p = (WindowManager.LayoutParams) v.getLayoutParams();
        if (p.x == x && p.y == y) return;
        p.x = x;
        p.y = y;
        windowManager.updateViewLayout(v, p);
    }

    private View addEditXyColumn(View target, int axis, String letter, int x, int y, int w, int h) {
        LinearLayout box = new LinearLayout(ui());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        // no background panel: only the arrows and the number, in a compact size
        LinearLayout col = (LinearLayout) createSensColumn(target, axis, letter);
        for (int i = 0; i < col.getChildCount(); i++) {
            TextView t = (TextView) col.getChildAt(i);
            t.setShadowLayer(dpToPx(3), 0, 0, Color.BLACK); // readable on bright scenes
            if (i == 1) { // the number
                t.setTextSize(10f);
                t.setPadding(0, 0, 0, 0);
            } else { // up / down
                t.setBackground(null);
                t.setTextSize(10f);
                t.setLayoutParams(new LinearLayout.LayoutParams(dpToPx(34), dpToPx(17)));
            }
        }
        box.addView(col);

        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        p.x = x;
        p.y = y;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        windowManager.addView(box, p);
        return box;
    }

    private boolean dispatchTouchToUi(float x, float y, int action) {
        markActivity(); // [REST]
        if (action == MotionEvent.ACTION_DOWN) {
            targetUiView = null;
            targetUiDownTime = android.os.SystemClock.uptimeMillis();
            if (isViewTouched(restView, x, y)) targetUiView = restView;
            else if (isViewTouched(warningDialogView, x, y)) targetUiView = warningDialogView;
            else if (isViewTouched(floatingView, x, y)) targetUiView = floatingView;
            // [TEXT] ให้เมาส์กดบันทึก และลากรูป/ข้อความได้
            else if (isViewTouched(screenSaveButton, x, y)) targetUiView = screenSaveButton;
            else if (screenDragMode && touchedScreenTextView(x, y) != null) targetUiView = touchedScreenTextView(x, y);
            else if (screenDragMode && isViewTouched(screenImageView, x, y)) targetUiView = screenImageView;
            else if (!isEditModeActive() && !webLocked() && isViewTouched(webFloat, x, y)) targetUiView = webFloat; // [WEB FLOAT]
            else if (isViewTouched(gifChooseView, x, y)) targetUiView = gifChooseView;
            else if (isViewTouched(restSetView, x, y)) targetUiView = restSetView;
            else if (isViewTouched(crosshairSetView, x, y)) targetUiView = crosshairSetView; // [AIM]
            else if (isViewTouched(cursorSetView, x, y)) targetUiView = cursorSetView;
            else if (isViewTouched(ratioPageView, x, y)) targetUiView = ratioPageView; // [16:9 PAGE]
            else if (isViewTouched(recView, x, y)) targetUiView = recView; // [REC] window
            else if (isViewTouched(replayBarView, x, y)) targetUiView = replayBarView; // [REC] bottom bar
            else if (!menuBarHidden() && isViewTouched(menuView, x, y)) targetUiView = menuView;
            else if (isViewTouched(addMenuView, x, y)) targetUiView = addMenuView;
            else if (isViewTouched(iconSettingsView, x, y)) targetUiView = iconSettingsView;
            else if (isViewTouched(cloudView, x, y)) targetUiView = cloudView;
            else if (isViewTouched(buttonSettingsView, x, y)) targetUiView = buttonSettingsView;
            else if (isViewTouched(editXyView, x, y)) targetUiView = editXyView; // [EDIT XY PAD]
            else if (isViewTouched(editXyView2, x, y)) targetUiView = editXyView2;
            else if (isEditModeActive()) {
                for (int i = mappingButtons.size() - 1; i >= 0; i--) {
                    View btn = mappingButtons.get(i);
                    if (isButtonHit(btn, x, y)) {
                        targetUiView = btn;
                        break;
                    }
                }
                if (targetUiView == null && !isWaitingForKey
                        && isViewTouched(editModeBackgroundView, x, y)) {
                    targetUiView = editModeBackgroundView;
                }
            }

            boolean quickSecondTap = targetUiView != null
                    && targetUiView == pendingMappingButton
                    && (android.os.SystemClock.uptimeMillis() - keyWaitStartTime) < DOUBLE_CLICK_TIME_DELTA;

            if (isWaitingForKey && pendingMappingButton != null
                    && !quickSecondTap
                    && (targetUiView == null || targetUiView == pendingMappingButton)) {
                targetUiView = null;
                assignMouseLeftToPending();
                swallowMouseUp = true;
                return true;
            }
        } else if (action == MotionEvent.ACTION_UP && swallowMouseUp && targetUiView == null) {
            swallowMouseUp = false;
            return true;
        }

        if (targetUiView != null) {
            int[] loc = new int[2];
            targetUiView.getLocationOnScreen(loc);
            float localX = x - loc[0];
            float localY = y - loc[1];

            long now = android.os.SystemClock.uptimeMillis();
            MotionEvent event = MotionEvent.obtain(targetUiDownTime != 0 ? targetUiDownTime : now, now, action, x, y, 0);
            event.setLocation(localX, localY);
            targetUiView.dispatchTouchEvent(event);
            event.recycle();

            if (action == MotionEvent.ACTION_UP) {
                targetUiView = null;
            }
            return true;
        }
        return false;
    }

    private void restoreLabel(View c) {
        TextView tv = buttonTextViewMap.get(c);
        if (tv == null) return;
        if ("FIRE".equals(String.valueOf(c.getTag())) && getDrawableId("btn_fire", 0) != 0) {
            tv.setText("");
            return;
        }
        Integer id = buttonKeyMap.get(c);
        if (id != null) { tv.setText(labelOfId(id)); return; }
        String type = c.getTag() != null ? c.getTag().toString() : "NORMAL";
        int dpadResId = getDrawableId("ic_dpad_blue", 0);
        if (type.equals("DPAD") && dpadResId != 0) {
            tv.setText("");
        } else {
            tv.setText(type.equals("DPAD") ? "JOY"
                    : type.equals("HIDE_MOUSE") ? "VIEW"
                    : type.equals("RAPID_FIRE") ? "RAPID"
                    : type.equals("MOUSE_LOCK") ? "LOCK"
                    : type.equals("HOLD_CURSOR") ? "HOLD"
                    : type.equals("FIRE") ? Lang.tr("Fire") : "?");
        }
    }

    // [GAME PAUSE FIX] While any overlay menu was open (edit mode), the menu window was made focusable all the time.
    // A focusable overlay takes the window focus away from the game, and the game (Free Fire) pauses its rendering
    // and animations until the menu closes. That is the "game stops" seen when starting a recording from the menu.
    // Now the focus is taken only while the app is really waiting for a key press (assigning a key / hotkey).
    private boolean waitingForAnyKey() {
        return isWaitingForKey || isWaitingToggleKey || dpadWaitSlot >= 0 || hkWait != 0;
    }

    private void syncKeyListening() {
        setListeningForKey(isEditModeActive() && waitingForAnyKey());
    }

    private void setListeningForKey(boolean listening) {
        try {
            if (menuView != null) {
                boolean currentlyFocusable = (menuParams.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0;
                if (listening == currentlyFocusable) {
                    if (listening) menuView.requestFocus();
                    return;
                }
                if (listening) {
                    menuParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                    // [MS_L FIX] a focusable window is touch-modal by default and swallows every click outside it
                    menuParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
                    menuParams.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
                            | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
                } else {
                    menuParams.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                }
                windowManager.updateViewLayout(menuView, menuParams);
                if (listening) menuView.requestFocus();
            }
        } catch (Exception e) {}
    }

    private void startKeyWait(final View container) {
        if ("FIRE".equals(container.getTag())) {
            Toast.makeText(this, Lang.tr("The fire button is locked to automatic left click"), Toast.LENGTH_SHORT).show();
            return;
        }

        if (isWaitingToggleKey) cancelToggleKeyWait();
        if (dpadWaitSlot >= 0) cancelDpadWait();

        if (isWaitingForKey && pendingMappingButton != null && pendingMappingButton != container) {
            cancelKeyWait();
        }

        if (cancelWaitingRunnable != null) handler.removeCallbacks(cancelWaitingRunnable);
        isWaitingForKey = true;
        keyWaitStartTime = android.os.SystemClock.uptimeMillis();
        pendingMappingButton = container;
        TextView tv = buttonTextViewMap.get(container);
        if (tv != null) tv.setText("...");

        syncKeyListening(); // [GAME PAUSE FIX] take window focus only while waiting for a key press

        cancelWaitingRunnable = () -> {
            if (isWaitingForKey && pendingMappingButton == container) cancelKeyWait();
        };
        handler.postDelayed(cancelWaitingRunnable, 10000);
    }

    private void cancelKeyWait() {
        if (cancelWaitingRunnable != null) handler.removeCallbacks(cancelWaitingRunnable);
        View c = pendingMappingButton;
        isWaitingForKey = false;
        pendingMappingButton = null;
        if (c != null) restoreLabel(c);
        syncKeyListening();
        if (c != null && c == hiddenNewButton) { // [1-TAP ADD] no key chosen -> remove it
            hiddenNewButton = null;
            View close = c.findViewWithTag("BTN_CLOSE");
            if (close != null) close.performClick();
        }
    }

    private String keyLabelOf(int keyCode) {
        if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9) {
            return String.valueOf((char) ('0' + (keyCode - KeyEvent.KEYCODE_0)));
        }
        if (keyCode >= KeyEvent.KEYCODE_A && keyCode <= KeyEvent.KEYCODE_Z) {
            return String.valueOf((char) ('A' + (keyCode - KeyEvent.KEYCODE_A)));
        }
        if (keyCode >= KeyEvent.KEYCODE_F1 && keyCode <= KeyEvent.KEYCODE_F12) {
            return "F" + (keyCode - KeyEvent.KEYCODE_F1 + 1);
        }

        switch (keyCode) {
            case 60001: return "MS_L";
            case 60002: return "MS_R";
            case KEY_MS_MID: return "MS_MID";
            case KEY_MS_BACK: return "MS_BACK";
            case KEY_MS_FWD: return "MS_FWD";
            case KEY_WHEEL_UP: return "WHL_UP";
            case KEY_WHEEL_DOWN: return "WHL_DN";
            case KeyEvent.KEYCODE_SPACE: return "SPACE";
            case KeyEvent.KEYCODE_ENTER: return "ENTER";
            case KeyEvent.KEYCODE_TAB: return "TAB";
            case KeyEvent.KEYCODE_ESCAPE: return "ESC";
        }

        String l = KeyEvent.keyCodeToString(keyCode);
        if (l.startsWith("KEYCODE_")) l = l.substring(8);
        return l;
    }

    private int makeKeyId(int keyCode, int scanCode) { return (scanCode << 16) | (keyCode & 0xFFFF); }
    private int idKeyCode(int id) { return id & 0xFFFF; }
    private int idScan(int id) { return id >>> 16; }

    private static final android.util.SparseArray<String> SCAN_LABELS = new android.util.SparseArray<>();
    static {
        String[] base = {
            "", "ESC", "1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "-", "=", "BKSP", "TAB",
            "Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P", "[", "]", "ENTER", "L_CTRL",
            "A", "S", "D", "F", "G", "H", "J", "K", "L", ";", "'", "`", "L_SHIFT", "\\",
            "Z", "X", "C", "V", "B", "N", "M", ",", ".", "/", "R_SHIFT", "NUM*", "L_ALT", "SPACE", "CAPS",
            "F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10",
            "NUMLK", "SCRLK", "NUM7", "NUM8", "NUM9", "NUM-", "NUM4", "NUM5", "NUM6", "NUM+",
            "NUM1", "NUM2", "NUM3", "NUM0", "NUM."
        };
        for (int i = 1; i < base.length; i++) SCAN_LABELS.put(i, base[i]);
        SCAN_LABELS.put(86, "<>");
        SCAN_LABELS.put(87, "F11");
        SCAN_LABELS.put(88, "F12");
        SCAN_LABELS.put(96, "NUM_ENT");
        SCAN_LABELS.put(97, "R_CTRL");
        SCAN_LABELS.put(98, "NUM/");
        SCAN_LABELS.put(99, "PRTSC");
        SCAN_LABELS.put(100, "R_ALT");
        SCAN_LABELS.put(102, "HOME");
        SCAN_LABELS.put(103, "UP");
        SCAN_LABELS.put(104, "PGUP");
        SCAN_LABELS.put(105, "LEFT");
        SCAN_LABELS.put(106, "RIGHT");
        SCAN_LABELS.put(107, "END");
        SCAN_LABELS.put(108, "DOWN");
        SCAN_LABELS.put(109, "PGDN");
        SCAN_LABELS.put(110, "INS");
        SCAN_LABELS.put(111, "DEL");
        SCAN_LABELS.put(119, "PAUSE");
        SCAN_LABELS.put(125, "L_WIN");
        SCAN_LABELS.put(126, "R_WIN");
        SCAN_LABELS.put(127, "MENU");
        for (int i = 0; i < 12; i++) SCAN_LABELS.put(183 + i, "F" + (13 + i));
    }

    private String labelOfId(int id) {
        int sc = idScan(id);
        int kc = idKeyCode(id);
        String l = (sc != 0) ? SCAN_LABELS.get(sc) : null;
        if (l != null) return l;
        if (kc == KeyEvent.KEYCODE_UNKNOWN && sc != 0) return "SC" + sc;
        return keyLabelOf(kc);
    }

    private boolean keyMatches(int id, KeyEvent e) {
        int sc1 = idScan(id);
        int sc2 = e.getScanCode();
        int kc1 = idKeyCode(id);
        int kc2 = e.getKeyCode();

        if (sc1 == 0 && sc2 == 0 && kc1 == KeyEvent.KEYCODE_UNKNOWN && kc2 == KeyEvent.KEYCODE_UNKNOWN) {
            return false;
        }

        if (sc1 != 0 && sc2 != 0) return sc1 == sc2;
        return kc1 == kc2;
    }

    // Returns the canonical W/A/S/D key code if this event is one of the configured walk keys, otherwise -1
    private int dpadKeyOf(KeyEvent e) {
        for (int i = 0; i < 4; i++) {
            if (keyMatches(dpadKeyIds[i], e)) return DPAD_CANON[i];
        }
        return -1;
    }

    private void saveDpadKeys() {
        try {
            SharedPreferences.Editor ed = getSharedPreferences("MynovoCore", MODE_PRIVATE).edit();
            for (int i = 0; i < 4; i++) ed.putInt("dpad_key_" + i, dpadKeyIds[i]);
            ed.apply();
        } catch (Exception ignored) {}
    }

    private String dpadKeysLabel() {
        return labelOfId(dpadKeyIds[0]) + " " + labelOfId(dpadKeyIds[1]) + " "
                + labelOfId(dpadKeyIds[2]) + " " + labelOfId(dpadKeyIds[3]);
    }

    private static final String[] DPAD_SLOT_NAMES = {"Up", "Left", "Down", "Right"};

    private void refreshDpadKeyButtons() {
        for (int i = 0; i < 4; i++) {
            Button b = btnDpadKey[i];
            if (b == null) continue;
            boolean waiting = dpadWaitSlot == i;
            b.setText(Lang.tr(DPAD_SLOT_NAMES[i]) + ": " + (waiting ? "..." : labelOfId(dpadKeyIds[i])));
            styleModeButton(b, waiting);
        }
    }

    private void startDpadWait(int slot) {
        if (isWaitingForKey) cancelKeyWait();
        if (isWaitingToggleKey) cancelToggleKeyWait();
        dpadWaitSlot = slot;
        refreshDpadKeyButtons();
        syncKeyListening(); // [GAME PAUSE FIX] take window focus only while waiting for a key press
        if (cancelDpadWaitRunnable != null) handler.removeCallbacks(cancelDpadWaitRunnable);
        cancelDpadWaitRunnable = this::cancelDpadWait;
        handler.postDelayed(cancelDpadWaitRunnable, 10000);
        Toast.makeText(this, Lang.tr("Press a key... (BACK = cancel)"), Toast.LENGTH_SHORT).show();
    }

    private void cancelDpadWait() {
        if (cancelDpadWaitRunnable != null) handler.removeCallbacks(cancelDpadWaitRunnable);
        cancelDpadWaitRunnable = null;
        dpadWaitSlot = -1;
        refreshDpadKeyButtons();
        syncKeyListening();
    }

    // Assign the pressed key to the walk slot we are waiting on. Duplicates are refused.
    private void assignDpadKey(KeyEvent e) {
        final int slot = dpadWaitSlot;
        if (slot < 0) return;
        if (e.getKeyCode() == KeyEvent.KEYCODE_UNKNOWN && e.getScanCode() == 0) {
            cancelDpadWait();
            return;
        }
        for (int i = 0; i < 4; i++) {
            if (i != slot && keyMatches(dpadKeyIds[i], e)) {
                Toast.makeText(this, Lang.tr("This key is used by the D-Pad (walk buttons)"), Toast.LENGTH_SHORT).show();
                cancelDpadWait();
                return;
            }
        }
        if (toggleBtnsKeyId != -1 && keyMatches(toggleBtnsKeyId, e)) {
            Toast.makeText(this, Lang.tr("This key is already the show/hide buttons hotkey"), Toast.LENGTH_SHORT).show();
            cancelDpadWait();
            return;
        }
        for (Integer v : buttonKeyMap.values()) {
            if (v != null && keyMatches(v, e)) {
                Toast.makeText(this, Lang.tr("This key is already used by another button"), Toast.LENGTH_SHORT).show();
                cancelDpadWait();
                return;
            }
        }
        // the D-Pad may be holding the old key: let go first so no direction stays stuck
        if (dPadController != null) dPadController.release();
        dpadKeyIds[slot] = makeKeyId(e.getKeyCode(), e.getScanCode());
        saveDpadKeys();
        cancelDpadWait();
        Toast.makeText(this, Lang.tr("Walk key changed"), Toast.LENGTH_SHORT).show();
    }

    private void resetDpadKeys() {
        if (dPadController != null) dPadController.release();
        for (int i = 0; i < 4; i++) dpadKeyIds[i] = makeKeyId(DPAD_CANON[i], DPAD_DEFAULT_SC[i]);
        saveDpadKeys();
        cancelDpadWait();
        Toast.makeText(this, Lang.tr("Walk keys reset to W A S D"), Toast.LENGTH_SHORT).show();
    }

    // ===== [FLASH TAP] on/off for the D-Pad =====

    private void refreshFlashTapButtons() {
        if (btnFlashOn != null) styleModeButton(btnFlashOn, flashTapOn);
        if (btnFlashOff != null) styleModeButton(btnFlashOff, !flashTapOn);
    }

    private void setFlashTap(boolean on) {
        flashTapOn = on;
        try {
            getSharedPreferences("MynovoCore", MODE_PRIVATE).edit()
                    .putBoolean("flash_tap", on).apply();
        } catch (Exception ignored) {}
        if (dPadController != null) {
            dPadController.release(); // let go of the keys first so no direction stays stuck
            dPadController.setFlashTap(on);
        }
        refreshFlashTapButtons();
    }

    // Walk-key section of the D-Pad button settings
    // ===== [DPAD SPEED] walk button speed (1 = slow ... 10 = fastest) =====
    private String dpadSpeedText(int level) {
        String tag = level >= DPadController.MAX_SPEED_LEVEL ? " (MAX)"
                : level == DPadController.DEFAULT_SPEED_LEVEL ? " (" + Lang.tr("Default") + ")" : "";
        return Lang.tr("ความเร็วปุ่มเดิน: ") + level + " / " + DPadController.MAX_SPEED_LEVEL + tag;
    }

    private void setDpadSpeed(int level) {
        dpadSpeedLevel = Math.max(DPadController.MIN_SPEED_LEVEL, Math.min(DPadController.MAX_SPEED_LEVEL, level));
        if (dPadController != null) dPadController.setSpeedLevel(dpadSpeedLevel);
        try {
            getSharedPreferences("MynovoCore", MODE_PRIVATE).edit()
                    .putInt("dpad_speed", dpadSpeedLevel).apply();
        } catch (Exception ignored) {}
    }

    private void addDpadSpeedSettings(LinearLayout layout) {
        final int min = DPadController.MIN_SPEED_LEVEL;
        final int max = DPadController.MAX_SPEED_LEVEL;
        final TextView tv = createSettingsLabel(dpadSpeedText(dpadSpeedLevel));
        layout.addView(tv);

        LinearLayout row = new LinearLayout(ui());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        final SeekBar bar = new SeekBar(ui());
        bar.setMax(max - min);
        bar.setProgress(dpadSpeedLevel - min);
        bar.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                setDpadSpeed(min + progress);
                tv.setText(dpadSpeedText(dpadSpeedLevel));
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });

        TextView minus = createStepButton("-");
        minus.setOnClickListener(v -> { bar.setProgress(Math.max(0, bar.getProgress() - 1)); savePresetToCloud(); });
        TextView plus = createStepButton("+");
        plus.setOnClickListener(v -> { bar.setProgress(Math.min(bar.getMax(), bar.getProgress() + 1)); savePresetToCloud(); });

        row.addView(minus);
        row.addView(bar);
        row.addView(plus);
        layout.addView(row);

        Button reset = createSubMenuOption(Lang.tr("รีเซ็ตความเร็ว"), "#2E3447", v ->
                bar.setProgress(DPadController.DEFAULT_SPEED_LEVEL - min));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(40));
        rlp.setMargins(dpToPx(4), dpToPx(4), dpToPx(4), dpToPx(3));
        reset.setLayoutParams(rlp);
        layout.addView(reset);
    }

    private void addDpadKeySettings(LinearLayout layout) {
        addDpadSpeedSettings(layout); // [DPAD SPEED]
        // [DPAD RADIUS] ระยะลากจากกึ่งกลาง เป็น % ของขนาดปุ่มเดิน
        addIntRow(layout, "รัศมีการลาก (%): ", 10, 150, dpadRadiusPct, v -> {
            dpadRadiusPct = v;
            if (dPadController != null) dPadController.setRadiusRatio(v / 100f);
            getSharedPreferences("MynovoCore", MODE_PRIVATE).edit().putInt("dpad_radius", v).apply();
        });
        layout.addView(createSettingsLabel(Lang.tr("Walk keys (D-Pad)")));
        LinearLayout row1 = cloudRow();
        LinearLayout row2 = cloudRow();
        int[] order = {0, 2, 1, 3}; // up, down / left, right
        for (int k = 0; k < 4; k++) {
            final int slot = order[k];
            Button b = createSubMenuOption("", "#2E3447", v -> startDpadWait(slot));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dpToPx(44), 1f);
            lp.setMargins(dpToPx(4), dpToPx(3), dpToPx(4), dpToPx(3));
            b.setLayoutParams(lp);
            btnDpadKey[slot] = b;
            (k < 2 ? row1 : row2).addView(b);
        }
        layout.addView(row1);
        layout.addView(row2);
        Button reset = createSubMenuOption(Lang.tr("Reset to W A S D"), "#2E3447", v -> {
            resetDpadKeys();
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(44));
        rlp.setMargins(dpToPx(4), dpToPx(6), dpToPx(4), dpToPx(3));
        reset.setLayoutParams(rlp);
        layout.addView(reset);
        refreshDpadKeyButtons();

        // [FLASH TAP] opposite keys (A+D / W+S): the key pressed last wins instantly
        layout.addView(createSettingsLabel(Lang.tr("Flash Tap (last key wins)")));
        LinearLayout flashRow = cloudRow();
        btnFlashOn = createSubMenuOption(Lang.tr("On"), "#2E3447", v -> setFlashTap(true));
        btnFlashOff = createSubMenuOption(Lang.tr("Off"), "#2E3447", v -> setFlashTap(false));
        flashRow.addView(btnFlashOn);
        flashRow.addView(btnFlashOff);
        layout.addView(flashRow);
        refreshFlashTapButtons();
    }

    private boolean isKeyMapped(KeyEvent e) {
        for (Integer v : buttonKeyMap.values()) {
            if (v != null && keyMatches(v, e)) return true;
        }
        return false;
    }

    private void finishAssign(int id, String extra) {
        if (cancelWaitingRunnable != null) handler.removeCallbacks(cancelWaitingRunnable);
        String keyLabel = labelOfId(id);
        TextView tv = buttonTextViewMap.get(pendingMappingButton);
        if (tv != null) tv.setText(keyLabel);
        buttonKeyMap.put(pendingMappingButton, id);
        if (hiddenNewButton != null && hiddenNewButton == pendingMappingButton) {
            hiddenNewButton.setVisibility(View.VISIBLE);
            hiddenNewButton = null;
        }
        isWaitingForKey = false;
        pendingMappingButton = null;
        updateEditModeUI();
        savePresetToCloud();
    }

    private static final int MAX_BUTTONS_PER_KEY = 4;

    private boolean isUniqueOnlyKey(int keyCode, int scanCode) {
        if (keyCode == KeyEvent.KEYCODE_SPACE || scanCode == 57) return true;
        if (keyCode == 60001 || keyCode == 60002 || keyCode == KEY_MS_MID
                || keyCode == KEY_MS_BACK || keyCode == KEY_MS_FWD
                || keyCode == KEY_WHEEL_UP || keyCode == KEY_WHEEL_DOWN) return true;
        if (scanCode >= 183 && scanCode <= 194) return true;
        return false;
    }

    private boolean isKeyAllowedForButton(View btn, KeyEvent ev) {
        if (toggleBtnsKeyId != -1 && keyMatches(toggleBtnsKeyId, ev)) {
            Toast.makeText(this, Lang.tr("This key is already the show/hide buttons hotkey"), Toast.LENGTH_SHORT).show();
            return false;
        }

        if (fireRapidKeyId != -1 && keyMatches(fireRapidKeyId, ev)) {
            Toast.makeText(this, "คีย์นี้ใช้เป็นปุ่มแตะรัวอยู่", Toast.LENGTH_SHORT).show();
            return false;
        }

        if (holdCursorKeyId != -1 && keyMatches(holdCursorKeyId, ev)) {
            Toast.makeText(this, Lang.tr("This key is used to unlock the mouse"), Toast.LENGTH_SHORT).show();
            return false;
        }

        // [REC] the recording hotkeys cannot be reused by a button
        if ((recKeyId != -1 && keyMatches(recKeyId, ev)) || (replayKeyId != -1 && keyMatches(replayKeyId, ev))) {
            Toast.makeText(this, Lang.tr("This key is used by a recording hotkey"), Toast.LENGTH_SHORT).show();
            return false;
        }

        boolean isWASD = dpadKeyOf(ev) != -1;
        String btnType = btn.getTag() != null ? btn.getTag().toString() : "NORMAL";

        if (!"DPAD".equals(btnType) && isWASD) {
            Toast.makeText(this, Lang.tr("Cannot assign! This key is used by the D-Pad (walk buttons)"), Toast.LENGTH_SHORT).show();
            return false;
        }

        int limit = isUniqueOnlyKey(ev.getKeyCode(), ev.getScanCode()) ? 1 : MAX_BUTTONS_PER_KEY;
        int used = 0;
        for (Map.Entry<View, Integer> entry : buttonKeyMap.entrySet()) {
            if (entry.getKey() != btn && entry.getValue() != null && keyMatches(entry.getValue(), ev)) {
                used++;
            }
        }
        if (used >= limit) {
            Toast.makeText(this, limit == 1
                    ? Lang.tr("This key cannot be assigned twice!")
                    : Lang.tr("This key can be assigned to at most ") + MAX_BUTTONS_PER_KEY + Lang.tr(" buttons"),
                    Toast.LENGTH_SHORT).show();
            return false;
        }
        return true;
    }

    private void assignKeyToPending(KeyEvent e) {
        if (!isWaitingForKey || pendingMappingButton == null) return;
        int kc = e.getKeyCode();

        if (!isKeyAllowedForButton(pendingMappingButton, e)) {
            cancelKeyWait();
            return;
        }

        int sc = e.getScanCode();
        int id = makeKeyId(kc, sc);
        finishAssign(id, "");
    }

    // [NO ESC BACK] ESC from the keyboard never acts as "Back" while the game is in front.
    // It still works as a mappable button. The phone's own Back button is not affected (scancode is not 1).
    public boolean handleKey(KeyEvent event) {
        boolean handled = handleKeyInner(event);
        boolean isEsc = event.getKeyCode() == KeyEvent.KEYCODE_ESCAPE
                || (event.getKeyCode() == KeyEvent.KEYCODE_BACK && event.getScanCode() == 1);
        return handled || (isEsc && !destroyed && isTargetInForeground);
    }

    private boolean handleKeyInner(KeyEvent event) {
        if (destroyed) return false;

        // [REST] ปุ่มคีย์บอร์ดนับเป็นการใช้งาน และปลุกจอ
        markActivity();
        if (restView != null) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) hideRestScreen();
            return true;
        }

        // [ESC fix] some devices/ROMs (e.g. Samsung/DeX) convert the real keyboard's ESC into KEYCODE_BACK
        // but the scancode is still 1 -> convert it back to ESC so an ESC button can be assigned
        // (the system Back button has a scancode other than 1 / its source is not a keyboard, so it is not converted)
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK
                && event.getScanCode() == 1
                && (event.getSource() & android.view.InputDevice.SOURCE_KEYBOARD)
                    == android.view.InputDevice.SOURCE_KEYBOARD) {
            event = new KeyEvent(event.getDownTime(), event.getEventTime(),
                    event.getAction(), KeyEvent.KEYCODE_ESCAPE,
                    event.getRepeatCount(), event.getMetaState(),
                    event.getDeviceId(), 1, event.getFlags(), event.getSource());
        }

        // [URUME] ส่งทุกปุ่มให้ตัวการ์ตูน
        if (urume != null) urume.onKey(event.getScanCode(), event.getAction() == KeyEvent.ACTION_DOWN);

        int keyCode = event.getKeyCode();
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            // [RIGHT CLICK ASSIGN] with the system cursor shown, a right click can arrive as a BACK from the mouse
            boolean fromMouse = (event.getSource() & android.view.InputDevice.SOURCE_MOUSE)
                    == android.view.InputDevice.SOURCE_MOUSE;
            if (fromMouse && isWaitingForKey && pendingMappingButton != null) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) assignMouseRightToPending();
                return true;
            }
            if (hkWait != 0) { // [REC]
                if (event.getAction() == KeyEvent.ACTION_DOWN) cancelHkWait();
                return true;
            }
            if (dpadWaitSlot >= 0) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) cancelDpadWait();
                return true;
            }
            if (isWaitingToggleKey) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) cancelToggleKeyWait();
                return true;
            }
            if (isWaitingForKey) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) cancelKeyWait();
                return true;
            }
            return false;
        }

        boolean isDown = (event.getAction() == KeyEvent.ACTION_DOWN);
        boolean isUp = (event.getAction() == KeyEvent.ACTION_UP);

        // Waiting for a new walk (D-Pad) key
        if (dpadWaitSlot >= 0) {
            if (isDown && event.getRepeatCount() == 0) assignDpadKey(event);
            return true;
        }

        // Waiting for a key for the "show/hide buttons" hotkey
        if (isWaitingToggleKey) {
            if (isDown && event.getRepeatCount() == 0) assignToggleKey(event);
            return true;
        }

        // [REC] waiting for a recording hotkey
        if (hkWait != 0) {
            if (isDown && event.getRepeatCount() == 0) assignHkKey(event);
            return true;
        }

        // [REC] recording hotkeys: record start/stop, save the last clip
        if (recKeyId != -1 && keyMatches(recKeyId, event)) {
            if (isDown && event.getRepeatCount() == 0 && !isEditModeActive() && isTargetInForeground
                    && !tapDebounced(0x7100 + event.getKeyCode())) {
                toggleRecording();
            }
            return true;
        }

        // instant replay key: first press turns it on, next press saves the last clip
        if (replayKeyId != -1 && keyMatches(replayKeyId, event)) {
            if (isDown && event.getRepeatCount() == 0 && !isEditModeActive() && isTargetInForeground
                    && !tapDebounced(0x7200 + event.getKeyCode())) {
                if (rec().isReplayOn()) saveReplayNow();
                else toggleReplay();
            }
            return true;
        }

        // Hotkey pressed -> short press: show/hide all buttons (as before).
        // Holding it for LOGO_HIDE_HOLD_MS (0.5 s): hide the logo AND all buttons together.
        if (toggleBtnsKeyId != -1 && keyMatches(toggleBtnsKeyId, event)) {
            if (isDown && event.getRepeatCount() == 0) {
                toggleKeyLongPressFired = false;
                handler.removeCallbacks(toggleKeyLongPressRunnable);
                handler.postDelayed(toggleKeyLongPressRunnable, LOGO_HIDE_HOLD_MS);
            } else if (isUp) {
                handler.removeCallbacks(toggleKeyLongPressRunnable);
                if (!toggleKeyLongPressFired && !isEditModeActive()
                        && isTargetInForeground && !tapDebounced(0x7000 + event.getKeyCode())) {
                    toggleButtonsHidden();
                }
                toggleKeyLongPressFired = false;
            }
            return true;
        }

        if (fireRapidKeyId != -1 && keyMatches(fireRapidKeyId, event)) {
            View fire = findFireButton();
            if (fire != null && Boolean.TRUE.equals(buttonFireRapidMap.get(fire))) {
                if (isUp) rapidStop(fire);
                else if (isDown && event.getRepeatCount() == 0 && !isEditModeActive() && isTargetInForeground)
                    rapidStart(fire);
                return true;
            }
        }

        // [HOLD CURSOR] key set in the View button settings
        if (holdCursorKeyId != -1 && keyMatches(holdCursorKeyId, event)) {
            if (isUp) setHoldCursor(false);
            else if (isDown && event.getRepeatCount() == 0 && !isEditModeActive() && isTargetInForeground)
                setHoldCursor(true);
            return true;
        }

        int dpadKey = dpadKeyOf(event);
        if (dpadKey != -1) {
            if (!isEditModeActive()) {
                if (dPadController != null) {
                    // [lag fix] do not feed key-repeat into the D-Pad again and again (held state is already set on down)
                    if (isUp || (isDown && event.getRepeatCount() == 0)) {
                        dPadController.onKeyEvent(dpadKey, isDown);
                    }
                    return true;
                }
            }
        }

        if (isUp) {
            boolean h = false;
            for (Map.Entry<View, Integer> en : buttonKeyMap.entrySet()) {
                Integer v = en.getValue();
                if (v != null && keyMatches(v, event)
                        && "HOLD_CURSOR".equals(String.valueOf(en.getKey().getTag()))) {
                    setHoldCursor(false);
                    h = true;
                    break;
                }
            }
            for (Map.Entry<View, Integer> en : buttonKeyMap.entrySet()) {
                Integer v = en.getValue();
                if (v != null && keyMatches(v, event)
                        && "RAPID_FIRE".equals(String.valueOf(en.getKey().getTag()))) {
                    rapidRelease(en.getKey());
                    h = true;
                }
            }
            for (Map.Entry<View, Integer> en : buttonKeyMap.entrySet()) {
                Integer v = en.getValue();
                if (v != null && keyMatches(v, event)) {
                    Integer hp = tapHeldPtr.remove(en.getKey());
                    if (hp != null) { delayedRelease(en.getKey(), hp); h = true; }
                }
            }
            if (h) return true;
        }

        if (!isDown) return isWaitingForKey;

        if (isWaitingForKey && pendingMappingButton != null) {
            assignKeyToPending(event);
            return true;
        }

        if (event.getRepeatCount() > 0) return isKeyMapped(event);

        boolean handled = false;
        for (Map.Entry<View, Integer> entry : new ArrayList<>(buttonKeyMap.entrySet())) {
            Integer v = entry.getValue();
            if (v != null && keyMatches(v, event)) {
                View b = entry.getKey();
                String tag = String.valueOf(b.getTag());

                if ("HOLD_CURSOR".equals(tag)) {
                    if (!isEditModeActive() && isTargetInForeground) setHoldCursor(true);
                    handled = true;
                    continue;
                }

                if ("HIDE_MOUSE".equals(tag)) {
                    if (!isEditModeActive()) toggleViewModeFromKey();
                    handled = true;
                    continue;
                }

                if ("MOUSE_LOCK".equals(tag)) {
                    if (!isEditModeActive()) toggleMouseLock();
                    handled = true;
                    continue;
                }

                if ("RAPID_FIRE".equals(tag)) {
                    if (!isEditModeActive() && isTargetInForeground) rapidPress(b);
                    handled = true;
                    continue;
                }

                if ("NORMAL".equals(tag)) {
                    Integer cur = tapHeldPtr.get(b);
                    if (cur == null || !TouchSimulator.isHeld(cur)) {
                        int[] l = new int[2];
                        b.getLocationOnScreen(l);
                        int hptr = allocTapPtr();
                        tapHeldPtr.put(b, hptr);
                        delayedPress(b, hptr, l[0] + b.getWidth() / 2, l[1] + b.getHeight() / 2);
                    }
                    handled = true;
                    continue;
                }

                int baseKey = event.getScanCode() != 0 ? 1000 + event.getScanCode() : keyCode;
                if (tapDebounced(baseKey * 31 + System.identityHashCode(b))) { handled = true; continue; }

                int[] loc = new int[2];
                b.getLocationOnScreen(loc);
                int ptr = TAP_PTR_BASE + (tapPtrCounter++ % TAP_PTR_POOL);
                delayedClick(b, ptr, loc[0] + b.getWidth() / 2, loc[1] + b.getHeight() / 2);
                handled = true;
            }
        }
        return handled;
    }

    private boolean hasViewKeyAssigned() {
        for (Map.Entry<View, Integer> e : buttonKeyMap.entrySet()) {
            View b = e.getKey();
            if (e.getValue() != null && b != null) {
                String tag = String.valueOf(b.getTag());
                if ("HIDE_MOUSE".equals(tag) || "MOUSE_LOCK".equals(tag)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void toggleViewModeFromKey() {
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastViewToggleTime < 50) return;
        lastViewToggleTime = now;
        toggleMouseLock();
    }

    private boolean tapDebounced(int keyCode) {
        long now = android.os.SystemClock.uptimeMillis();
        Long last = lastTapAt.get(keyCode);
        if (last != null && now - last < 150) return true;
        lastTapAt.put(keyCode, now);
        return false;
    }

    // [fix build error] MouseController may not have setSteadiness(int).
    // Call it through reflection so this file compiles either way; if the method is missing it is skipped.
    private void applySteadiness(int level) {
        if (mouseController == null) return;
        try {
            mouseController.getClass().getMethod("setSteadiness", int.class)
                    .invoke(mouseController, level);
        } catch (Throwable ignored) {}
    }

    private void applyViewSettingsFromButton() {
        if (mouseController == null) return;
        for (View b : mappingButtons) {
            if (b == null) continue;
            String tag = String.valueOf(b.getTag());
            if ("HIDE_MOUSE".equals(tag)) {
                int[] loc = new int[2];
                b.getLocationOnScreen(loc);
                mouseController.setTargetButtonPosition(
                        loc[0] + b.getWidth() / 2f,
                        loc[1] + b.getHeight() / 2f);
                Float sx = buttonSensXMap.get(b);
                Float sy = buttonSensYMap.get(b);
                Float syd = buttonSensYDownMap.get(b); // [Y-DOWN]
                Boolean sydOn = buttonSensYDownOnMap.get(b);
                float syUp = sy != null ? sy : 1f;
                boolean sepDown = sydOn != null && sydOn && syd != null; // ปิดสวิตช์ = ลงใช้ค่าเดียวกับขึ้น
                mouseController.setViewSensitivity(sx != null ? sx : 1f, syUp, sepDown ? syd : syUp);
                Integer hz = buttonHzMap.get(b);
                mouseController.setViewHz(hz != null ? hz : 250);
                Integer st = buttonSteadyMap.get(b);
                applySteadiness(st != null ? st : 0);
                float[] fc = flickCfg(b);
                mouseController.setViewFlickAccel(vipOk() && fc[0] > 0.5f); // [VIP] บิต
                mouseController.setLockMaxV(fc[1]);
                mouseController.setBitParams(0.8f, fc[3], 4f);
                mouseController.setViewDamping(fc[12], fc[13]);
                mouseController.setBitSensitivity(fc[14], fc[15]);
                mouseController.setOffsetCorrection(fc[16] > 0.5f, (int) fc[17], fc[18] / 1000f, fc[19]);
                mouseController.setStraightCorrectionXY(
                        fc[6] > 0.5f, fc[7], fc[8],
                        fc[9] > 0.5f, fc[10], fc[11]);
                mouseController.setFreefireSensitivity(fc[20] > 0.5f);
                mouseController.setFreefireCounterAccel(vipOk() ? fc[21] : 6f); // [VIP]
                mouseController.setFreefireAntiViewFreezing(fc[22] > 0.5f);
                return;
            }
        }
    }

    private TextView createStepButton(String text) {
        TextView t = new TextView(ui());
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(22f);
        t.setGravity(Gravity.CENTER);
        t.setLayoutParams(new LinearLayout.LayoutParams(dpToPx(40), dpToPx(40)));
        return t;
    }

    // โหมดบิต: ช่อง X/Y เดิมจะปรับค่าของระบบบิต (cfg[14], cfg[15]) แยกจากค่าของโหมดคงที่
    private final Map<String, Runnable> sensRefreshers = new HashMap<>();

    private float getViewSens(View c, int axis) {
        if (axis < 2 && vipOk() && flickCfg(c)[0] > 0.5f) return flickCfg(c)[14 + axis];
        Float v = (axis == 0 ? buttonSensXMap : (axis == 1 ? buttonSensYMap : buttonSensYDownMap)).get(c);
        if (v == null && axis == 2) v = buttonSensYMap.get(c);
        return v != null ? v : 1.0f;
    }

    private void putViewSens(View c, int axis, float v) {
        if (axis < 2 && vipOk() && flickCfg(c)[0] > 0.5f) flickCfg(c)[14 + axis] = v;
        else (axis == 0 ? buttonSensXMap : (axis == 1 ? buttonSensYMap : buttonSensYDownMap)).put(c, v);
    }

    private void addSensRow(LinearLayout layout, final View container, final boolean isX) {
        addSensRow(layout, container, isX ? 0 : 1);
    }

    // axis: 0 = X, 1 = Y ขึ้น, 2 = Y ลง  [Y-DOWN]
    private void addSensRow(LinearLayout layout, final View container, final int axis) {
        final float MIN = 0.01f, MAX = 10.0f;
        final String name = axis == 0 ? Lang.tr("X axis speed: ")
                : (axis == 1 ? "\u2191 " + Lang.tr("Y axis speed: ") : "\u2193 " + Lang.tr("Y axis speed: "));
        float cur = getViewSens(container, axis);
        cur = Math.max(MIN, Math.min(MAX, cur));

        final TextView tv = createSettingsLabel(name + String.format(java.util.Locale.US, "%.2f", cur));
        layout.addView(tv);

        LinearLayout row = new LinearLayout(ui());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        final SeekBar bar = new SeekBar(ui());
        bar.setMax(Math.round((MAX - MIN) * 100f));
        bar.setProgress(Math.round((cur - MIN) * 100f));
        bar.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float v = MIN + progress / 100f;
                tv.setText(name + String.format(java.util.Locale.US, "%.2f", v));
                putViewSens(container, axis, v);
                applyViewSettingsFromButton();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) { savePresetToCloud(); }
        });

        TextView minus = createStepButton("-");
        minus.setOnClickListener(v -> {
            bar.setProgress(Math.max(0, bar.getProgress() - 1));
            savePresetToCloud();
        });
        TextView plus = createStepButton("+");
        plus.setOnClickListener(v -> {
            bar.setProgress(Math.min(bar.getMax(), bar.getProgress() + 1));
            savePresetToCloud();
        });

        sensRefreshers.put("row" + axis, () -> {
            float v = Math.max(MIN, Math.min(MAX, getViewSens(container, axis)));
            bar.setProgress(Math.round((v - MIN) * 100f));
            tv.setText(name + String.format(java.util.Locale.US, "%.2f", v));
        });

        row.addView(minus);
        row.addView(bar);
        row.addView(plus);
        layout.addView(row);
    }

    private View createSensColumn(final View container, final int axis, final String letter) {
        final float MIN = 0.01f, MAX = 10.0f, STEP = 0.01f;
        final float[] cur = { Math.max(MIN, Math.min(MAX, getViewSens(container, axis))) };

        LinearLayout col = new LinearLayout(ui());
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);

        final TextView tv = new TextView(ui());
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(16f);
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, dpToPx(4), 0, dpToPx(4));
        final Runnable show = () -> tv.setText(letter + " " + String.format(java.util.Locale.US, "%.2f", cur[0]));
        show.run();

        final Runnable apply = () -> {
            cur[0] = Math.max(MIN, Math.min(MAX, Math.round(cur[0] * 1000f) / 1000f));
            putViewSens(container, axis, cur[0]);
            show.run();
            applyViewSettingsFromButton();
        };

        sensRefreshers.put("col" + axis, () -> {
            cur[0] = Math.max(MIN, Math.min(MAX, getViewSens(container, axis)));
            show.run();
        });

        col.addView(createHoldStepButton("\u25B2", +STEP, cur, apply));
        col.addView(tv);
        col.addView(createHoldStepButton("\u25BC", -STEP, cur, apply));
        return col;
    }

    // a step button that repeats while it is held down
    private TextView createHoldStepButton(String glyph, final float delta, final float[] cur, final Runnable apply) {
        final TextView b = new TextView(ui());
        b.setText(glyph);
        b.setTextColor(Color.WHITE);
        b.setTextSize(16f);
        b.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.parseColor("#2E3447"));
        g.setCornerRadius(dpToPx(8));
        b.setBackground(g);
        b.setLayoutParams(new LinearLayout.LayoutParams(dpToPx(64), dpToPx(38)));

        final int[] held = { 0 };
        final Runnable repeat = new Runnable() {
            @Override public void run() {
                held[0]++;
                // after ~1 s of holding, move 5x faster so large changes are still quick
                cur[0] += held[0] > 14 ? delta * 5f : delta;
                apply.run();
                handler.postDelayed(this, 70);
            }
        };
        b.setOnTouchListener((v, ev) -> {
            switch (ev.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    held[0] = 0;
                    cur[0] += delta;
                    apply.run();
                    handler.postDelayed(repeat, 380);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    handler.removeCallbacks(repeat);
                    savePresetToCloud();
                    return true;
            }
            return true;
        });
        return b;
    }

    // [Y-DOWN] สวิตช์เปิด/ปิด แกน Y ลงแยก (ปิด = ลงใช้ค่าเดียวกับขึ้น เหมือนเดิม)
    private void addYDownSettings(LinearLayout layout, final View container) {
        layout.addView(createSettingsLabel("\u2193 Y axis down - separate speed"));
        LinearLayout modeRow = new LinearLayout(ui());
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setGravity(Gravity.CENTER);
        final Button btnOff = createSubMenuOption(Lang.tr("Off"), "#2E3447", null);
        final Button btnOn = createSubMenuOption(Lang.tr("On"), "#2E3447", null);
        modeRow.addView(btnOff);
        modeRow.addView(btnOn);
        layout.addView(modeRow);

        final LinearLayout group = new LinearLayout(ui());
        group.setOrientation(LinearLayout.VERTICAL);
        addSensRow(group, container, 2);
        layout.addView(group);

        final Runnable refresh = () -> {
            Boolean o = buttonSensYDownOnMap.get(container);
            boolean on = o != null && o;
            styleModeButton(btnOff, !on);
            styleModeButton(btnOn, on);
            group.setVisibility(on ? View.VISIBLE : View.GONE);
        };
        btnOff.setOnClickListener(v -> {
            buttonSensYDownOnMap.put(container, false); refresh.run(); applyViewSettingsFromButton(); savePresetToCloud();
        });
        btnOn.setOnClickListener(v -> {
            buttonSensYDownOnMap.put(container, true); refresh.run(); applyViewSettingsFromButton(); savePresetToCloud();
        });
        refresh.run();
    }

    private String hzLabel(int hz) {
        return hz == 0 ? Lang.tr("Frame sync (0)") : String.valueOf(hz);
    }

    private void addHzRow(LinearLayout layout, final View container) {
        // 0 = frame sync: send once per display frame (Choreographer) instead of a fixed Hz
        final int[] STEPS = {0, 125, 250, 500, 1000};
        Integer saved = buttonHzMap.get(container);
        int want = saved != null ? saved : 250;
        int curIdx = 2;
        for (int i = 0; i < STEPS.length; i++) {
            if (STEPS[i] == want) curIdx = i;
        }
        final String name = Lang.tr("Send rate (Hz): ");

        final TextView tv = createSettingsLabel(name + hzLabel(STEPS[curIdx]));
        layout.addView(tv);

        LinearLayout row = new LinearLayout(ui());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        final SeekBar bar = new SeekBar(ui());
        bar.setMax(STEPS.length - 1);
        bar.setProgress(curIdx);
        bar.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int hz = STEPS[progress];
                tv.setText(name + hzLabel(hz));
                buttonHzMap.put(container, hz);
                applyViewSettingsFromButton();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) { savePresetToCloud(); }
        });

        TextView minus = createStepButton("-");
        minus.setOnClickListener(v -> {
            bar.setProgress(Math.max(0, bar.getProgress() - 1));
            savePresetToCloud();
        });
        TextView plus = createStepButton("+");
        plus.setOnClickListener(v -> {
            bar.setProgress(Math.min(bar.getMax(), bar.getProgress() + 1));
            savePresetToCloud();
        });

        row.addView(minus);
        row.addView(bar);
        row.addView(plus);
        layout.addView(row);
    }

    private interface FloatCb { void on(float v); }

    private String fmtNum(float v) {
        return String.format(java.util.Locale.US, "%.2f", v).replaceAll("\\.?0+$", "");
    }

    private void styleModeButton(Button b, boolean selected) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.parseColor(selected ? "#8BE9FD" : "#2E3447"));
        g.setCornerRadius(dpToPx(8));
        b.setBackground(g);
        b.setTextColor(selected ? Color.parseColor("#1B1E2E") : Color.WHITE);
    }

    // [VIP] Flick mode: Constant / Bit. Constant is free for everyone; Bit is VIP only.
    // Non-VIP users always see (and use) Constant; the Bit button shows a VIP toast.
    private void addFlickSettings(LinearLayout layout, final View container,
                                  final LinearLayout constExtra) {
        final float[] cfg = flickCfg(container);
        layout.addView(createSettingsLabel(Lang.tr("Flick mode") + (vipOk() ? "" : "  VIP(Bit)")));

        LinearLayout modeRow = new LinearLayout(ui());
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setGravity(Gravity.CENTER);
        final Button btnConst = createSubMenuOption(Lang.tr("Constant"), "#2E3447", null);
        final Button btnBit = createSubMenuOption(Lang.tr("Bit"), "#2E3447", null);
        modeRow.addView(btnConst);
        modeRow.addView(btnBit);
        layout.addView(modeRow);

        final LinearLayout bitGroup = new LinearLayout(ui());
        bitGroup.setOrientation(LinearLayout.VERTICAL);

        final Runnable refresh = () -> {
            // not VIP = show the mode that is really in use (Constant)
            boolean bit = vipOk() && cfg[0] > 0.5f;
            styleModeButton(btnConst, !bit);
            styleModeButton(btnBit, bit);
            bitGroup.setVisibility(bit ? View.VISIBLE : View.GONE);
            constExtra.setVisibility(View.VISIBLE);
        };
        // Constant: everyone can use it
        btnConst.setOnClickListener(v -> {
            cfg[0] = 0f; refresh.run(); for (Runnable r : sensRefreshers.values()) r.run(); applyViewSettingsFromButton(); savePresetToCloud();
        });
        // Bit: VIP only
        btnBit.setOnClickListener(v -> {
            if (!vipOk()) { toastVipOnly(); return; }
            cfg[0] = 1f; refresh.run(); for (Runnable r : sensRefreshers.values()) r.run(); applyViewSettingsFromButton(); savePresetToCloud();
        });
        refresh.run();
    }

    // แก้ไขค่าชดเชย (ระบบบิต): [16]=เปิด [17]=แกน [18]=ความชัน x1000 [19]=จุดตัด
    private void addCorrectionSettings(LinearLayout layout, final View container) {
        final float[] cfg = flickCfg(container);
        layout.addView(createSettingsLabel("แก้ไขค่าชดเชย (ระบบบิต)"));

        LinearLayout onRow = new LinearLayout(ui());
        onRow.setOrientation(LinearLayout.HORIZONTAL);
        onRow.setGravity(Gravity.CENTER);
        final Button btnOff = createSubMenuOption(Lang.tr("Off"), "#2E3447", null);
        final Button btnOn = createSubMenuOption(Lang.tr("On"), "#2E3447", null);
        onRow.addView(btnOff);
        onRow.addView(btnOn);
        layout.addView(onRow);

        final LinearLayout group = new LinearLayout(ui());
        group.setOrientation(LinearLayout.VERTICAL);
        LinearLayout axisRow = new LinearLayout(ui());
        axisRow.setOrientation(LinearLayout.HORIZONTAL);
        axisRow.setGravity(Gravity.CENTER);
        final Button[] axis = {
                createSubMenuOption("X", "#2E3447", null),
                createSubMenuOption("Y", "#2E3447", null),
                createSubMenuOption("X+Y", "#2E3447", null)};
        for (Button b : axis) axisRow.addView(b);
        group.addView(axisRow);
        addNumberRow(group, "ความชัน", 5f, 15f, cfg[18],
                v -> { cfg[18] = v; applyViewSettingsFromButton(); });
        addNumberRow(group, "จุดตัด", 0.5f, 3f, cfg[19],
                v -> { cfg[19] = v; applyViewSettingsFromButton(); });
        layout.addView(group);

        final Runnable refresh = () -> {
            boolean on = cfg[16] > 0.5f;
            styleModeButton(btnOff, !on);
            styleModeButton(btnOn, on);
            for (int i = 0; i < axis.length; i++) styleModeButton(axis[i], (int) cfg[17] == i);
            group.setVisibility(on ? View.VISIBLE : View.GONE);
        };
        final Runnable commit = () -> { refresh.run(); applyViewSettingsFromButton(); savePresetToCloud(); };
        btnOff.setOnClickListener(v -> { cfg[16] = 0f; commit.run(); });
        btnOn.setOnClickListener(v -> { cfg[16] = 1f; commit.run(); });
        for (int i = 0; i < axis.length; i++) {
            final int mode = i;
            axis[i].setOnClickListener(v -> { cfg[17] = mode; commit.run(); });
        }
        refresh.run();
    }

    // Straight line correction (View button): X axis and Y axis are configured separately.
    // X axis = nearly horizontal drags, Y axis = nearly vertical drags (each has its own on/off, angle, strength)
    // [VIP] non-VIP users cannot turn it On.
    // Free Fire: กันมุมมองค้าง / Premium Sensitivity / Counter acceleration
    private void addFreefireSettings(LinearLayout layout, final View container) {
        final float[] cfg = flickCfg(container);
        addFreefireSwitch(layout, cfg, "Freefire prevent view freezing", 22, null);

        final LinearLayout group = new LinearLayout(ui());
        group.setOrientation(LinearLayout.VERTICAL);
        addFreefireSwitch(layout, cfg, "Freefire Premium Sensitivity", 20, group);
        if (vipOk()) {
            addNumberRow(group, "Counter acceleration (high = heavy)", 1f, 12f, cfg[21], 0.5f,
                    v -> { cfg[21] = v; applyViewSettingsFromButton(); });
        } else {
            group.addView(createSettingsLabel("Counter acceleration  VIP"));
        }
        layout.addView(group);
    }

    private void addFreefireSwitch(LinearLayout layout, final float[] cfg, String title,
                                   final int index, final View dependent) {
        layout.addView(createSettingsLabel(title));
        LinearLayout row = new LinearLayout(ui());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        final Button btnOff = createSubMenuOption(Lang.tr("Off"), "#2E3447", null);
        final Button btnOn = createSubMenuOption(Lang.tr("On"), "#2E3447", null);
        row.addView(btnOff);
        row.addView(btnOn);
        layout.addView(row);

        final Runnable refresh = () -> {
            boolean on = cfg[index] > 0.5f;
            styleModeButton(btnOff, !on);
            styleModeButton(btnOn, on);
            if (dependent != null) dependent.setVisibility(on ? View.VISIBLE : View.GONE);
        };
        btnOff.setOnClickListener(v -> {
            cfg[index] = 0f; refresh.run(); applyViewSettingsFromButton(); savePresetToCloud();
        });
        btnOn.setOnClickListener(v -> {
            cfg[index] = 1f; refresh.run(); applyViewSettingsFromButton(); savePresetToCloud();
        });
        refresh.run();
    }

    private void addStraightLineSettings(LinearLayout layout, final View container) {
        final float[] cfg = flickCfg(container);
        layout.addView(createSettingsLabel(Lang.tr("Straight line correction")
                + (vipOk() ? "" : "  VIP")));
        addStraightLineAxis(layout, cfg, Lang.tr("X axis - horizontal line"), 6, 7, 8);
        addStraightLineAxis(layout, cfg, Lang.tr("Y axis - vertical line"), 9, 10, 11);
    }

    private void addStraightLineAxis(LinearLayout layout, final float[] cfg, String title,
                                     final int iOn, final int iAng, final int iStr) {
        layout.addView(createSettingsLabel(title));

        LinearLayout modeRow = new LinearLayout(ui());
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setGravity(Gravity.CENTER);
        final Button btnOff = createSubMenuOption(Lang.tr("Off"), "#2E3447", null);
        final Button btnOn = createSubMenuOption(Lang.tr("On"), "#2E3447", null);
        modeRow.addView(btnOff);
        modeRow.addView(btnOn);
        layout.addView(modeRow);

        final LinearLayout group = new LinearLayout(ui());
        group.setOrientation(LinearLayout.VERTICAL);
        addNumberRow(group, Lang.tr("Max angle to correct (degrees)"), 1f, 45f, cfg[iAng],
                v -> { cfg[iAng] = v; applyViewSettingsFromButton(); });
        addNumberRow(group, Lang.tr("Strength (0 = none, 1 = full)"), 0f, 1f, cfg[iStr],
                v -> { cfg[iStr] = v; applyViewSettingsFromButton(); });
        layout.addView(group);

        final Runnable refresh = () -> {
            boolean on = vipOk() && cfg[iOn] > 0.5f;
            styleModeButton(btnOff, !on);
            styleModeButton(btnOn, on);
            group.setVisibility(on ? View.VISIBLE : View.GONE);
        };
        btnOff.setOnClickListener(v -> {
            cfg[iOn] = 0f; refresh.run(); applyViewSettingsFromButton(); savePresetToCloud();
        });
        btnOn.setOnClickListener(v -> {
            if (!vipOk()) { toastVipOnly(); return; }
            cfg[iOn] = 1f; refresh.run(); applyViewSettingsFromButton(); savePresetToCloud();
        });
        refresh.run();
    }

    private void addNumberRow(LinearLayout parent, String name, final float min, final float max,
                              float cur, final FloatCb cb) {
        float range = max - min;
        addNumberRow(parent, name, min, max, cur, range <= 1.5f ? 0.05f : (range <= 25f ? 0.25f : 1f), cb);
    }

    // [STEP BUTTONS] "-" on the left, "+" on the right of the number box; the label always shows the current value
    private void addNumberRow(LinearLayout parent, final String name, final float min, final float max,
                              float cur, final float step, final FloatCb cb) {
        final String rangeTxt = "  [" + fmtNum(min) + " - " + fmtNum(max) + "]";
        final TextView tvName = createSettingsLabel(name + rangeTxt + "  =  " + fmtNum(Math.max(min, Math.min(max, cur))));
        parent.addView(tvName);

        final EditText et = new EditText(ui());
        et.setText(fmtNum(cur));
        et.setTextColor(Color.WHITE);
        et.setTextSize(14f);
        et.setSingleLine(true);
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        et.setImeOptions(EditorInfo.IME_ACTION_DONE);
        et.setPadding(dpToPx(12), dpToPx(8), dpToPx(12), dpToPx(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#151823"));
        bg.setCornerRadius(dpToPx(8));
        bg.setStroke(dpToPx(1), Color.parseColor("#44496B"));
        et.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dpToPx(140),
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dpToPx(10);
        et.setLayoutParams(lp);

        final Runnable commit = () -> {
            try {
                float v = Float.parseFloat(et.getText().toString().trim());
                v = Math.max(min, Math.min(max, v));
                cb.on(v);
                tvName.setText(name + rangeTxt + "  =  " + fmtNum(v));
            } catch (NumberFormatException ignored) {}
        };
        final Runnable finish = () -> {
            commit.run();
            try {
                float v = Float.parseFloat(et.getText().toString().trim());
                et.setText(fmtNum(Math.max(min, Math.min(max, v))));
            } catch (NumberFormatException ignored) {}
            savePresetToCloud();
        };

        et.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { commit.run(); }
        });
        et.setOnEditorActionListener((tv, actionId, ev) -> {
            finish.run();
            et.clearFocus();
            setSettingsFocusable(false);
            return true;
        });
        et.setOnFocusChangeListener((v, has) -> { if (!has) finish.run(); });
        et.setOnTouchListener((v, ev) -> {
            if (ev.getAction() == MotionEvent.ACTION_DOWN) {
                setSettingsFocusable(true);
                et.post(et::requestFocus);
            }
            return false;
        });

        // - [ number ] +
        final View.OnClickListener stepClick = new View.OnClickListener() {
            @Override public void onClick(View b) {
                float v;
                try { v = Float.parseFloat(et.getText().toString().trim()); }
                catch (NumberFormatException e) { v = min; }
                v += "+".equals(String.valueOf(b.getTag())) ? step : -step;
                v = Math.round(v * 1000f) / 1000f; // avoid 0.30000001 drift
                v = Math.max(min, Math.min(max, v));
                et.setText(fmtNum(v)); // the TextWatcher applies the value and updates the label
                savePresetToCloud();
            }
        };
        LinearLayout box = new LinearLayout(ui());
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        TextView minus = createNumStepButton("-", stepClick);
        TextView plus = createNumStepButton("+", stepClick);
        lp.leftMargin = dpToPx(6);
        lp.rightMargin = dpToPx(6);
        et.setGravity(Gravity.CENTER);
        et.setLayoutParams(lp);
        box.addView(minus);
        box.addView(et);
        box.addView(plus);
        parent.addView(box, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private TextView createNumStepButton(String sign, View.OnClickListener l) {
        TextView t = createStepButton(sign);
        t.setTag(sign);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.parseColor("#2E3447"));
        g.setCornerRadius(dpToPx(8));
        t.setBackground(g);
        t.setOnClickListener(l);
        return t;
    }

    private void setSettingsFocusable(boolean on) {
        // [KB] while typing a number in a settings field, the keyboard must be released to the system, otherwise typing fails
        settingsTextEditing = on;
        updateKbGrab();
        try {
            if (buttonSettingsView == null || buttonSettingsParams == null
                    || buttonSettingsView.getParent() == null) return;
            if (on) {
                buttonSettingsParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                buttonSettingsParams.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN;
            } else {
                buttonSettingsParams.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            }
            windowManager.updateViewLayout(buttonSettingsView, buttonSettingsParams);
        } catch (Exception ignored) {}
    }

    private interface IntCb { void on(int v); }

    private void addIntRow(LinearLayout layout, final String name, final int min, final int max,
                           int cur, final IntCb cb) {
        cur = Math.max(min, Math.min(max, cur));
        final TextView tv = createSettingsLabel(name + cur);
        layout.addView(tv);

        LinearLayout row = new LinearLayout(ui());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        final SeekBar bar = new SeekBar(ui());
        bar.setMax(max - min);
        bar.setProgress(cur - min);
        bar.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                int v = min + progress;
                tv.setText(name + v);
                cb.on(v);
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) { savePresetToCloud(); }
        });

        TextView minus = createStepButton("-");
        minus.setOnClickListener(v -> { bar.setProgress(Math.max(0, bar.getProgress() - 1)); savePresetToCloud(); });
        TextView plus = createStepButton("+");
        plus.setOnClickListener(v -> { bar.setProgress(Math.min(bar.getMax(), bar.getProgress() + 1)); savePresetToCloud(); });

        row.addView(minus);
        row.addView(bar);
        row.addView(plus);
        layout.addView(row);
    }

    private void bringCursorToFront() {
        if (batchLoading) return;
        if (mouseController != null) mouseController.bringCursorToFront();
    }

    // [HOLD CURSOR] show the cursor only while the key is held, then go back to view mode
    private boolean holdCursorActive = false;

    private void setHoldCursor(boolean down) {
        if (mouseController == null) return;
        if (down) {
            if (!holdCursorActive && mouseController.isMouseActive()) { // view mode, cursor hidden
                toggleMouseLock();
                holdCursorActive = !mouseController.isMouseActive();
            }
        } else if (holdCursorActive) {
            holdCursorActive = false;
            if (!mouseController.isMouseActive()) toggleMouseLock();
        }
    }

    private void toggleMouseLock() {
        if (isTypingMode) return;
        holdCursorActive = false; // any other mode change cancels a pending "go back"
        userChangedMouseMode = true; // [CURSOR ON ENTRY] the user chose the mode, never auto-override it
        stopRecoil();
        releaseAllTapHolds();
        if (dPadController != null) dPadController.release();
        stopAllRapidTaps();
        TouchSimulator.releaseTouch();
        mouseLeftToken = 0;
        if (mouseController == null) return;

        boolean willLock = !mouseController.isMouseActive();
        if (willLock) {
            applyViewSettingsFromButton();
            closeSubWindows();
            isMenuShown = false;
            if (menuView != null) menuView.setVisibility(View.GONE);
            if (floatingView != null) floatingView.setVisibility(View.VISIBLE);
            updateEditModeUI();
        }

        mouseController.toggleMouseMode();
        isMouseMode = mouseController.isMouseActive();
    }

    // Always-visible scroll bar for ScrollViews (the Android default hides it until you scroll)
    private void showScrollBar(android.widget.ScrollView sv) {
        sv.setVerticalScrollBarEnabled(true);
        sv.setScrollbarFadingEnabled(false);
        sv.setScrollBarStyle(View.SCROLLBARS_INSIDE_OVERLAY);
        sv.setScrollBarSize(dpToPx(4));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            GradientDrawable thumb = new GradientDrawable();
            thumb.setColor(Color.parseColor("#8BE9FD"));
            thumb.setCornerRadius(dpToPx(4));
            thumb.setSize(dpToPx(4), dpToPx(40));
            sv.setVerticalScrollbarThumbDrawable(thumb);

            GradientDrawable track = new GradientDrawable();
            track.setColor(Color.parseColor("#2E3447"));
            track.setCornerRadius(dpToPx(4));
            track.setSize(dpToPx(4), dpToPx(4));
            sv.setVerticalScrollbarTrackDrawable(track);
        }
    }

    private void createAddMenuWindow() {
        try {
            LinearLayout addMenuLayout = new LinearLayout(ui());
            addMenuLayout.setOrientation(LinearLayout.VERTICAL);
            addMenuLayout.setPadding(dpToPx(4), dpToPx(4), dpToPx(4), dpToPx(4));

            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.parseColor("#151823"));
            bg.setCornerRadius(0); // [LAYOUT FIX] มุมเหลี่ยม ไม่โค้งมน
            bg.setStroke(dpToPx(1), Color.parseColor("#2E3447"));
            addMenuLayout.setBackground(bg);

            LinearLayout headerLayout = new LinearLayout(ui());
            headerLayout.setOrientation(LinearLayout.HORIZONTAL);
            headerLayout.setGravity(Gravity.CENTER_VERTICAL);
            headerLayout.setPadding(0, 0, 0, dpToPx(4));

            LinearLayout titleContainer = new LinearLayout(ui());
            titleContainer.setOrientation(LinearLayout.VERTICAL);
            titleContainer.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));

            TextView tvTitle = new TextView(ui());
            tvTitle.setText(Lang.tr("Add control"));
            tvTitle.setTextColor(Color.WHITE);
            tvTitle.setTextSize(15f);
            tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
            titleContainer.addView(tvTitle);
            headerLayout.addView(titleContainer);

            TextView btnClose = new TextView(ui());
            btnClose.setText("X");
            btnClose.setTextColor(Color.parseColor("#8C92A4"));
            btnClose.setTextSize(16f);
            btnClose.setGravity(Gravity.CENTER);
            btnClose.setPadding(dpToPx(6), dpToPx(6), dpToPx(6), dpToPx(6));
            btnClose.setOnClickListener(v -> {
                if (isWaitingForKey) cancelKeyWait();
                addMenuView.setVisibility(View.GONE);
                menuView.setVisibility(View.GONE);
                menuView.setVisibility(View.VISIBLE);
                // [LOGO FIX] the main menu is open again, so the state must say so (the logo watchdog relies on it)
                isMenuShown = true;
                updateEditModeUI();
            });
            headerLayout.addView(btnClose);
            addMenuLayout.addView(headerLayout);

            int defaultCenterX = (int)(maxScreenWidth / 2f) - dpToPx(80);
            int defaultCenterY = (int)(maxScreenHeight / 2f) - dpToPx(80);

            // [LAYOUT FIX] ScrollView ธรรมดา กินพื้นที่ที่เหลือทั้งหมดด้วย weight=1 (แถบนี้สูงเต็มจอแล้ว)
            android.widget.ScrollView sv = new android.widget.ScrollView(ui());
            sv.setFillViewport(true);
            sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
            showScrollBar(sv);
            LinearLayout rows = new LinearLayout(ui());
            rows.setOrientation(LinearLayout.VERTICAL);
            rows.setPadding(0, 0, dpToPx(6), 0); // keep the scroll bar off the card edge
            sv.addView(rows, new android.widget.ScrollView.LayoutParams(
                    android.widget.ScrollView.LayoutParams.MATCH_PARENT,
                    android.widget.ScrollView.LayoutParams.WRAP_CONTENT));

            rows.addView(createButtonRow(
                Lang.tr("ปุ่มแตะ"), 0, v -> addNewMappingButton("NORMAL", defaultCenterX, defaultCenterY, false, -1, true),
                Lang.tr("ปุ่มเดิน"), 1, v -> {
                    if (dPadController != null) return;
                    addNewMappingButton("DPAD", defaultCenterX, defaultCenterY, false, -1, true);
                }
            ));

            rows.addView(createButtonRow(
                Lang.tr("ล็อคเมาส์"), 2, v -> addNewMappingButton("HIDE_MOUSE", defaultCenterX, defaultCenterY, false, -1, true),
                Lang.tr("Rapid tap"), 3, v -> addNewMappingButton("RAPID_FIRE", defaultCenterX, defaultCenterY, false, -1, true)
            ));

            // Fire button only (the Swipe card was removed); the right slot stays empty
            rows.addView(createButtonRow(
                Lang.tr("ปุ่มยิง"), 4, v -> {
                    int fireKeyId = makeKeyId(60001, 0);
                    addNewMappingButton("FIRE", defaultCenterX, defaultCenterY, false, fireKeyId, true);
                },
                null, 0, null
            ));

            // [RECOIL MOVED] the recoil panel (ON/OFF, drag up/down, strength) now lives in the FIRE button's settings page

            addMenuLayout.addView(sv, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

            addMenuView = addMenuLayout;
            // Flush to the left edge of the screen (LAYOUT_IN_SCREEN + NO_LIMITS + cutout ALWAYS)
            // [LAYOUT FIX] สูงเต็มจอ ชิดบน-ล่าง
            addMenuParams = new WindowManager.LayoutParams(
                    dpToPx(210), WindowManager.LayoutParams.MATCH_PARENT, overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            addMenuParams.gravity = Gravity.TOP | Gravity.START;
            addMenuParams.x = 0; addMenuParams.y = 0;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                addMenuParams.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            }
            addMenuView.setVisibility(View.GONE);
            windowManager.addView(addMenuView, addMenuParams);
        } catch (Exception e) {
            Log.e("OVERLAY", "createAddMenuWindow failed", e);
        }
    }

    private void showAddMenu() {
        if (addMenuView == null) return;
        try {
            if (addMenuView.getParent() != null) windowManager.removeView(addMenuView);
            windowManager.addView(addMenuView, addMenuParams);
        } catch (Exception ignored) {}
        addMenuView.setVisibility(View.VISIBLE);
        bringCursorToFront();
    }

    private LinearLayout createButtonRow(String text1, int iconRes1, View.OnClickListener l1, String text2, int iconRes2, View.OnClickListener l2) {
        LinearLayout row = new LinearLayout(ui());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowParams.setMargins(0, dpToPx(3), 0, dpToPx(3));
        row.setLayoutParams(rowParams);
        row.addView(createSingleMenuCard(text1, iconRes1, l1));
        if (text2 == null) {
            View spacer = new View(ui());
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, dpToPx(72), 1.0f);
            sp.setMargins(dpToPx(3), 0, dpToPx(3), 0);
            spacer.setLayoutParams(sp);
            row.addView(spacer);
        } else {
            row.addView(createSingleMenuCard(text2, iconRes2, l2));
        }
        return row;
    }

    private View createSingleMenuCard(String title, int iconType, View.OnClickListener listener) {
        LinearLayout card = new LinearLayout(ui());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setPadding(dpToPx(4), dpToPx(6), dpToPx(4), dpToPx(6));

        // มุมเหลี่ยม เส้นขอบบาง และเปลี่ยนสีตอนกด
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(Color.parseColor("#1B1F2D"));
        normal.setStroke(dpToPx(1), Color.parseColor("#2E3447"));
        GradientDrawable pressed = new GradientDrawable();
        pressed.setColor(Color.parseColor("#22304F"));
        pressed.setStroke(dpToPx(2), Color.parseColor("#4F8CFF"));
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, pressed);
        states.addState(new int[]{}, normal);
        card.setBackground(states);

        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(0, dpToPx(72), 1.0f);
        cardParams.setMargins(dpToPx(3), 0, dpToPx(3), 0);
        card.setLayoutParams(cardParams);

        ImageView ivIcon = new ImageView(ui());
        // ใช้รูปเดียวกับตัวปุ่มจริง / ไม่มีไฟล์รูป = ไอคอนเส้น
        final String[] iconNames = {"btn_circle_outline", "ic_dpad_blue", "btn_fps_eye", "btn_rapid", "btn_fire"};
        int iconRes = iconNames[iconType].isEmpty() ? 0 : getDrawableId(iconNames[iconType], 0);
        if (iconRes != 0) {
            ivIcon.setImageResource(iconRes);
            ivIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        } else {
            ivIcon.setImageDrawable(createMenuIcon(iconType));
        }
        card.addView(ivIcon, new LinearLayout.LayoutParams(dpToPx(34), dpToPx(34)));

        TextView tvLabel = new TextView(ui());
        tvLabel.setText(title);
        tvLabel.setTextColor(Color.WHITE);
        tvLabel.setTextSize(11f);
        tvLabel.setGravity(Gravity.CENTER);
        tvLabel.setSingleLine(true);
        tvLabel.setPadding(0, dpToPx(5), 0, 0);
        card.addView(tvLabel);

        card.setOnClickListener(listener);
        return card;
    }

    // ไอคอนเส้นสไตล์เดียวกันทั้งหมด (พิกัด 24x24): 0=แตะ 1=เดิน 2=ล็อคเมาส์ 3=แตะรัว 4=ยิง
    private android.graphics.drawable.Drawable createMenuIcon(final int type) {
        return new android.graphics.drawable.Drawable() {
            private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

            @Override
            public void draw(android.graphics.Canvas c) {
                android.graphics.Rect b = getBounds();
                c.save();
                c.translate(b.left, b.top);
                c.scale(b.width() / 24f, b.height() / 24f);
                p.setColor(Color.parseColor("#7FAAFF"));
                p.setStyle(android.graphics.Paint.Style.STROKE);
                p.setStrokeWidth(1.6f);
                p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                if (type == 0) { // เป้าแตะ
                    c.drawCircle(12, 12, 9, p);
                    p.setStyle(android.graphics.Paint.Style.FILL);
                    c.drawCircle(12, 12, 3.5f, p);
                } else if (type == 1) { // ลูกศรสี่ทิศ
                    c.drawLine(12, 3, 12, 21, p);
                    c.drawLine(3, 12, 21, 12, p);
                    c.drawLines(new float[]{9, 6, 12, 3, 12, 3, 15, 6,
                            9, 18, 12, 21, 12, 21, 15, 18,
                            6, 9, 3, 12, 3, 12, 6, 15,
                            18, 9, 21, 12, 21, 12, 18, 15}, p);
                } else if (type == 2) { // ดวงตา
                    android.graphics.Path eye = new android.graphics.Path();
                    eye.moveTo(2, 12);
                    eye.quadTo(12, 2, 22, 12);
                    eye.quadTo(12, 22, 2, 12);
                    c.drawPath(eye, p);
                    c.drawCircle(12, 12, 3, p);
                } else if (type == 3) { // สายฟ้า
                    android.graphics.Path bolt = new android.graphics.Path();
                    bolt.moveTo(13, 2);
                    bolt.lineTo(5, 14);
                    bolt.lineTo(11, 14);
                    bolt.lineTo(10, 22);
                    bolt.lineTo(19, 10);
                    bolt.lineTo(13, 10);
                    bolt.close();
                    c.drawPath(bolt, p);
                } else { // กระสุน
                    c.rotate(45, 12, 12);
                    android.graphics.Path bullet = new android.graphics.Path();
                    bullet.moveTo(8, 18);
                    bullet.lineTo(8, 9);
                    bullet.quadTo(8, 4, 12, 2);
                    bullet.quadTo(16, 4, 16, 9);
                    bullet.lineTo(16, 18);
                    bullet.close();
                    c.drawPath(bullet, p);
                    c.drawLine(8, 21.5f, 16, 21.5f, p);
                }
                c.restore();
            }

            @Override public void setAlpha(int alpha) { p.setAlpha(alpha); }
            @Override public void setColorFilter(android.graphics.ColorFilter f) { p.setColorFilter(f); }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    private void updateDpadButtonsSize() {
        for (View container : mappingButtons) {
            if (container != null && "DPAD".equals(container.getTag())) {
                int mainSize = dpadSize;
                int padding = dpToPx(10);
                int containerSize = mainSize + (padding * 2);

                WindowManager.LayoutParams lp = (WindowManager.LayoutParams) container.getLayoutParams();
                if (lp != null) {
                    // [SIZE FROM CENTER] ย่อ/ขยายรอบจุดกลางปุ่ม ไม่ให้ไหลไปมุมซ้ายบน
                    float cx = lp.x + lp.width / 2f;
                    float cy = lp.y + lp.height / 2f;
                    lp.width = containerSize;
                    lp.height = containerSize;
                    lp.x = Math.round(cx - containerSize / 2f);
                    lp.y = Math.round(cy - containerSize / 2f);
                    try {
                        windowManager.updateViewLayout(container, lp);
                    } catch (Exception ignored) {}
                }

                if (container instanceof FrameLayout) {
                    FrameLayout fl = (FrameLayout) container;
                    for (int i = 0; i < fl.getChildCount(); i++) {
                        View child = fl.getChildAt(i);
                        if (child instanceof TextView || "DPAD_IMG".equals(child.getTag())) {
                            FrameLayout.LayoutParams flp = (FrameLayout.LayoutParams) child.getLayoutParams();
                            flp.width = mainSize;
                            flp.height = mainSize;
                            child.setLayoutParams(flp);
                        }
                    }
                }
            }
        }
    }

    // ===== [SHOW TAPS] dots at the positions the app is touching =====
    private TapDotsView tapDotsView = null;
    private WindowManager tapDotsWm = null;

    private boolean showTapsEnabled() {
        return getSharedPreferences("MynovoSettings", MODE_PRIVATE).getBoolean("show_taps", false);
    }

    private void updateTapDots() {
        if (destroyed || !overlayBuilt || windowManager == null || !showTapsEnabled()) {
            removeTapDots();
            return;
        }
        if (tapDotsView != null && tapDotsWm == windowManager && tapDotsView.getParent() != null) return;
        removeTapDots();
        TapDotsView v = new TapDotsView(ui(), dpToPx(10));
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.alpha = 0.45f; // above 0.8 Android 12+ blocks touches passing through
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        if (Build.VERSION.SDK_INT >= 30) lp.setFitInsetsTypes(0);
        try {
            windowManager.addView(v, lp);
            tapDotsView = v;
            tapDotsWm = windowManager;
            TouchSimulator.setTouchListener(v);
        } catch (Exception e) {
            Log.w("TAPS", "add dots failed: " + e);
        }
    }

    private void removeTapDots() {
        if (tapDotsView == null) return;
        TouchSimulator.setTouchListener(null);
        try { tapDotsWm.removeView(tapDotsView); } catch (Exception ignored) {}
        tapDotsView = null;
        tapDotsWm = null;
    }

    private static class TapDotsView extends View implements TouchSimulator.TouchListener {
        private static final long LINGER_MS = 150; // keeps very short taps visible
        private final android.graphics.Paint paint =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        // pointer id -> {x, y, release time (0 = still down)}
        private final HashMap<Integer, float[]> dots = new HashMap<>();
        private final HashMap<Integer, Long> released = new HashMap<>();
        private final float radius;

        TapDotsView(Context c, float radius) {
            super(c);
            this.radius = radius;
            paint.setColor(Color.WHITE);
        }

        @Override public void onTouches(int[] ids, float[] xs, float[] ys) {
            long now = android.os.SystemClock.uptimeMillis();
            synchronized (dots) {
                for (Integer id : dots.keySet()) {
                    if (!released.containsKey(id)) released.put(id, now);
                }
                for (int i = 0; i < ids.length; i++) {
                    dots.put(ids[i], new float[]{xs[i], ys[i]});
                    released.remove(ids[i]);
                }
            }
            postInvalidate();
        }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            long now = android.os.SystemClock.uptimeMillis();
            boolean fading = false;
            int[] origin = new int[2];
            getLocationOnScreen(origin);
            synchronized (dots) {
                java.util.Iterator<Map.Entry<Integer, float[]>> it = dots.entrySet().iterator();
                while (it.hasNext()) {
                    Map.Entry<Integer, float[]> e = it.next();
                    Long up = released.get(e.getKey());
                    if (up != null) {
                        if (now - up >= LINGER_MS) {
                            released.remove(e.getKey());
                            it.remove();
                            continue;
                        }
                        fading = true;
                    }
                    canvas.drawCircle(e.getValue()[0] - origin[0], e.getValue()[1] - origin[1], radius, paint);
                }
            }
            if (fading) postInvalidateDelayed(30);
        }
    }

    // toggle = false: only read the current state and show it on the button
    private void updatePointerLocation(final Button b, final boolean toggle) {
        b.setEnabled(false);
        new Thread(() -> {
            String cur = runShizukuShell("settings get system pointer_location");
            boolean on = cur != null && "1".equals(cur.trim());
            if (toggle) {
                runShizukuShell("settings put system pointer_location " + (on ? 0 : 1));
                cur = runShizukuShell("settings get system pointer_location");
                on = cur != null && "1".equals(cur.trim());
            }
            final boolean state = on;
            handler.post(() -> {
                b.setText(state ? "เปิดอยู่ (แตะเพื่อปิด)" : "ปิดอยู่ (แตะเพื่อเปิด)");
                styleModeButton(b, state);
                b.setEnabled(true);
            });
        }).start();
    }

    // สไตล์หน้าต่างเดียวกับ "ตั้งค่าเป้ากลางจอ"
    private GradientDrawable windowBg() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.parseColor("#151823"));
        g.setCornerRadius(dpToPx(20));
        g.setStroke(dpToPx(1), Color.parseColor("#2E3447"));
        return g;
    }

    private GradientDrawable closeBg() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.parseColor("#44496B"));
        g.setCornerRadius(dpToPx(10));
        return g;
    }

    // ===== [LINKS] the user types any URL; saved on the device =====
    private static final int LINK_SLOTS = 3;

    private void addLinkButtons(LinearLayout layout) {
        final SharedPreferences cp = getSharedPreferences("MynovoCore", MODE_PRIVATE);
        layout.addView(createCompactLabel("ลิงก์ของฉัน (URL)"));
        for (int i = 0; i < LINK_SLOTS; i++) {
            final String key = "link_url_" + i;
            final EditText et = new EditText(ui());
            et.setText(cp.getString(key, ""));
            et.setHint("วาง URL ที่ " + (i + 1));
            et.setHintTextColor(Color.parseColor("#5C6280"));
            et.setTextColor(Color.WHITE);
            et.setTextSize(12f);
            et.setSingleLine(true);
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
            et.setImeOptions(EditorInfo.IME_ACTION_DONE);
            et.setPadding(dpToPx(10), dpToPx(8), dpToPx(10), dpToPx(8));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.parseColor("#0F111A"));
            bg.setCornerRadius(dpToPx(8));
            bg.setStroke(dpToPx(1), Color.parseColor("#2E3447"));
            et.setBackground(bg);
            et.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void afterTextChanged(Editable s) {
                    cp.edit().putString(key, s.toString().trim()).apply();
                }
            });
            et.setOnEditorActionListener((tv, actionId, ev) -> {
                et.clearFocus();
                setConfigFocusable(false);
                return true;
            });
            et.setOnTouchListener((v, ev) -> {
                if (ev.getAction() == MotionEvent.ACTION_DOWN) {
                    setConfigFocusable(true); // let the keyboard type into this field
                    et.post(et::requestFocus);
                }
                return false;
            });

            Button open = createSubMenuOption("เปิด", "#44496B", v -> openLink(et.getText().toString()));
            open.setLayoutParams(new LinearLayout.LayoutParams(dpToPx(52), dpToPx(38)));
            open.setPadding(0, 0, 0, 0);
            open.setTextSize(12f);

            Button floatBtn = createSubMenuOption("ลอย", "#44496B", v -> showWebFloat(et.getText().toString()));
            LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(dpToPx(52), dpToPx(38));
            fLp.leftMargin = dpToPx(4);
            floatBtn.setLayoutParams(fLp);
            floatBtn.setPadding(0, 0, 0, 0);
            floatBtn.setTextSize(12f);

            LinearLayout row = cloudRow();
            row.setPadding(0, dpToPx(3), 0, dpToPx(3));
            LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            etLp.rightMargin = dpToPx(6);
            row.addView(et, etLp);
            row.addView(open);
            row.addView(floatBtn);
            layout.addView(row);
        }

        final Button lock = createSubMenuOption("", "#2E3447", null);
        final Runnable showLock = () -> {
            boolean locked = webLocked();
            lock.setText(locked ? "เว็บลอย: ล็อคอยู่" : "เว็บลอย: ปรับได้");
            styleModeButton(lock, locked);
        };
        lock.setOnClickListener(v -> {
            setWebLocked(!webLocked());
            showLock.run();
        });
        showLock.run();
        LinearLayout webRow = cloudRow();
        webRow.addView(lock);
        webRow.addView(createSubMenuOption("ปิดเว็บลอย", "#6B2E2E", v -> closeWebFloat()));
        layout.addView(webRow);

        // opacity 10-100%
        int pct = Math.max(10, Math.min(100, webPrefs().getInt("web_float_alpha", 100)));
        final TextView tvAlpha = createCompactLabel("ความทึบเว็บลอย: " + pct + "%");
        layout.addView(tvAlpha);
        SeekBar alphaBar = new SeekBar(ui());
        alphaBar.setMax(90);
        alphaBar.setProgress(pct - 10);
        alphaBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                int value = 10 + progress;
                tvAlpha.setText("ความทึบเว็บลอย: " + value + "%");
                webPrefs().edit().putInt("web_float_alpha", value).apply();
                applyWebWindowState();
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        addTightSeekBar(layout, alphaBar);
    }

    // ===== [WEB FLOAT] a web page floating over the game: drag the top bar to move, drag the corner to resize =====
    private FrameLayout webFloat = null;
    private android.webkit.WebView webView = null;
    private View webHeader = null;
    private View webHandle = null;
    private WindowManager webWm = null;
    private WindowManager.LayoutParams webParams = null;

    private SharedPreferences webPrefs() {
        return getSharedPreferences("MynovoCore", MODE_PRIVATE);
    }

    private boolean webLocked() {
        return webPrefs().getBoolean("web_float_lock", false);
    }

    private void setWebLocked(boolean locked) {
        webPrefs().edit().putBoolean("web_float_lock", locked).apply();
        applyWebWindowState();
    }

    private void showWebFloat(String text) {
        String url = text.trim();
        if (url.isEmpty()) {
            Toast.makeText(this, "ยังไม่ได้ใส่ URL", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!url.contains("://")) url = "https://" + url;
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            Toast.makeText(this, "หน้าต่างลอยเปิดได้เฉพาะลิงก์เว็บ", Toast.LENGTH_SHORT).show();
            return;
        }
        webPrefs().edit().putString("web_float_url", url).putBoolean("web_float_lock", false).apply();
        removeWebFloat();
        // close the settings window so the new window can be moved right away
        closeSubWindows();
        if (menuView != null) menuView.setVisibility(View.GONE);
        if (floatingView != null) floatingView.setVisibility(View.VISIBLE);
        updateEditModeUI();
        ensureWebFloat();
    }

    private void closeWebFloat() {
        webPrefs().edit().remove("web_float_url").apply();
        removeWebFloat();
    }

    private void removeWebFloat() {
        try {
            if (webFloat != null && webFloat.getParent() != null && webWm != null) webWm.removeView(webFloat);
        } catch (Exception ignored) {}
        try {
            if (webView != null) {
                if (webView.getParent() != null) ((android.view.ViewGroup) webView.getParent()).removeView(webView);
                webView.destroy();
            }
        } catch (Exception ignored) {}
        webFloat = null;
        webView = null;
        webHeader = null;
        webHandle = null;
        webWm = null;
        webParams = null;
    }

    // also called by the focus guard: restores the window after a restart and follows the overlay to another display
    private void ensureWebFloat() {
        if (destroyed || !overlayBuilt || windowManager == null || !isTargetInForeground) return;
        String url = webPrefs().getString("web_float_url", "");
        if (url.isEmpty()) return;
        if (webFloat != null && webWm == windowManager && webFloat.getParent() != null) return;
        removeWebFloat();
        createWebFloat(url);
    }

    private void createWebFloat(String url) {
        try {
            SharedPreferences cp = webPrefs();
            int[] scr = realScreenSize();
            final int bar = dpToPx(30);

            FrameLayout root = new FrameLayout(ui());
            LinearLayout column = new LinearLayout(ui());
            column.setOrientation(LinearLayout.VERTICAL);
            root.addView(column, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

            LinearLayout header = new LinearLayout(ui());
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.setBackgroundColor(Color.parseColor("#E6151823"));

            TextView title = new TextView(ui());
            title.setText("≡ ลากตรงนี้");
            title.setTextColor(Color.WHITE);
            title.setTextSize(12f);
            title.setSingleLine(true);
            title.setGravity(Gravity.CENTER_VERTICAL);
            title.setPadding(dpToPx(8), 0, 0, 0);
            header.addView(title, new LinearLayout.LayoutParams(0, bar, 1f));

            TextView lock = new TextView(ui());
            lock.setText("ล็อค");
            lock.setTextColor(Color.parseColor("#8BE9FD"));
            lock.setGravity(Gravity.CENTER);
            lock.setOnClickListener(v -> setWebLocked(true));
            header.addView(lock, new LinearLayout.LayoutParams(dpToPx(44), bar));

            TextView close = new TextView(ui());
            close.setText("X");
            close.setTextColor(Color.parseColor("#FF5555"));
            close.setGravity(Gravity.CENTER);
            close.setOnClickListener(v -> handler.post(this::closeWebFloat));
            header.addView(close, new LinearLayout.LayoutParams(dpToPx(34), bar));
            column.addView(header, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, bar));

            android.webkit.WebView web = new android.webkit.WebView(ui());
            web.setBackgroundColor(Color.TRANSPARENT); // alert widgets stay see-through
            android.webkit.WebSettings ws = web.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setMediaPlaybackRequiresUserGesture(false); // alert sounds
            ws.setAllowFileAccess(false);
            ws.setAllowContentAccess(false);
            ws.setUseWideViewPort(true);
            ws.setLoadWithOverviewMode(true);
            web.setWebViewClient(new android.webkit.WebViewClient() {
                @SuppressWarnings("deprecation")
                @Override public boolean shouldOverrideUrlLoading(android.webkit.WebView w, String next) {
                    return !(next.startsWith("https://") || next.startsWith("http://"));
                }
            });
            column.addView(web, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

            TextView handle = new TextView(ui());
            handle.setText("◢");
            handle.setTextColor(Color.parseColor("#00E5C0"));
            handle.setTextSize(20f);
            handle.setGravity(Gravity.BOTTOM | Gravity.END);
            root.addView(handle, new FrameLayout.LayoutParams(
                    dpToPx(36), dpToPx(36), Gravity.BOTTOM | Gravity.END));

            final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    Math.min(scr[0], cp.getInt("web_float_w", dpToPx(260))),
                    Math.min(scr[1], cp.getInt("web_float_h", dpToPx(180))),
                    overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = Math.max(0, Math.min(scr[0] - lp.width, cp.getInt("web_float_x", dpToPx(60))));
            lp.y = Math.max(0, Math.min(scr[1] - lp.height, cp.getInt("web_float_y", dpToPx(60))));

            title.setOnTouchListener(webDragListener(false));
            handle.setOnTouchListener(webDragListener(true));

            windowManager.addView(root, lp);
            webFloat = root;
            webView = web;
            webHeader = header;
            webHandle = handle;
            webWm = windowManager;
            webParams = lp;
            web.loadUrl(url);
            applyWebWindowState();
            bringCursorToFront();
        } catch (Exception e) {
            Log.e("WEB", "createWebFloat failed", e);
            webPrefs().edit().remove("web_float_url").apply(); // do not retry forever
            removeWebFloat();
            Toast.makeText(this, "สร้างหน้าต่างเว็บไม่ได้", Toast.LENGTH_SHORT).show();
        }
    }

    // resize = false: move the window / true: change width and height
    private View.OnTouchListener webDragListener(final boolean resize) {
        return new View.OnTouchListener() {
            private int a, b;
            private float downX, downY;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (webParams == null || webWm == null || webFloat == null) return false;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        a = resize ? webParams.width : webParams.x;
                        b = resize ? webParams.height : webParams.y;
                        downX = e.getRawX();
                        downY = e.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        int[] scr = realScreenSize();
                        int na = a + Math.round(e.getRawX() - downX);
                        int nb = b + Math.round(e.getRawY() - downY);
                        if (resize) {
                            webParams.width = Math.max(dpToPx(120), Math.min(scr[0], na));
                            webParams.height = Math.max(dpToPx(80), Math.min(scr[1], nb));
                        } else {
                            webParams.x = Math.max(0, Math.min(scr[0] - webParams.width, na));
                            webParams.y = Math.max(0, Math.min(scr[1] - webParams.height, nb));
                        }
                        try { webWm.updateViewLayout(webFloat, webParams); } catch (Exception ignored) {}
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        webPrefs().edit()
                                .putInt("web_float_x", webParams.x)
                                .putInt("web_float_y", webParams.y)
                                .putInt("web_float_w", webParams.width)
                                .putInt("web_float_h", webParams.height)
                                .apply();
                        return true;
                }
                return false;
            }
        };
    }

    // locked = touches go through to the game; outside the game the window is invisible
    private void applyWebWindowState() {
        if (webFloat == null || webParams == null || webWm == null) return;
        boolean locked = webLocked();
        boolean visible = isTargetInForeground;
        // INVISIBLE keeps the page where it is when the bar is hidden
        webHeader.setVisibility(locked ? View.INVISIBLE : View.VISIBLE);
        webHandle.setVisibility(locked ? View.INVISIBLE : View.VISIBLE);
        if (locked || !visible) webParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else webParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        // Android 12+ blocks touches passing through windows above 0.8 opacity
        boolean limit = locked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
        float chosen = Math.max(10, Math.min(100, webPrefs().getInt("web_float_alpha", 100))) / 100f;
        webParams.alpha = !visible ? 0f : limit ? Math.min(0.79f, chosen) : chosen;
        try { webWm.updateViewLayout(webFloat, webParams); } catch (Exception ignored) {}
    }

    // while typing a URL the settings window takes focus and the keyboard goes back to the system
    // ===== [TEXT] ข้อความบนจอ (3 ข้อความ) =====
    private static final int TEXT_SLOTS = 3;
    private final TextView[] screenTextViews = new TextView[TEXT_SLOTS];
    private final WindowManager[] screenTextWms = new WindowManager[TEXT_SLOTS];
    private final String[] screenTextKeys = new String[TEXT_SLOTS];
    // slot 0 ใช้คีย์เดิม (ไม่มีต่อท้าย) เพื่อให้ข้อความเดิมที่เคยบันทึกไว้ยังอยู่
    private String textKey(int i, String base) { return i == 0 ? base : base + "_" + i; }

    private ImageView screenImageView;
    private WindowManager screenImageWm;

    private boolean screenDragMode = false;
    private Button screenSaveButton;
    private WindowManager screenSaveWm;
    private String screenImageKey = "";

    // โหมดลากย้าย: ปิดหน้าต่างตั้งค่า แล้วเปิดกลับเมื่อกดบันทึก
    private void startScreenDrag() {
        setConfigFocusable(false);
        screenDragMode = true;
        if (iconSettingsView != null) iconSettingsView.setVisibility(View.GONE);
        refreshScreenText();
        showScreenSaveButton();
    }

    private void showScreenSaveButton() {
        if (screenSaveButton != null) {
            screenSaveButton.setVisibility(View.VISIBLE);
            return;
        }
        try {
            Button b = new Button(ui());
            b.setText("บันทึก");
            b.setTextColor(Color.WHITE);
            b.setBackgroundColor(0xFF2E9E5B);
            b.setOnClickListener(v -> endScreenDrag(true));
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(dpToPx(120), dpToPx(44),
                    overlayType(), WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL;
            lp.y = dpToPx(20);
            screenSaveWm = windowManager;
            screenSaveWm.addView(b, lp);
            screenSaveButton = b;
        } catch (Exception e) {
            Log.w("OVERLAY", "save button failed: " + e);
            endScreenDrag(true);
        }
    }

    private void endScreenDrag(boolean reopenSettings) {
        if (screenSaveButton != null) {
            try { screenSaveWm.removeViewImmediate(screenSaveButton); } catch (Exception ignored) {}
            screenSaveButton = null;
        }
        if (!screenDragMode) return;
        screenDragMode = false;
        if (reopenSettings) {
            refreshScreenText();
            if (iconSettingsView != null) iconSettingsView.setVisibility(View.VISIBLE);
        }
    }

    // เพิ่มใหม่ = เริ่มที่กลางจอ
    private void centerScreenItem(String key) {
        getSharedPreferences("MynovoCore", MODE_PRIVATE).edit()
                .remove(key + "_x").remove(key + "_y").apply();
    }

    // ใช้ตำแหน่งที่ลากไว้ และเปิดให้ลากได้ตอนอยู่ในโหมดลากย้าย
    private void placeScreenItem(final View view, final WindowManager.LayoutParams lp,
                                 final SharedPreferences sp, final String key) {
        lp.flags |= WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        if (sp.contains(key + "_x")) {
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.LEFT;
            lp.x = sp.getInt(key + "_x", 0);
            lp.y = sp.getInt(key + "_y", 0);
        }
        if (!screenDragMode) return;
        lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        view.setBackgroundColor(0x5533AAFF); // กรอบสีฟ้า = ลากได้
        final WindowManager wm = windowManager;
        view.setOnTouchListener(new View.OnTouchListener() {
            private float downX, downY;
            private int startX, startY;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    int[] at = new int[2];
                    v.getLocationOnScreen(at);
                    lp.gravity = android.view.Gravity.TOP | android.view.Gravity.LEFT;
                    startX = at[0];
                    startY = at[1];
                    downX = e.getRawX();
                    downY = e.getRawY();
                    if (screenSaveButton != null) screenSaveButton.setVisibility(View.GONE);
                }
                lp.x = startX + Math.round(e.getRawX() - downX);
                lp.y = startY + Math.round(e.getRawY() - downY);
                try { wm.updateViewLayout(v, lp); } catch (Exception ignored) {}
                if (e.getAction() == MotionEvent.ACTION_UP
                        || e.getAction() == MotionEvent.ACTION_CANCEL) {
                    showScreenSaveButton();
                    sp.edit().putInt(key + "_x", lp.x).putInt(key + "_y", lp.y).apply();
                }
                return true;
            }
        });
    }

    private void removeScreenImage() {
        if (screenImageView == null) return;
        try { screenImageWm.removeViewImmediate(screenImageView); } catch (Exception ignored) {}
        screenImageView = null;
    }

    private void showScreenImage(SharedPreferences sp) {
        String path = sp.getString("screen_image", "");
        if (!isTargetInForeground || path.isEmpty() || !new java.io.File(path).exists()) {
            removeScreenImage();
            return;
        }
        float alpha = sp.getInt("screen_image_alpha", 100) / 100f;
        String state = path + new java.io.File(path).lastModified() + "|" + sp.getInt("screen_image_size", 100)
                + "|" + sp.getInt("screen_image_x", -1) + "," + sp.getInt("screen_image_y", -1)
                + "|" + screenDragMode + "|" + System.identityHashCode(windowManager);
        if (screenImageView != null && screenImageView.getParent() != null && state.equals(screenImageKey)) {
            screenImageView.setAlpha(alpha);
            return;
        }
        removeScreenImage();
        try {
            ImageView iv = new ImageView(ui());
            if (Build.VERSION.SDK_INT >= 28) {
                android.graphics.drawable.Drawable d = android.graphics.ImageDecoder.decodeDrawable(
                        android.graphics.ImageDecoder.createSource(new java.io.File(path)),
                        (decoder, info, source) -> {
                            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                            if (Math.max(w, h) > 1024) {
                                float k = 1024f / Math.max(w, h);
                                decoder.setTargetSize(Math.round(w * k), Math.round(h * k));
                            }
                        });
                iv.setImageDrawable(d);
                if (d instanceof android.graphics.drawable.AnimatedImageDrawable) {
                    ((android.graphics.drawable.AnimatedImageDrawable) d).start();
                }
            } else {
                iv.setImageBitmap(android.graphics.BitmapFactory.decodeFile(path));
            }
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int size = dpToPx(sp.getInt("screen_image_size", 100));
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(size, size, overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = android.view.Gravity.CENTER;
            lp.alpha = 0.8f;
            iv.setAlpha(alpha);
            placeScreenItem(iv, lp, sp, "screen_image");
            screenImageWm = windowManager;
            screenImageWm.addView(iv, lp);
            screenImageView = iv;
            screenImageKey = state;
        } catch (Exception e) {
            Log.w("OVERLAY", "screen image failed: " + e);
        }
    }

    private void pickScreenImage() {
        try {
            setConfigFocusable(false);
            pickerOpen = true;
            Intent i = new Intent(this, ImagePickActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            android.os.Bundle opts = null;
            if (Build.VERSION.SDK_INT >= 26 && targetDisplay != null) {
                android.app.ActivityOptions ao = android.app.ActivityOptions.makeBasic();
                ao.setLaunchDisplayId(targetDisplay.getDisplayId());
                opts = ao.toBundle();
            }
            startActivity(i, opts);
            handler.postDelayed(() -> pickerOpen = false, 60000); // กันค้าง
        } catch (Exception e) {
            pickerOpen = false;
            Log.w("OVERLAY", "pick image failed: " + e);
        }
    }

    public void onImagePicked() {
        handler.post(() -> {
            if (destroyed) return;
            centerScreenItem("screen_image");
            refreshScreenText();
        });
    }

    private void removeScreenText() {
        removeScreenImage();
        removeScreenTextOnly();
    }

    private void removeScreenTextOnly() {
        for (int i = 0; i < TEXT_SLOTS; i++) removeScreenTextOnly(i);
    }

    private void removeScreenTextOnly(int i) {
        if (screenTextViews[i] == null) return;
        try { screenTextWms[i].removeViewImmediate(screenTextViews[i]); } catch (Exception ignored) {}
        screenTextViews[i] = null;
    }

    private TextView touchedScreenTextView(float x, float y) {
        for (TextView tv : screenTextViews) if (isViewTouched(tv, x, y)) return tv;
        return null;
    }

    private void refreshScreenText() {
        if (!isTargetInForeground) endScreenDrag(false);
        SharedPreferences sp = getSharedPreferences("MynovoCore", MODE_PRIVATE);
        showScreenImage(sp);
        for (int i = 0; i < TEXT_SLOTS; i++) refreshScreenTextSlot(i, sp);
    }

    private void refreshScreenTextSlot(int i, SharedPreferences sp) {
        String base = textKey(i, "screen_text");
        String onKey = textKey(i, "screen_text_on");
        String sizeKey = textKey(i, "screen_text_size");
        String alphaKey = textKey(i, "screen_text_alpha");

        String text = sp.getString(base, "");
        if (!isTargetInForeground || !sp.getBoolean(onKey, false) || text.isEmpty()) {
            removeScreenTextOnly(i);
            return;
        }
        float alpha = sp.getInt(alphaKey, 100) / 100f;
        String state = text + "|" + sp.getInt(sizeKey, 18)
                + "|" + sp.getInt(base + "_x", -1) + "," + sp.getInt(base + "_y", -1)
                + "|" + screenDragMode + "|" + System.identityHashCode(windowManager);
        if (screenTextViews[i] != null && screenTextViews[i].getParent() != null && state.equals(screenTextKeys[i])) {
            screenTextViews[i].setAlpha(alpha);
            return;
        }
        removeScreenTextOnly(i);
        try {
            TextView tv = new TextView(ui());
            tv.setText(text);
            tv.setTextColor(Color.WHITE);
            tv.setTextSize(sp.getInt(sizeKey, 18));
            tv.setShadowLayer(6f, 2f, 2f, Color.BLACK);
            tv.setGravity(android.view.Gravity.CENTER);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                    overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, // ไม่บังการแตะในเกม
                    PixelFormat.TRANSLUCENT);
            lp.gravity = android.view.Gravity.CENTER;
            lp.alpha = 0.8f; // Android 12+ ถ้าทึบเกินนี้จะบล็อกการแตะ
            tv.setAlpha(alpha);
            placeScreenItem(tv, lp, sp, base);
            screenTextWms[i] = windowManager;
            screenTextWms[i].addView(tv, lp);
            screenTextViews[i] = tv;
            screenTextKeys[i] = state;
        } catch (Exception e) {
            Log.w("OVERLAY", "screen text failed: " + e);
        }
    }

    private void addOneScreenTextBlock(LinearLayout layout, final SharedPreferences sp, final int i) {
        final String base = textKey(i, "screen_text");
        final String onKey = textKey(i, "screen_text_on");
        final String sizeKey = textKey(i, "screen_text_size");
        final String alphaKey = textKey(i, "screen_text_alpha");

        layout.addView(createCompactLabel("ข้อความที่ " + (i + 1)));
        final EditText et = new EditText(ui());
        et.setText(sp.getString(base, ""));
        et.setHint("พิมพ์ข้อความ");
        et.setHintTextColor(Color.parseColor("#5C6280"));
        et.setTextColor(Color.WHITE);
        et.setTextSize(13f);
        et.setOnTouchListener((v, ev) -> {
            if (ev.getAction() == MotionEvent.ACTION_DOWN) {
                setConfigFocusable(true);
                et.post(et::requestFocus);
            }
            return false;
        });
        layout.addView(et);

        final Runnable apply = () -> {
            sp.edit().putString(base, et.getText().toString().trim()).apply();
            et.clearFocus();
            setConfigFocusable(false);
            refreshScreenText();
        };
        LinearLayout row1 = cloudRow();
        row1.addView(textButton("แสดง", v -> {
            sp.edit().putBoolean(onKey, true).apply();
            centerScreenItem(base);
            apply.run();
        }));
        row1.addView(textButton("ซ่อน", v -> {
            sp.edit().putBoolean(onKey, false).apply();
            apply.run();
        }));
        layout.addView(row1);

        LinearLayout row2 = cloudRow();
        row2.addView(textButton("เล็กลง", v -> {
            sp.edit().putInt(sizeKey, Math.max(10, sp.getInt(sizeKey, 18) - 2)).apply();
            apply.run();
        }));
        row2.addView(textButton("ใหญ่ขึ้น", v -> {
            sp.edit().putInt(sizeKey, Math.min(48, sp.getInt(sizeKey, 18) + 2)).apply();
            apply.run();
        }));
        row2.addView(textButton("ลากย้าย", v -> startScreenDrag()));
        layout.addView(row2);
        addScreenAlphaBar(layout, sp, alphaKey, "ความทึบข้อความที่ " + (i + 1));
    }

    private void addScreenTextSettings(LinearLayout layout) {
        final SharedPreferences sp = getSharedPreferences("MynovoCore", MODE_PRIVATE);
        layout.addView(createCompactLabel("ข้อความบนจอ"));
        for (int i = 0; i < TEXT_SLOTS; i++) addOneScreenTextBlock(layout, sp, i);

        layout.addView(createCompactLabel("รูปบนจอ"));
        LinearLayout row3 = cloudRow();
        row3.addView(textButton("เลือกรูป", v -> {
            java.io.File[] files = listGifLibrary();
            if (files.length == 0) {
                ((Button) v).setText("ยังไม่มี GIF");
                return;
            }
            // กดซ้ำเพื่อวนรูป: รูปที่ 1, 2, ... แล้วปิด
            String current = sp.getString("screen_image", "");
            int next = 0;
            for (int i = 0; i < files.length; i++) {
                if (files[i].getAbsolutePath().equals(current)) next = i + 1;
            }
            sp.edit().putString("screen_image",
                    next < files.length ? files[next].getAbsolutePath() : "").apply();
            ((Button) v).setText(next < files.length ? "รูปที่ " + (next + 1) : "เลือกรูป");
            centerScreenItem("screen_image");
            refreshScreenText();
        }));
        row3.addView(textButton("รูปในเครื่อง", v -> pickScreenImage()));
        row3.addView(textButton("ปิดรูป", v -> {
            sp.edit().putString("screen_image", "").apply();
            refreshScreenText();
        }));
        layout.addView(row3);

        LinearLayout row4 = cloudRow();
        row4.addView(textButton("เล็กลง", v -> {
            sp.edit().putInt("screen_image_size", Math.max(40, sp.getInt("screen_image_size", 100) - 20)).apply();
            refreshScreenText();
        }));
        row4.addView(textButton("ใหญ่ขึ้น", v -> {
            sp.edit().putInt("screen_image_size", Math.min(300, sp.getInt("screen_image_size", 100) + 20)).apply();
            refreshScreenText();
        }));
        row4.addView(textButton("ลากย้าย", v -> startScreenDrag()));
        layout.addView(row4);
        addScreenAlphaBar(layout, sp, "screen_image_alpha", "ความทึบรูป");
    }

    private void addScreenAlphaBar(LinearLayout layout, final SharedPreferences sp,
                                   final String key, final String label) {
        int pct = Math.max(10, Math.min(100, sp.getInt(key, 100)));
        final TextView tv = createCompactLabel(label + ": " + pct + "%");
        layout.addView(tv);
        SeekBar bar = new SeekBar(ui());
        bar.setMax(90);
        bar.setProgress(pct - 10);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                int value = 10 + progress;
                tv.setText(label + ": " + value + "%");
                sp.edit().putInt(key, value).apply();
                refreshScreenText();
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        addTightSeekBar(layout, bar);
    }

    private Button textButton(String label, View.OnClickListener l) {
        Button b = createSubMenuOption(label, "#44496B", l);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dpToPx(38), 1f);
        blp.setMargins(dpToPx(4), dpToPx(5), dpToPx(4), dpToPx(5));
        b.setLayoutParams(blp);
        b.setPadding(0, 0, 0, 0);
        b.setTextSize(12f);
        return b;
    }

    private boolean configFocused = false;

    private void setConfigFocusable(boolean on) {
        if (configFocused == on) return;
        configFocused = on;
        settingsTextEditing = on;
        updateKbGrab();
        try {
            if (iconSettingsView == null || configParams == null || iconSettingsView.getParent() == null) return;
            if (on) {
                configParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                configParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
                configParams.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN;
            } else {
                configParams.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            }
            windowManager.updateViewLayout(iconSettingsView, configParams);
        } catch (Exception ignored) {}
    }

    // open in the browser, on the same display as the overlay
    private void openLink(String url) {
        url = url.trim();
        if (url.isEmpty()) {
            Toast.makeText(this, "ยังไม่ได้ใส่ URL", Toast.LENGTH_SHORT).show();
            return;
        }
        // "example.com" -> "https://example.com"
        if (!url.contains("://") && !url.startsWith("mailto:") && !url.startsWith("tel:")) {
            url = "https://" + url;
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            android.os.Bundle opts = null;
            if (Build.VERSION.SDK_INT >= 26 && targetDisplay != null) {
                android.app.ActivityOptions ao = android.app.ActivityOptions.makeBasic();
                ao.setLaunchDisplayId(targetDisplay.getDisplayId());
                opts = ao.toBundle();
            }
            startActivity(i, opts);
            // close the settings window so it does not cover the browser
            closeSubWindows();
            if (menuView != null) menuView.setVisibility(View.GONE);
            if (floatingView != null) floatingView.setVisibility(View.VISIBLE);
            updateEditModeUI();
        } catch (Exception e) {
            Log.w("LINK", "open failed: " + e);
            Toast.makeText(this, "เปิดลิงก์ไม่ได้", Toast.LENGTH_SHORT).show();
        }
    }

    private void createIconSettingsWindow() {
        try {
            final LinearLayout outer = sidePanel(Lang.tr("System Settings"), v -> {
                if (isWaitingToggleKey) cancelToggleKeyWait();
                if (isWaitingForKey) cancelKeyWait();
                setConfigFocusable(false);
                endScreenDrag(false);
                iconSettingsView.setVisibility(View.GONE);
                menuView.setVisibility(View.VISIBLE);
                updateEditModeUI();
            });

            final LinearLayout layout = new LinearLayout(ui());
            layout.setOrientation(LinearLayout.VERTICAL);
            addSideScroll(outer, layout);

            // Language: Thai / English / Portuguese (Brazil)
            // [LAYOUT FIX] เรียงปุ่มภาษาแนวตั้งแทนแนวนอน เพราะแถบแคบลง ปุ่มแนวนอนจะบีบจนข้อความล้น
            layout.addView(createCompactLabel(Lang.tr("Language")));
            LinearLayout langRow = new LinearLayout(ui());
            langRow.setOrientation(LinearLayout.VERTICAL);
            for (int i = 0; i < Lang.CODES.length; i++) {
                final String lc = Lang.CODES[i];
                Button lb = createSubMenuOption(Lang.NAMES[i], "#2E3447", v -> onLanguageClick(lc));
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(36));
                llp.setMargins(0, dpToPx(2), 0, dpToPx(2));
                lb.setLayoutParams(llp);
                lb.setTextSize(13f);
                styleModeButton(lb, lc.equals(Lang.code()));
                langRow.addView(lb);
            }
            layout.addView(langRow);

            addColorSettings(layout); // [COLOR]

            addPetSettings(layout); // [URUME]

            layout.addView(createCompactLabel(Lang.tr("Menu icon opacity")));
            SeekBar alphaSeekBar = new SeekBar(ui());
            alphaSeekBar.setMax(100);
            alphaSeekBar.setProgress((int)(currentAlpha * 100));
            alphaSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    currentAlpha = Math.max(0.3f, progress / 100f);
                    if (floatingView != null) floatingView.setAlpha(currentAlpha);
                    saveSettings();
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
            addTightSeekBar(layout, alphaSeekBar);

            final TextView tvDpadLabel = createCompactLabel(Lang.tr("Joystick button size (DPAD Size): ") + dpadSizeDp + " dp");
            layout.addView(tvDpadLabel);

            SeekBar dpadSizeSeekBar = new SeekBar(ui());
            dpadSizeSeekBar.setMax(200);
            dpadSizeSeekBar.setProgress(Math.max(0, dpadSizeDp - 80));
            dpadSizeSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    dpadSizeDp = 80 + progress;
                    dpadSize = dpToPx(dpadSizeDp);
                    tvDpadLabel.setText(Lang.tr("Joystick button size (DPAD Size): ") + dpadSizeDp + " dp");
                    updateDpadButtonsSize();
                    saveSettings();
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
            addTightSeekBar(layout, dpadSizeSeekBar);

            final TextView tvBtnSize = createCompactLabel(Lang.tr("All buttons size (Button Size): ") + globalBtnSizeDp + " dp");
            layout.addView(tvBtnSize);
            SeekBar btnSizeBar = new SeekBar(ui());
            btnSizeBar.setMax(96 - 20);
            btnSizeBar.setProgress(Math.max(0, Math.min(96 - 20, globalBtnSizeDp - 20)));
            btnSizeBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    int dp = 20 + progress;
                    tvBtnSize.setText(Lang.tr("All buttons size (Button Size): ") + dp + " dp");
                    applyGlobalButtonSize(dp);
                    saveSettings();
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) { savePresetToCloud(); }
            });
            addTightSeekBar(layout, btnSizeBar);

            final int minPct = Math.round(BTN_MIN_ALPHA * 100f);
            int curBtnPct = Math.max(minPct, Math.min(100, Math.round(globalBtnAlpha * 100f)));
            final TextView tvBtnAlpha = createCompactLabel(Lang.tr("All buttons opacity (Button Opacity): ") + curBtnPct + "%");
            layout.addView(tvBtnAlpha);
            SeekBar btnAlphaBar = new SeekBar(ui());
            btnAlphaBar.setMax(100 - minPct);
            btnAlphaBar.setProgress(curBtnPct - minPct);
            btnAlphaBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    int pct = minPct + progress;
                    tvBtnAlpha.setText(Lang.tr("All buttons opacity (Button Opacity): ") + pct + "%");
                    applyGlobalButtonAlpha(pct / 100f);
                    saveSettings();
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
            addTightSeekBar(layout, btnAlphaBar);

            layout.addView(createCompactLabel(Lang.tr("Virtual mouse size (Pointer Size)")));
            SeekBar sizeSeekBar = new SeekBar(ui());
            sizeSeekBar.setMax(100);
            int currentSizeDp = Math.round(cursorSize / (float) dpToPx(1));
            int sizeProgress = (currentSizeDp - 20) * 2;
            sizeSeekBar.setProgress(Math.max(0, Math.min(100, sizeProgress)));

            sizeSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    cursorSize = dpToPx(20 + (progress / 2));
                    if (mouseController != null) mouseController.updateCursorSize(cursorSize);
                    saveSettings();
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
            addTightSeekBar(layout, sizeSeekBar);

            TextView tvSpeedLabel = createCompactLabel(Lang.tr("Mouse speed (Sensitivity): ") + String.format("%.1f", mouseSensitivity) + "x");
            layout.addView(tvSpeedLabel);

            SeekBar speedSeekBar = new SeekBar(ui());
            speedSeekBar.setMax(100);
            speedSeekBar.setProgress((int) (mouseSensitivity * 10));
            speedSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    mouseSensitivity = Math.max(0.5f, progress / 10f);
                    tvSpeedLabel.setText(Lang.tr("Mouse speed (Sensitivity): ") + String.format("%.1f", mouseSensitivity) + "x");
                    if (mouseController != null) mouseController.updateSensitivity(mouseSensitivity);
                    saveSettings();
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
            addTightSeekBar(layout, speedSeekBar);

            // Hotkey to show/hide buttons
            layout.addView(createCompactLabel(Lang.tr("Hotkey to show/hide buttons")));
            LinearLayout toggleRow = new LinearLayout(ui());
            toggleRow.setOrientation(LinearLayout.HORIZONTAL);
            toggleRow.setGravity(Gravity.CENTER_VERTICAL);

            btnToggleKeyRef = createSubMenuOption(toggleKeyButtonText(), "#2E3447",
                    v -> startToggleKeyWait());
            btnToggleKeyRef.setLayoutParams(new LinearLayout.LayoutParams(0, dpToPx(38), 3f));

            Button btnClearKey = createSubMenuOption(Lang.tr("Clear"), "#FF5555",
                    v -> { cancelToggleKeyWait(); setToggleKey(-1); });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dpToPx(38), 1f);
            clp.leftMargin = dpToPx(8);
            btnClearKey.setLayoutParams(clp);

            toggleRow.addView(btnToggleKeyRef);
            toggleRow.addView(btnClearKey);
            layout.addView(toggleRow);

            // [FPS] toggle the floating FPS display (replaces the old exclusive keyboard grab button)
            layout.addView(createCompactLabel(Lang.tr("Show FPS")));
            btnFpsToggleRef = createSubMenuOption(fpsToggleButtonText(), "#2E3447",
                    v -> onFpsToggleButtonClick());
            LinearLayout.LayoutParams btnFpsToggleRefLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(38));
            btnFpsToggleRefLp.setMargins(0, dpToPx(3), 0, dpToPx(3));
            btnFpsToggleRef.setLayoutParams(btnFpsToggleRefLp);
            layout.addView(btnFpsToggleRef);
            refreshFpsToggleButton(); // [FPS SYNC]

            // [FAKE FPS] ตัวเลขจำลองในกล่อง FPS
            final Button btnFake = createSubMenuOption(fakeFpsText(), "#2E3447", null);
            LinearLayout.LayoutParams btnFakeLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(38));
            btnFakeLp.setMargins(0, dpToPx(3), 0, dpToPx(3));
            btnFake.setLayoutParams(btnFakeLp);
            layout.addView(btnFake);

            // [FAKE FPS] กำหนดตัวเลขเอง: ลากแถบ หรือกด -/+ ทีละ 1
            final SeekBar fakeBar = new SeekBar(ui());
            fakeBar.setMax(FpsOverlay.FAKE_MAX - 1);
            int curFake = fpsOverlay == null ? 0 : fpsOverlay.getFake();
            fakeBar.setProgress((curFake > 0 ? curFake : 60) - 1);
            fakeBar.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            fakeBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                    if (fpsOverlay == null) return;
                    fpsOverlay.setFake(p + 1);
                    btnFake.setText(fakeFpsText());
                }
                @Override public void onStartTrackingTouch(SeekBar s) {}
                @Override public void onStopTrackingTouch(SeekBar s) {}
            });
            TextView fakeMinus = createStepButton("-");
            fakeMinus.setOnClickListener(v -> fakeBar.setProgress(Math.max(0, fakeBar.getProgress() - 1)));
            TextView fakePlus = createStepButton("+");
            fakePlus.setOnClickListener(v -> fakeBar.setProgress(Math.min(fakeBar.getMax(), fakeBar.getProgress() + 1)));
            LinearLayout fakeRow = new LinearLayout(ui());
            fakeRow.setOrientation(LinearLayout.HORIZONTAL);
            fakeRow.setGravity(Gravity.CENTER_VERTICAL);
            fakeRow.addView(fakeMinus);
            fakeRow.addView(fakeBar);
            fakeRow.addView(fakePlus);
            layout.addView(fakeRow);

            btnFake.setOnClickListener(v -> {
                if (fpsOverlay == null) return;
                fpsOverlay.nextFake();
                btnFake.setText(fakeFpsText());
            });

            // Choose FPS (lock screen refresh rate) 60 / 90 / 120
            layout.addView(createCompactLabel(Lang.tr("Choose FPS (lock screen refresh rate)")));
            LinearLayout rateRow = new LinearLayout(ui());
            rateRow.setOrientation(LinearLayout.HORIZONTAL);
            rateRow.setGravity(Gravity.CENTER);
            for (int i = 0; i < 3; i++) {
                final int hz = RATE_STEPS[i];
                btnRateOpt[i] = createSubMenuOption(hz + "", "#2E3447", v -> onRateButtonClick(hz));
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, dpToPx(38), 1f);
                rp.setMargins(dpToPx(4), 0, dpToPx(4), 0);
                btnRateOpt[i].setLayoutParams(rp);
                rateRow.addView(btnRateOpt[i]);
            }
            layout.addView(rateRow);
            refreshRateButtons();

            // [16:9] ปุ่มเปิด/ปิดสัดส่วนจอ 16:9
            layout.addView(createCompactLabel("ตั้งค่าหน้าจอ"));
            final Button btnRatio = createSubMenuOption(
                    ratio169On() ? "16:9 เปิดอยู่" : "16:9 ปิดอยู่", "#2E3447", null);
            btnRatio.setLayoutParams(new LinearLayout.LayoutParams(0, dpToPx(44), 3f));
            styleModeButton(btnRatio, ratio169On());
            btnRatio.setOnClickListener(v -> {
                final boolean on = !ratio169On();
                new Thread(() -> {
                    final boolean ok = setRatio169(on);
                    btnRatio.post(() -> {
                        refreshRatioButtons();
                        if (!ok) btnRatio.setText("เปลี่ยนไม่ได้ เช็ก Shizuku");
                    });
                }).start();
            });
            Button btnRatioMore = createSubMenuOption("ตั้งค่า", "#2E3447", v -> openRatioPage());
            LinearLayout.LayoutParams rmLp = new LinearLayout.LayoutParams(0, dpToPx(44), 1f);
            rmLp.leftMargin = dpToPx(8);
            btnRatioMore.setLayoutParams(rmLp);
            LinearLayout ratioRow = new LinearLayout(ui());
            ratioRow.setOrientation(LinearLayout.HORIZONTAL);
            ratioRow.addView(btnRatio);
            ratioRow.addView(btnRatioMore);
            layout.addView(ratioRow);
            ratioSettingsBtn = btnRatio;

            // pointer location (same system option as in Developer options), switched through Shizuku
            layout.addView(createCompactLabel("ตำแหน่งตัวชี้"));
            final Button btnPointer = createSubMenuOption("...", "#2E3447", null);
            btnPointer.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(38)));
            btnPointer.setOnClickListener(v -> updatePointerLocation(btnPointer, true));
            layout.addView(btnPointer);
            updatePointerLocation(btnPointer, false);

            layout.addView(createCompactLabel("แสดงการแตะ"));
            final Button btnTaps = createSubMenuOption(
                    showTapsEnabled() ? "เปิดอยู่ (แตะเพื่อปิด)" : "ปิดอยู่ (แตะเพื่อเปิด)", "#2E3447", null);
            btnTaps.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(38)));
            styleModeButton(btnTaps, showTapsEnabled());
            btnTaps.setOnClickListener(v -> {
                boolean on = !showTapsEnabled();
                getSharedPreferences("MynovoSettings", MODE_PRIVATE).edit().putBoolean("show_taps", on).apply();
                btnTaps.setText(on ? "เปิดอยู่ (แตะเพื่อปิด)" : "ปิดอยู่ (แตะเพื่อเปิด)");
                styleModeButton(btnTaps, on);
                updateTapDots();
            });
            layout.addView(btnTaps);



            // [REC] screen recording + instant replay

            

            addLinkButtons(layout); // [LINKS]
            addScreenTextSettings(layout); // [TEXT]

            configParams = sidePanelParams();

            iconSettingsView = outer;
            iconSettingsView.setVisibility(View.GONE);
            windowManager.addView(iconSettingsView, configParams);
        } catch (Exception e) {
            Log.e("OVERLAY", "createIconSettingsWindow failed", e);
        }
    }

    @SuppressWarnings("deprecation")
    private int[] realScreenSize() {
        try {
            android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
            windowManager.getDefaultDisplay().getRealMetrics(dm);
            if (dm.widthPixels > 0 && dm.heightPixels > 0) {
                return new int[]{dm.widthPixels, dm.heightPixels};
            }
        } catch (Exception ignored) {}
        return new int[]{(int) maxScreenWidth, (int) maxScreenHeight};
    }

    private void resetAllMappingButtons() {
        if (destroyed) return;
        if (isWaitingForKey) cancelKeyWait();
        closeButtonSettings();

        stopRecoil();
        if (dPadController != null) dPadController.release();
        dPadController = null;
        stopAllRapidTaps();
        TouchSimulator.releaseTouch();
        mouseLeftToken = 0;

        for (Runnable r : rapidFireRunnables.values()) handler.removeCallbacks(r);
        rapidFireRunnables.clear();
        activeTouchPointers.clear();

        for (View btn : new ArrayList<>(mappingButtons)) {
            try { windowManager.removeView(btn); } catch (Exception ignored) {}
        }
        mappingButtons.clear();
        buttonKeyMap.clear();
        buttonTextViewMap.clear();
        buttonSizeDpMap.clear();
        buttonAlphaMap.clear();
        buttonSensXMap.clear();
        buttonSensYMap.clear(); buttonSensYDownMap.clear(); buttonSensYDownOnMap.clear();
        buttonDelayMap.clear(); buttonHzMap.clear(); buttonSteadyMap.clear();
        buttonFlickMap.clear();
        clearAllRapidData();

        savePresetToCloud();
        updateEditModeUI();
    }

    private TextView createSettingsLabel(String text) {
        TextView tv = new TextView(ui());
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#A0A5C0"));
        tv.setTextSize(13f);
        tv.setPadding(dpToPx(10), dpToPx(15), 0, dpToPx(8));
        return tv;
    }

    // [COMPACT UI] tighter label used only by the System Settings window
    // (createSettingsLabel keeps its roomy padding for the other pages)
    private TextView createCompactLabel(String text) {
        TextView tv = new TextView(ui());
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#A0A5C0"));
        tv.setTextSize(12.5f);
        tv.setPadding(dpToPx(8), dpToPx(10), 0, dpToPx(0));
        return tv;
    }

    // [COMPACT UI] slider with a short fixed height so it sits right under its label
    private void addTightSeekBar(LinearLayout parent, SeekBar sb) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(30));
        lp.setMargins(0, 0, 0, 0);
        sb.setLayoutParams(lp);
        parent.addView(sb);
    }

    private void createCloudWindow() {
        try {
            LinearLayout card = sidePanel(Lang.tr("บันทึกปุ่ม"), v -> {
                if (isWaitingForKey) cancelKeyWait();
                setCloudFocusable(false);
                cloudView.setVisibility(View.GONE);
                menuView.setVisibility(View.VISIBLE);
                updateEditModeUI();
            });

            LinearLayout body = new LinearLayout(ui());
            body.setOrientation(LinearLayout.VERTICAL);
            addSideScroll(card, body);

            // ---- Choose from 3 preset slots ----
            body.addView(cloudLabel(Lang.tr("Choose preset")));
            LinearLayout slotRow = cloudRow();
            for (int i = 0; i < 3; i++) {
                final int slot = i;
                btnSlot[i] = cloudButton(Lang.tr("Preset ") + (i + 1), "#8BE9FD", v -> switchPresetSlot(slot));
                slotRow.addView(btnSlot[i]);
            }
            body.addView(slotRow);
            refreshSlotButtons();

            body.addView(cloudDivider());

            // ---- Save / Load ----
            body.addView(cloudLabel(Lang.tr("Manage buttons")));
            LinearLayout saveRow = cloudRow();
            saveRow.addView(cloudButton(Lang.tr("Save"), "#50FA7B", v -> {
                savePresetToCloud();
                Toast.makeText(this, Lang.tr("Saved to preset ") + (presetSlot + 1),
                        Toast.LENGTH_SHORT).show();
                setCloudFocusable(false);
                closeSubWindows();
                updateEditModeUI();
            }));
            saveRow.addView(cloudButton(Lang.tr("โหลดปุ่ม"), "#BD93F9", v -> {
                loadPresetFromCloud();
                Toast.makeText(this, Lang.tr("Loaded preset ") + (presetSlot + 1),
                        Toast.LENGTH_SHORT).show();
                setCloudFocusable(false);
                closeSubWindows();
                updateEditModeUI();
            }));
            body.addView(saveRow);

            body.addView(cloudDivider());

            // ---- Share buttons by code / file ----
            body.addView(cloudLabel(Lang.tr("Share buttons by code / file")));
            LinearLayout shareRow = cloudRow();
            shareRow.addView(cloudButton(Lang.tr("คัดลอกโค้ดปุ่ม"), "#F1FA8C", v -> onCopyShareCode()));
            shareRow.addView(cloudButton(Lang.tr("ใส่โค้ดปุ่ม"), "#FFB86C", v -> onImportShareCode()));
            body.addView(shareRow);

            LinearLayout fileRow = cloudRow();
            fileRow.addView(cloudButton(Lang.tr("บันทึกไฟล์ปุ่ม"), "#F1FA8C", v -> onExportFile()));
            fileRow.addView(cloudButton(Lang.tr("ใส่ไฟล์ปุ่ม"), "#FFB86C", v -> onImportFile()));
            body.addView(fileRow);

            etShareCode = new EditText(ui());
            etShareCode.setHint(Lang.tr("Paste the code here (tap the field, then paste)"));
            etShareCode.setHintTextColor(Color.parseColor("#5C6280"));
            etShareCode.setTextColor(Color.WHITE);
            etShareCode.setTextSize(11f);
            etShareCode.setMaxLines(3);
            etShareCode.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            etShareCode.setImeOptions(EditorInfo.IME_ACTION_DONE);
            etShareCode.setPadding(dpToPx(10), dpToPx(8), dpToPx(10), dpToPx(8));
            GradientDrawable etBg = new GradientDrawable();
            etBg.setColor(Color.parseColor("#0F111A"));
            etBg.setCornerRadius(dpToPx(8));
            etBg.setStroke(dpToPx(1), Color.parseColor("#2E3447"));
            etShareCode.setBackground(etBg);
            LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            etLp.setMargins(dpToPx(4), dpToPx(6), dpToPx(4), dpToPx(4));
            etShareCode.setLayoutParams(etLp);
            etShareCode.setOnEditorActionListener((tv, actionId, ev) -> {
                etShareCode.clearFocus();
                setCloudFocusable(false);
                return true;
            });
            etShareCode.setOnFocusChangeListener((v, has) -> { if (!has) setCloudFocusable(false); });
            etShareCode.setOnTouchListener((v, ev) -> {
                if (ev.getAction() == MotionEvent.ACTION_DOWN) {
                    setCloudFocusable(true);
                    etShareCode.post(etShareCode::requestFocus);
                }
                return false;
            });
            body.addView(etShareCode);

            // ---- Bottom bar: Reset / Close (always pinned to the bottom, does not scroll with the content) ----
            card.addView(cloudDivider());
            LinearLayout footer = cloudRow();
            footer.addView(cloudButton(Lang.tr("Reset buttons"), "#FF5555", v -> {
                setCloudFocusable(false);
                showWarningDialog(
                        Lang.tr("Reset buttons of preset ") + (presetSlot + 1),
                        Lang.tr("All buttons on the screen for this game in preset ") + (presetSlot + 1)
                                + Lang.tr(" will be deleted (other presets are not touched)"),
                        () -> {
                            resetAllMappingButtons();
                            Toast.makeText(this, Lang.tr("Buttons reset!"), Toast.LENGTH_SHORT).show();
                            if (cloudView != null) cloudView.setVisibility(View.GONE);
                            if (menuView != null) menuView.setVisibility(View.VISIBLE);
                            updateEditModeUI();
                        });
            }));
            
            card.addView(footer);

            cloudParams = sidePanelParams();

            cloudView = card;
            cloudView.setVisibility(View.GONE);
            windowManager.addView(cloudView, cloudParams);
        } catch (Exception e) {
            Log.e("OVERLAY", "createCloudWindow failed", e);
        }
    }

    // ---------- UI helpers ----------

    private TextView cloudLabel(String text) {
        TextView tv = new TextView(ui());
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#8C92A4"));
        tv.setTextSize(12f);
        tv.setPadding(dpToPx(4), dpToPx(6), 0, dpToPx(4));
        return tv;
    }

    private LinearLayout cloudRow() {
        LinearLayout row = new LinearLayout(ui());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        return row;
    }

    private View cloudDivider() {
        View d = new View(ui());
        d.setBackgroundColor(Color.parseColor("#262B3D"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dpToPx(1)));
        lp.setMargins(0, dpToPx(8), 0, dpToPx(4));
        d.setLayoutParams(lp);
        return d;
    }

    private Button cloudButton(String text, String colorHex, View.OnClickListener l) {
        Button b = new Button(ui());
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(13f);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dpToPx(6), 0, dpToPx(6), 0);
        b.setTag(colorHex);
        styleCloudButton(b, false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dpToPx(40), 1f);
        lp.setMargins(dpToPx(4), dpToPx(2), dpToPx(4), dpToPx(2));
        b.setLayoutParams(lp);
        b.setOnClickListener(l);
        return b;
    }

    private void styleCloudButton(Button b, boolean selected) {
        String hex = b.getTag() instanceof String ? (String) b.getTag() : "#8BE9FD";
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dpToPx(10));
        if (selected) {
            g.setColor(Color.parseColor(hex));
            b.setTextColor(Color.parseColor("#1B1E2E"));
        } else {
            g.setColor(Color.parseColor("#1E2235"));
            g.setStroke(Math.max(1, dpToPx(1)), Color.parseColor(hex));
            b.setTextColor(Color.parseColor(hex));
        }
        b.setBackground(g);
    }

    private void refreshSlotButtons() {
        for (int i = 0; i < 3; i++) {
            if (btnSlot[i] != null) styleCloudButton(btnSlot[i], i == presetSlot);
        }
    }

    private void setCloudFocusable(boolean on) {
        if (settingsTextEditing == on) return;
        // while typing/pasting a code, the keyboard must be released to the system (same as the numeric settings field)
        settingsTextEditing = on;
        updateKbGrab();
        try {
            if (cloudView == null || cloudParams == null || cloudView.getParent() == null) return;
            if (on) {
                cloudParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                cloudParams.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN;
            } else {
                cloudParams.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            }
            windowManager.updateViewLayout(cloudView, cloudParams);
        } catch (Exception ignored) {}
    }

    // ---------- Switch preset ----------

    private void switchPresetSlot(int slot) {
        if (slot == presetSlot || slot < 0 || slot > 2) return;
        if (!batchLoading) savePresetToCloud();      // save the old slot before switching
        presetSlot = slot;
        try {
            getSharedPreferences("MynovoCore", MODE_PRIVATE).edit()
                    .putInt("preset_slot", presetSlot).apply();
        } catch (Exception ignored) {}
        refreshSlotButtons();
        loadPresetFromCloud();
        Toast.makeText(this, Lang.tr("Using preset ") + (presetSlot + 1), Toast.LENGTH_SHORT).show();
    }

    // ---------- Button share code system ----------

    private void onCopyShareCode() {
        String code = encodeShareCode();
        if (code == null) {
            Toast.makeText(this, Lang.tr("No buttons to share in this preset yet"), Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(
                    android.content.ClipData.newPlainText("MynovoPreset", code));
        } catch (Exception ignored) {}
        if (etShareCode != null) etShareCode.setText(code);
        Toast.makeText(this, Lang.tr("Code copied (you can send it to a friend)"), Toast.LENGTH_SHORT).show();
    }

    private String readClipboardText() {
        try {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            android.content.ClipData d = cm != null ? cm.getPrimaryClip() : null;
            if (d != null && d.getItemCount() > 0) {
                CharSequence t = d.getItemAt(0).coerceToText(this);
                if (t != null) return t.toString().trim();
            }
        } catch (Exception ignored) {}
        return "";
    }

    private static final String SHARE_PREFIX = "MNV1:";
    private static final String SHARE_PREFIX2 = "MNV2:";
    private static final int SHARE_MAX_BUTTONS = 60;
    private static final java.util.List<String> SHARE_TYPES = java.util.Arrays.asList(
            "NORMAL", "DPAD", "HIDE_MOUSE", "RAPID_FIRE", "MOUSE_LOCK", "FIRE", "SWIPE", "ZOOM", "HOLD_CURSOR");

    private static boolean near(double a, double b) { return Math.abs(a - b) < 0.004; }
    private static int c100(double v) { return (int) Math.round(v * 100.0); }

    private String encodeShareCode() {
        try {
            savePresetToCloud();
            SharedPreferences prefs = getSharedPreferences(mappingPrefsName(), MODE_PRIVATE);
            String arr = prefs.getString(presetKey(onExternalDisplay()), "");
            if (arr == null || arr.isEmpty() || arr.equals("[]")) return null;
            JSONArray src = new JSONArray(arr);
            int n = Math.min(src.length(), SHARE_MAX_BUTTONS);

            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            java.io.DataOutputStream out = new java.io.DataOutputStream(bos);
            out.writeShort((int) maxScreenWidth);
            out.writeShort((int) maxScreenHeight);
            out.writeByte(n);

            for (int i = 0; i < n; i++) {
                JSONObject b = src.getJSONObject(i);
                int ti = Math.max(0, SHARE_TYPES.indexOf(b.optString("type", "NORMAL")));
                if (b.optInt("tg", 0) == 1) ti |= 0x80;   // high bit = press-to-start/press-to-stop mode
                out.writeByte(ti);
                out.writeShort(b.getInt("x"));
                out.writeShort(b.getInt("y"));

                int key = b.optInt("key", -1);
                double sx = b.optDouble("sx", 1.0), sy = b.optDouble("sy", 1.0);
                int hz = b.optInt("hz", 500);
                boolean flick = b.has("fm") && !(b.optInt("fm", 1) == 1
                        && near(b.optDouble("lm", 0.8), 0.8) && near(b.optDouble("br", 0.8), 0.8)
                        && near(b.optDouble("bg", 0.0), 0.0) && near(b.optDouble("bm", 4.0), 4.0));
                int ims = b.optInt("ims", 100), pms = b.optInt("pms", 25);

                int f = 0;
                if (key != -1) f |= 1;
                if (b.has("size")) f |= 2;
                if (!near(sx, 1.0)) f |= 4;
                if (!near(sy, 1.0)) f |= 8;
                if (hz != 500) f |= 16;
                if (flick) f |= 32;
                if (ims != 100) f |= 64;
                if (pms != 25) f |= 128;
                out.writeByte(f);

                if ((f & 1) != 0) out.writeInt(key);
                if ((f & 2) != 0) out.writeByte(b.getInt("size"));
                if ((f & 4) != 0) out.writeShort(c100(sx));
                if ((f & 8) != 0) out.writeShort(c100(sy));
                if ((f & 16) != 0) out.writeShort(hz);
                if ((f & 32) != 0) {
                    out.writeByte(b.optInt("fm", 1));
                    out.writeShort(c100(b.optDouble("lm", 0.8)));
                    out.writeShort(c100(b.optDouble("br", 0.8)));
                    out.writeShort(c100(b.optDouble("bg", 0.0)));
                    out.writeShort(c100(b.optDouble("bm", 4.0)));
                }
                if ((f & 64) != 0) out.writeShort(ims);
                if ((f & 128) != 0) out.writeShort(pms);
            }
            out.flush();
            byte[] raw = bos.toByteArray();

            java.util.zip.Deflater d = new java.util.zip.Deflater(
                    java.util.zip.Deflater.BEST_COMPRESSION, true); // raw = no header
            d.setInput(raw);
            d.finish();
            byte[] buf = new byte[raw.length + 64];
            int len = d.deflate(buf);
            d.end();

            return SHARE_PREFIX2 + android.util.Base64.encodeToString(buf, 0, len,
                    android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING
                            | android.util.Base64.URL_SAFE);
        } catch (Exception e) {
            return null;
        }
    }

    // ---- Decode the code (supports MNV2 and MNV1) ----
    private JSONArray parseShareCode(String code) {
        try {
            code = code.replaceAll("\\s+", "");
            if (code.startsWith(SHARE_PREFIX2)) {
                return parseShareV2(code.substring(SHARE_PREFIX2.length()));
            }
            if (!code.startsWith(SHARE_PREFIX)) return null;

            byte[] data = android.util.Base64.decode(
                    code.substring(SHARE_PREFIX.length()), android.util.Base64.URL_SAFE);
            java.util.zip.GZIPInputStream gin = new java.util.zip.GZIPInputStream(
                    new java.io.ByteArrayInputStream(data));
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n, total = 0;
            while ((n = gin.read(buf)) > 0) {
                total += n;
                if (total > 512 * 1024) return null; // guard against abnormally large data
                bos.write(buf, 0, n);
            }
            JSONObject o = new JSONObject(bos.toString("UTF-8"));
            return sanitizeShared(o.getJSONArray("b"), o.optInt("w", 0), o.optInt("h", 0));
        } catch (Exception e) {
            return null;
        }
    }

    private JSONArray parseShareV2(String b64) {
        try {
            byte[] data = android.util.Base64.decode(b64, android.util.Base64.URL_SAFE);
            byte[] in2 = java.util.Arrays.copyOf(data, data.length + 1); // dummy byte for raw inflate

            java.util.zip.Inflater inf = new java.util.zip.Inflater(true);
            inf.setInput(in2);
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break;
                bos.write(buf, 0, n);
                if (bos.size() > 64 * 1024) { inf.end(); return null; }
            }
            inf.end();

            java.io.DataInputStream in = new java.io.DataInputStream(
                    new java.io.ByteArrayInputStream(bos.toByteArray()));
            int w = in.readUnsignedShort(), h = in.readUnsignedShort();
            int n = in.readUnsignedByte();
            JSONArray arr = new JSONArray();
            for (int i = 0; i < n && i < SHARE_MAX_BUTTONS; i++) {
                int tb = in.readUnsignedByte();
                int ti = tb & 0x7F;
                if (ti >= SHARE_TYPES.size()) return null;
                JSONObject o = new JSONObject();
                o.put("type", SHARE_TYPES.get(ti));
                if ((tb & 0x80) != 0) o.put("tg", 1);
                o.put("x", (int) in.readShort());
                o.put("y", (int) in.readShort());

                int f = in.readUnsignedByte();
                o.put("key", (f & 1) != 0 ? in.readInt() : -1);
                if ((f & 2) != 0) o.put("size", in.readUnsignedByte());
                if ((f & 4) != 0) o.put("sx", in.readUnsignedShort() / 100.0);
                if ((f & 8) != 0) o.put("sy", in.readUnsignedShort() / 100.0);
                if ((f & 16) != 0) o.put("hz", in.readUnsignedShort());
                if ((f & 32) != 0) {
                    o.put("fm", in.readUnsignedByte());
                    o.put("lm", in.readUnsignedShort() / 100.0);
                    o.put("br", in.readUnsignedShort() / 100.0);
                    o.put("bg", in.readUnsignedShort() / 100.0);
                    o.put("bm", in.readUnsignedShort() / 100.0);
                }
                if ((f & 64) != 0) o.put("ims", in.readUnsignedShort());
                if ((f & 128) != 0) o.put("pms", in.readUnsignedShort());
                arr.put(o);
            }
            return sanitizeShared(arr, w, h);
        } catch (Exception e) {
            return null;
        }
    }

    // Safety check (the code comes from someone else) + rescale positions to our screen size (shared by MNV1/MNV2)
    private JSONArray sanitizeShared(JSONArray src, int w, int h) throws Exception {
        float sx = (w > 0 && maxScreenWidth > 0) ? maxScreenWidth / w : 1f;
        float sy = (h > 0 && maxScreenHeight > 0) ? maxScreenHeight / h : 1f;

        java.util.Set<String> allowed = new java.util.HashSet<>(SHARE_TYPES);
        JSONArray out = new JSONArray();
        boolean hasDpad = false;
        for (int i = 0; i < src.length() && out.length() < SHARE_MAX_BUTTONS; i++) {
            JSONObject b = src.getJSONObject(i);
            String type = b.optString("type", "NORMAL");
            if (!allowed.contains(type)) continue;
            if ("DPAD".equals(type)) { if (hasDpad) continue; hasDpad = true; }
            int x = Math.round(b.getInt("x") * sx);
            int y = Math.round(b.getInt("y") * sy);
            // [FIX ปุ่มไม่ตรง] ปุ่มที่ลากไปค้างแถวขอบจอได้ค่า x/y ติดลบ (หรือเลย maxScreenWidth/Height) อยู่แล้วตั้งแต่ตอนลาก
            // (ไม่มีการ clamp ตอนลาก) การบีบค่าให้อยู่ใน [0, maxScreenWidth]/[0, maxScreenHeight] แบบเดิม
            // จึงดันปุ่มที่วางไว้ติดขอบให้เลื่อนตำแหน่งทุกครั้งที่ export แล้ว import กลับมา แม้บนจอเดียวกัน
            // เปลี่ยนเป็นขอบเขตกว้างขึ้น (เผื่อระยะขอบจอ) ยังกันค่าขยะจากโค้ดที่ไม่ได้มาจากแอปนี้ได้อยู่ แต่ไม่ตัดปุ่มติดขอบทิ้ง
            int marginX = Math.max(1, Math.round(maxScreenWidth * 0.5f));
            int marginY = Math.max(1, Math.round(maxScreenHeight * 0.5f));
            b.put("x", Math.max(-marginX, Math.min((int) maxScreenWidth + marginX, x)));
            b.put("y", Math.max(-marginY, Math.min((int) maxScreenHeight + marginY, y)));
            out.put(b);
        }
        return out.length() > 0 ? out : null;
    }

    // ===================== Import (shared by paste code and import file) =====================

    private void onImportShareCode() {
        String text = etShareCode != null ? etShareCode.getText().toString().trim() : "";
        if (text.isEmpty()) text = readClipboardText();
        if (text.isEmpty()) {
            Toast.makeText(this, Lang.tr("Paste the code in the field first (tap the field, then paste)"), Toast.LENGTH_LONG).show();
            return;
        }
        importFromText(text);
    }

    private void importFromText(String text) {
        final JSONArray parsed = parseShareCode(text);
        if (parsed == null) {
            Toast.makeText(this, Lang.tr("Invalid code/file"), Toast.LENGTH_LONG).show();
            return;
        }
        setCloudFocusable(false);
        final int slotNow = presetSlot + 1;
        showWarningDialog(
                Lang.tr("Import buttons"),
                Lang.tr("Found ") + parsed.length() + Lang.tr(" buttons\nExisting buttons in preset ") + slotNow
                        + Lang.tr(" will be replaced (other presets are not touched)"),
                () -> {
                    try {
                        SharedPreferences prefs = getSharedPreferences(mappingPrefsName(), MODE_PRIVATE);
                        String key = presetKey(onExternalDisplay());
                        prefs.edit()
                                .putString(key, parsed.toString())
                                .putString(key + "_size", (int) maxScreenWidth + "," + (int) maxScreenHeight)
                                .apply();
                        loadPresetFromCloud();
                        if (etShareCode != null) etShareCode.setText("");
                        Toast.makeText(this, Lang.tr("Imported into preset ") + slotNow,
                                Toast.LENGTH_SHORT).show();
                        if (cloudView != null) cloudView.setVisibility(View.GONE);
                        if (menuView != null) menuView.setVisibility(View.VISIBLE);
                        updateEditModeUI();
                    } catch (Exception e) {
                        Toast.makeText(this, Lang.tr("Import failed"), Toast.LENGTH_SHORT).show();
                    }
                });
    }

    // ===================== Export/Import .mnv file =====================

    private void onExportFile() {
        String code = encodeShareCode();
        if (code == null) {
            Toast.makeText(this, Lang.tr("No buttons to export in this preset yet"), Toast.LENGTH_SHORT).show();
            return;
        }
        String safe = targetPackage.replaceAll("[^A-Za-z0-9_.]", "_");
        startPicker("export", code, "mynovo_" + safe + "_p" + (presetSlot + 1) + ".mnv");
    }

    private void onImportFile() {
        startPicker("import", null, null);
    }

    private void startPicker(String mode, String text, String fileName) {
        try {
            setCloudFocusable(false);
            FilePickerActivity.pendingExport = text;
            pickerOpen = true;
            Intent i = new Intent(this, FilePickerActivity.class);
            i.putExtra(FilePickerActivity.EXTRA_MODE, mode);
            if (fileName != null) i.putExtra(FilePickerActivity.EXTRA_NAME, fileName);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            android.os.Bundle opts = null;
            if (Build.VERSION.SDK_INT >= 26 && targetDisplay != null) {
                // open the file picker on the same display as the buttons (in case DeX is used)
                android.app.ActivityOptions ao = android.app.ActivityOptions.makeBasic();
                ao.setLaunchDisplayId(targetDisplay.getDisplayId());
                opts = ao.toBundle();
            }
            startActivity(i, opts);
            // anti-stuck: if the Activity has not appeared after 5 s, stop blocking the shutdown
            handler.postDelayed(() -> { if (!FilePickerActivity.alive) pickerOpen = false; }, 5000);
        } catch (Exception e) {
            pickerOpen = false;
            Toast.makeText(this, Lang.tr("Cannot open the file picker"), Toast.LENGTH_LONG).show();
        }
    }

    // Called by FilePickerActivity when the file has been read
    public void onFileImported(final String text) {
        handler.post(() -> { if (!destroyed) importFromText(text); });
    }

    private Button createSubMenuOption(String text, String colorHex, View.OnClickListener listener) {
        Button btn = new Button(ui());
        btn.setText(text);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(14f);
        btn.setAllCaps(false);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(colorHex));
        bg.setCornerRadius(dpToPx(8));
        btn.setBackground(bg);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dpToPx(50), 1.0f);
        params.setMargins(dpToPx(8), dpToPx(5), dpToPx(8), dpToPx(5));
        btn.setLayoutParams(params);
        btn.setOnClickListener(listener);
        return btn;
    }

    // Change the UI language, then rebuild the menu windows so every label is retranslated.
    // (the on-screen mapping buttons are not touched)
    private void onLanguageClick(String code) {
        if (destroyed || code == null || code.equals(Lang.code())) return;
        Lang.set(this, code);
        rebuildMenusForLanguage();
        try { startForegroundServiceForAndroid16(); } catch (Throwable ignored) {}
    }

    private void rebuildMenusForLanguage() {
        if (destroyed || windowManager == null) return;
        try {
            if (isWaitingToggleKey) cancelToggleKeyWait();
            if (isWaitingForKey) cancelKeyWait();
            closeButtonSettings();
            setConfigFocusable(false); // [LINKS]
            endScreenDrag(false);
            removeViewSafely(menuView);
            removeViewSafely(addMenuView);
            removeViewSafely(iconSettingsView);
            removeViewSafely(cloudView);
            btnToggleKeyRef = null;
            btnFpsToggleRef = null;
            btnRecoilToggle = null;
            btnRecoilDown = null;
            btnRecoilUp = null;
            etShareCode = null;
            java.util.Arrays.fill(btnSlot, null);
            java.util.Arrays.fill(btnRateOpt, null);
            btnRecToggle = null;
            btnReplayToggle = null;
            btnReplaySave = null;
            btnRecKey = null;
            btnReplayKey = null;
            java.util.Arrays.fill(btnReplaySecs, null);

            createMenuWindow();
            createAddMenuWindow();
            createIconSettingsWindow();
            createCloudWindow();

            // stay on the System Settings page so the person sees the change right away
            if (menuView != null) menuView.setVisibility(View.GONE);
            if (iconSettingsView != null) iconSettingsView.setVisibility(View.VISIBLE);
            isMenuShown = true;
            if (floatingView != null) floatingView.setVisibility(View.GONE);
            bringCursorToFront();
            updateEditModeUI();
        } catch (Exception e) {
            Log.e("LANG", "rebuildMenusForLanguage failed", e);
        }
    }

    // ===== [REC WINDOW] opened by the camera icon on the bottom bar (edit mode only) =====
    private View recView = null;
    private WindowManager.LayoutParams recParams;

    // Mouse wheel scrolls the open overlay window
    private android.widget.ScrollView findScroll(View v) {
        if (v instanceof android.widget.ScrollView) return (android.widget.ScrollView) v;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                android.widget.ScrollView s = findScroll(g.getChildAt(i));
                if (s != null) return s;
            }
        }
        return null;
    }

    // Frame-synced wheel scrolling: fast wheel notches add up into one target
    private android.widget.ScrollView wheelScrollView;
    private int wheelScrollTarget;
    private int wheelScrollLastY;
    private final Runnable wheelScrollStep = new Runnable() {
        @Override
        public void run() {
            android.widget.ScrollView s = wheelScrollView;
            if (s == null) return;
            int y = s.getScrollY();
            int diff = wheelScrollTarget - y;
            // Stop when done, closed, or the user dragged the list by hand
            if (diff == 0 || y != wheelScrollLastY || !s.isAttachedToWindow()) {
                wheelScrollView = null;
                return;
            }
            int step = Math.round(diff * 0.25f);
            if (step == 0) step = diff > 0 ? 1 : -1;
            s.scrollTo(0, y + step);
            wheelScrollLastY = s.getScrollY();
            if (wheelScrollLastY == y) {
                wheelScrollView = null;
                return;
            }
            s.postOnAnimation(this);
        }
    };

    private void smoothWheelScroll(android.widget.ScrollView s, int dy) {
        if (s.getChildCount() == 0) return;
        int max = Math.max(0, s.getChildAt(0).getHeight()
                + s.getPaddingTop() + s.getPaddingBottom() - s.getHeight());
        boolean running = wheelScrollView == s;
        if (!running && wheelScrollView != null) wheelScrollView.removeCallbacks(wheelScrollStep);
        int base = running ? wheelScrollTarget : s.getScrollY();
        wheelScrollTarget = Math.max(0, Math.min(max, base + dy));
        wheelScrollLastY = s.getScrollY();
        wheelScrollView = s;
        s.removeCallbacks(wheelScrollStep);
        s.postOnAnimation(wheelScrollStep);
    }

    private boolean scrollOpenWindow(float amount) {
        View[] wins = {ratioPageView, recView, restSetView, crosshairSetView, cursorSetView, buttonSettingsView, cloudView, iconSettingsView, addMenuView};
        for (View w : wins) {
            if (w == null || w.getParent() == null || w.getVisibility() != View.VISIBLE) continue;
            android.widget.ScrollView s = findScroll(w);
            if (s == null) continue;
            smoothWheelScroll(s, amount > 0 ? -dpToPx(70) : dpToPx(70));
            return true;
        }
        return false;
    }

    private void openRecWindow() {
        if (destroyed || windowManager == null) return;
        try {
            if (isWaitingForKey) cancelKeyWait();
            closeSubWindows();
            if (menuView != null) menuView.setVisibility(View.GONE);
            if (floatingView != null) floatingView.setVisibility(View.GONE);

            LinearLayout card = sidePanel(recNormalPage ? "อัดคลิปปกติ" : Lang.tr("Screen recording"), v -> {
                if (recNormalPage) { showRecPage(false); return; }
                closeRecWindow();
                if (menuView != null) menuView.setVisibility(View.VISIBLE);
                isMenuShown = true;
                updateEditModeUI();
            });

            addSideScroll(card, recNormalPage ? createNormalRecRow() : createRecRow());

            recParams = sidePanelParams();

            recView = card;
            windowManager.addView(recView, recParams);
            bringCursorToFront();
            updateEditModeUI();
            syncButtonsVisibility(); // hides the bottom bar while this window is open
        } catch (Exception e) {
            recView = null;
            Log.e("REC", "openRecWindow failed", e);
        }
    }

    private void closeRecWindow() {
        if (hkWait != 0) cancelHkWait();
        try {
            if (recView != null && recView.getParent() != null && windowManager != null) {
                windowManager.removeView(recView);
            }
        } catch (Exception ignored) {}
        recView = null;
        btnRecToggle = null;
        btnReplayToggle = null;
        btnReplaySave = null;
        btnRecKey = null;
        btnReplayKey = null;
        java.util.Arrays.fill(btnReplaySecs, null);
        syncButtonsVisibility(); // bring the bottom bar back
        syncMenuBar(); // [BAR HIDE]
    }

    private void closeSubWindows() {
        closeRestSettings(); // [REST]
        closeCrosshairSettings(); // [AIM]
        closeCursorSettings(); // [CURSOR WINDOW]
        closeRatioPage(); // [16:9 PAGE]
        closeRecWindow();
        closeButtonSettings();
        setConfigFocusable(false); // [LINKS]
            endScreenDrag(false);
        if (addMenuView != null) addMenuView.setVisibility(View.GONE);
        if (iconSettingsView != null) iconSettingsView.setVisibility(View.GONE);
        if (cloudView != null) cloudView.setVisibility(View.GONE);
        isMenuShown = false;
    }

    private void toggleMenu() {
        if (isMenuShown) {
            menuView.setVisibility(View.GONE);
            closeSubWindows();
            isMenuShown = false;
            if (floatingView != null) floatingView.setVisibility(View.VISIBLE);
        } else {
            // [ICON GUARD] never hide the icon unless the menu window really exists on screen
            if (menuView == null || menuView.getParent() == null) {
                if (menuView == null) createMenuWindow();
                else reattachMenu();
            }
            if (menuView == null || menuView.getParent() == null) {
                Toast.makeText(this, "เมนูเปิดไม่ได้บนเครื่องนี้ ลองปิดแล้วเปิดแอปใหม่", Toast.LENGTH_LONG).show();
                return;
            }
            menuView.setVisibility(View.VISIBLE);
            isMenuShown = true;
            if (floatingView != null) floatingView.setVisibility(View.GONE);
        }
        updateEditModeUI();
        // [ICON GUARD] if the menu still is not on screen shortly after, bring the icon back
        if (isMenuShown) handler.postDelayed(() -> {
            if (destroyed || !isMenuShown || menuView == null || floatingView == null) return;
            if (menuView.getVisibility() != View.VISIBLE) return; // another page replaced the menu
            if (menuView.getParent() != null && menuView.getWindowVisibility() == View.VISIBLE
                    && menuView.getWidth() > 0) return;
            Log.w("OVERLAY", "menu did not appear, restoring icon");
            menuView.setVisibility(View.GONE);
            isMenuShown = false;
            floatingView.setVisibility(View.VISIBLE);
            updateEditModeUI();
        }, 600);
    }

    private void reattachMenu() {
        if (windowManager == null || menuParams == null) return;
        try {
            windowManager.addView(menuView, menuParams);
        } catch (Exception e) {
            Log.w("OVERLAY", "menu re-add failed: " + e);
        }
    }

    private void addNewMappingButton(String type, int posX, int posY, boolean askKey, int savedKey, boolean useStagger) {
        if (destroyed) return;
        try {
            final FrameLayout mapBtnContainer = new FrameLayout(ui());
            mapBtnContainer.setTag(type);

            final int mainSize = type.equals("DPAD") ? dpadSize : dpToPx(globalBtnSizeDp);
            int subSize = dpToPx(20);
            int padding = dpToPx(10);
            final int containerSize = mainSize + (padding * 2);

            int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
            if (!isEditModeActive()) {
                flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            }

            final WindowManager.LayoutParams btnParams = new WindowManager.LayoutParams(
                    containerSize, containerSize, overlayType(), flags, PixelFormat.TRANSLUCENT
            );
            btnParams.gravity = Gravity.TOP | Gravity.START;
            btnParams.alpha = btnWindowAlpha;
            mapBtnContainer.setAlpha("DPAD".equals(type) && !isEditModeActive() ? 0f : globalBtnAlpha);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                btnParams.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            }

            // [CENTER NEW BUTTON] เดิม useStagger ทำให้ปุ่มใหม่กระจายตำแหน่งแบบสุ่มตามจำนวนปุ่มที่มีอยู่
            // ตอนนี้ตัดพฤติกรรมนั้นออก: ปุ่มใหม่ทุกปุ่มเริ่มที่ posX/posY ที่ส่งมา (กลางจอ) เสมอ
            btnParams.x = posX;
            btnParams.y = posY;

            if (type.equals("DPAD")) {
                ImageView dpadImgView = new ImageView(ui());
                int dpadResId = getDrawableId("ic_dpad_blue", 0);
                if (dpadResId != 0) {
                    dpadImgView.setImageResource(dpadResId);
                } else {
                    dpadImgView.setBackground(makeButtonBg());
                }
                dpadImgView.setScaleType(ImageView.ScaleType.FIT_CENTER);
                FrameLayout.LayoutParams imgParams = new FrameLayout.LayoutParams(mainSize, mainSize);
                imgParams.gravity = Gravity.CENTER;
                dpadImgView.setLayoutParams(imgParams);
                dpadImgView.setTag("DPAD_IMG");
                mapBtnContainer.addView(dpadImgView);

                dPadController = new DPadController(mapBtnContainer, handler, new DPadController.Host() {
                    @Override public int getDpadSize() { return dpadSize; }
                    @Override public boolean isDestroyed() { return destroyed; }
                });
                // [FLASH TAP] apply the saved on/off state
                dPadController.setFlashTap(flashTapOn);
                dPadController.setSpeedLevel(dpadSpeedLevel); // [DPAD SPEED]
                dPadController.setRadiusRatio(dpadRadiusPct / 100f); // [DPAD RADIUS]
            }

            TextView mapBtn = new TextView(ui());
            mapBtn.setTextColor(Color.WHITE);
            mapBtn.setTypeface(null, android.graphics.Typeface.BOLD);
            mapBtn.setGravity(Gravity.CENTER);
            mapBtn.setTextSize(12f);
            mapBtn.setMaxLines(1);
            mapBtn.setPadding(dpToPx(1), 0, dpToPx(1), 0);
            mapBtn.setShadowLayer(4f, 0f, 0f, Color.BLACK);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                mapBtn.setAutoSizeTextTypeUniformWithConfiguration(8, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
            }

            if (type.equals("DPAD")) {
                mapBtn.setText("");
            } else {
                String label;
                if (type.equals("HIDE_MOUSE")) {
                    int fpsEyeRes = getDrawableId("btn_fps_eye", 0);
                    if (fpsEyeRes != 0) {
                        mapBtn.setBackgroundResource(fpsEyeRes);
                        label = "";
                    } else {
                        label = "VIEW";
                        mapBtn.setBackground(makeButtonBg());
                    }
                }
                else if (type.equals("RAPID_FIRE")) {
                    label = "RAPID";
                    mapBtn.setBackground(makeRapidBg());
                }
                else if (type.equals("HOLD_CURSOR")) {
                    label = "HOLD";
                    mapBtn.setBackground(makeButtonBg());
                }
                else if (type.equals("MOUSE_LOCK")) {
                    label = "LOCK";
                    mapBtn.setBackground(makeButtonBg());
                }
                else if (type.equals("FIRE")) {
                    int fireRes = getDrawableId("btn_fire", 0);
                    if (fireRes != 0) {
                        mapBtn.setBackgroundResource(fireRes);
                        label = "";
                    } else {
                        label = Lang.tr("Fire");
                        mapBtn.setBackground(makeButtonBg());
                    }
                }
                else if (type.equals("NORMAL")) {
                    int tapRes = getDrawableId("btn_circle_outline", 0);
                    if (tapRes != 0) {
                        mapBtn.setBackgroundResource(tapRes);
                        label = "";
                    } else {
                        label = "?";
                        mapBtn.setBackground(makeButtonBg());
                    }
                }
                else {
                    label = "?";
                    mapBtn.setBackground(makeButtonBg());
                }
                mapBtn.setText(label);
            }

            FrameLayout.LayoutParams mainParams = new FrameLayout.LayoutParams(mainSize, mainSize);
            mainParams.gravity = Gravity.CENTER;
            mapBtn.setLayoutParams(mainParams);
            mapBtnContainer.addView(mapBtn);

            buttonTextViewMap.put(mapBtnContainer, mapBtn);

            ImageView btnClose = new ImageView(ui());
            btnClose.setImageResource(getDrawableId("ic_close", android.R.drawable.ic_menu_close_clear_cancel));
            btnClose.setScaleType(ImageView.ScaleType.FIT_CENTER);
            btnClose.setTag("BTN_CLOSE");
            btnClose.setVisibility(isEditModeActive() ? View.VISIBLE : View.GONE);
            FrameLayout.LayoutParams closeParams = new FrameLayout.LayoutParams(subSize, subSize);
            closeParams.gravity = Gravity.TOP | Gravity.END;
            btnClose.setLayoutParams(closeParams);
            btnClose.setClickable(true); btnClose.setFocusable(true);
            btnClose.setOnClickListener(v -> {
                try {
                    if (pendingMappingButton == mapBtnContainer) cancelKeyWait();
                    if ("DPAD".equals(mapBtnContainer.getTag())) {
                        if (dPadController != null) dPadController.release();
                        dPadController = null;
                    }
                    removeRapidData(mapBtnContainer);
                    windowManager.removeView(mapBtnContainer);
                    mappingButtons.remove(mapBtnContainer);
                    buttonKeyMap.remove(mapBtnContainer);
                    buttonTextViewMap.remove(mapBtnContainer);
                    buttonSizeDpMap.remove(mapBtnContainer);
                    buttonAlphaMap.remove(mapBtnContainer);
                    buttonSensXMap.remove(mapBtnContainer);
                    buttonSensYMap.remove(mapBtnContainer);
                    buttonSensYDownMap.remove(mapBtnContainer);
                    buttonSensYDownOnMap.remove(mapBtnContainer);
                    buttonDelayMap.remove(mapBtnContainer); buttonHzMap.remove(mapBtnContainer); buttonSteadyMap.remove(mapBtnContainer);
                    buttonFlickMap.remove(mapBtnContainer);
                    savePresetToCloud();
                    syncEditXyPad(); // [EDIT XY PAD]
                } catch (Exception ignored) {}
            });
            mapBtnContainer.addView(btnClose);

            mapBtn.setOnTouchListener(new View.OnTouchListener() {
                private int initialX, initialY;
                private float initialTouchX, initialTouchY;
                private boolean isMoved = false;
                private boolean handledAsDouble = false; // ตอนนี้หมายถึง "กดค้างเปิดหน้าตั้งค่าไปแล้ว"
                // [LONG-PRESS] กดค้างเปิดหน้าตั้งค่าปุ่ม (เดิมแตะ 2 ครั้ง)
                private final Runnable longPressRun = () -> {
                    if (isMoved || !isEditModeActive()) return;
                    handledAsDouble = true;
                    if (isWaitingForKey) cancelKeyWait();
                    openButtonSettings(mapBtnContainer);
                };

                @Override
                public boolean onTouch(View v, MotionEvent event) {
                    if (!isEditModeActive()) return false;

                    switch (event.getAction()) {
                        case MotionEvent.ACTION_DOWN: {
                            // [MS_L FIX] left click again on the button that shows "..." assigns left click
                            if (event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE
                                    && isWaitingForKey && pendingMappingButton == mapBtnContainer
                                    && android.os.SystemClock.uptimeMillis() - keyWaitStartTime >= DOUBLE_CLICK_TIME_DELTA) {
                                handler.removeCallbacks(longPressRun);
                                handledAsDouble = true;
                                if ((event.getButtonState() & MotionEvent.BUTTON_SECONDARY) != 0) {
                                    assignMouseRightToPending();
                                } else {
                                    assignMouseLeftToPending();
                                }
                                return true;
                            }
                            initialX = btnParams.x; initialY = btnParams.y;
                            initialTouchX = event.getRawX(); initialTouchY = event.getRawY();
                            isMoved = false;
                            handledAsDouble = false;

                            handler.removeCallbacks(longPressRun);
                            handler.postDelayed(longPressRun, android.view.ViewConfiguration.getLongPressTimeout());
                            return true;
                        }

                        case MotionEvent.ACTION_MOVE: {
                            if (handledAsDouble) return true;
                            int deltaX = (int) (event.getRawX() - initialTouchX);
                            int deltaY = (int) (event.getRawY() - initialTouchY);
                            if (Math.abs(deltaX) > dpToPx(5) || Math.abs(deltaY) > dpToPx(5)) {
                                isMoved = true;
                                handler.removeCallbacks(longPressRun);
                                btnParams.x = initialX + deltaX;
                                btnParams.y = initialY + deltaY;
                                windowManager.updateViewLayout(mapBtnContainer, btnParams);
                            }
                            return true;
                        }

                        case MotionEvent.ACTION_UP:
                        case MotionEvent.ACTION_CANCEL: {
                            handler.removeCallbacks(longPressRun);
                            if (handledAsDouble) { handledAsDouble = false; return true; }
                            if (event.getAction() == MotionEvent.ACTION_CANCEL) return true;
                            if (isMoved) {
                                savePresetToCloud();
                                syncEditXyPad(); // [EDIT XY PAD]
                            } else {
                                if (!"DPAD".equals(mapBtnContainer.getTag())) startKeyWait(mapBtnContainer);
                            }
                            return true;
                        }
                    }
                    return false;
                }
            });

            windowManager.addView(mapBtnContainer, btnParams);
            bringCursorToFront();
            mappingButtons.add(mapBtnContainer);
            buttonGen++;
            // [fix: buttons not appearing together] while a whole preset is loading, keep each new button hidden;
            // loadPresetFromCloud() reveals all of them in a single pass afterwards.
            if (batchLoading) mapBtnContainer.setAlpha(0f);
            if (!isTargetInForeground) mapBtnContainer.setAlpha(0f); // [NO-BLINK] alpha, not GONE

            if ("FIRE".equals(type) && savedKey == -1) {
                savedKey = makeKeyId(60001, 0);
            }

            if (savedKey != -1) {
                buttonKeyMap.put(mapBtnContainer, savedKey);
                restoreLabel(mapBtnContainer);
            }
            if (!batchLoading) updateEditModeUI();

            // [1-TAP ADD] show "..." right away so the next key press lands on this button
            if (askKey) startKeyWait(mapBtnContainer);

            if (askKey || useStagger) savePresetToCloud();
        } catch (Exception e) {
            Log.e("OVERLAY", "addNewMappingButton failed", e);
            // [DEBUG] แสดงสาเหตุที่เพิ่มปุ่มไม่ได้ (เช่น ระบบจำกัดจำนวนหน้าต่าง overlay) แทนที่จะเงียบหาย
            if (!batchLoading) {
                try {
                    Toast.makeText(this, "เพิ่มปุ่มไม่ได้ (ตอนนี้มี " + mappingButtons.size() + " ปุ่ม): "
                            + e.getClass().getSimpleName() + ": " + e.getMessage(), Toast.LENGTH_LONG).show();
                } catch (Throwable ignored) {}
            }
        }
    }

    private void applyButtonSize(View container, int sizeDp) {
        try {
            int main = dpToPx(sizeDp);
            int total = main + dpToPx(10) * 2;
            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) container.getLayoutParams();
            if (lp != null) {
                float cx = lp.x + lp.width / 2f;
                float cy = lp.y + lp.height / 2f;
                lp.width = total;
                lp.height = total;
                lp.x = Math.round(cx - total / 2f);
                lp.y = Math.round(cy - total / 2f);
                windowManager.updateViewLayout(container, lp);
            }
            TextView tv = buttonTextViewMap.get(container);
            if (tv != null) {
                android.view.ViewGroup.LayoutParams p = tv.getLayoutParams();
                p.width = main;
                p.height = main;
                tv.setLayoutParams(p);
            }
            buttonSizeDpMap.put(container, sizeDp);
        } catch (Exception ignored) {}
    }

    private void applyGlobalButtonSize(int dp) {
        globalBtnSizeDp = dp;
        for (View b : new ArrayList<>(mappingButtons)) {
            if (b == null || "DPAD".equals(b.getTag())) continue;
            applyButtonSize(b, dp);
        }
    }

    private void applyButtonAlpha(View container, float a) {
        try {
            container.setAlpha("DPAD".equals(container.getTag()) && !isEditModeActive() ? 0f : a);
            buttonAlphaMap.put(container, a);
        } catch (Exception ignored) {}
    }

    private void applyGlobalButtonAlpha(float a) {
        globalBtnAlpha = Math.max(BTN_MIN_ALPHA, Math.min(1.0f, a));
        for (View b : new ArrayList<>(mappingButtons)) {
            if (b == null) continue;
            applyButtonAlpha(b, globalBtnAlpha);
        }
    }

    private String buttonTypeName(String type) {
        if ("DPAD".equals(type)) return Lang.tr("Joystick");
        if ("HIDE_MOUSE".equals(type)) return Lang.tr("View");
        if ("HOLD_CURSOR".equals(type)) return Lang.tr("ปลดเมาส์ชั่วคราว");
        if ("RAPID_FIRE".equals(type)) return Lang.tr("Rapid tap");
        if ("MOUSE_LOCK".equals(type)) return Lang.tr("Mouse lock");
        if ("SWIPE".equals(type)) return Lang.tr("Swipe");
        if ("ZOOM".equals(type)) return Lang.tr("Zoom");
        if ("FIRE".equals(type)) return Lang.tr("Fire");
        return Lang.tr("Tap");
    }

    private void closeButtonSettings() {
        if (dpadWaitSlot >= 0) {
            if (cancelDpadWaitRunnable != null) handler.removeCallbacks(cancelDpadWaitRunnable);
            cancelDpadWaitRunnable = null;
            dpadWaitSlot = -1;
        }
        java.util.Arrays.fill(btnDpadKey, null);
        btnFlashOn = null;
        btnFlashOff = null;
        try {
            if (buttonSettingsView != null && buttonSettingsView.getParent() != null) {
                windowManager.removeView(buttonSettingsView);
            }
        } catch (Exception ignored) {}
        buttonSettingsView = null;
        // [KB] closing the button settings while typing a number -> resume grabbing
        if (settingsTextEditing) {
            settingsTextEditing = false;
            updateKbGrab();
        }
    }

    private void openButtonSettings(final View container) {
        if (destroyed || container == null) return;
        closeButtonSettings();
        try {
            final boolean isDpad = "DPAD".equals(container.getTag());
            final String type = container.getTag() != null ? container.getTag().toString() : "NORMAL";

            final LinearLayout outer = sidePanel(Lang.tr("Button Settings"), v -> {
                savePresetToCloud();
                closeButtonSettings();
                updateEditModeUI();
            });

            Integer keyId = buttonKeyMap.get(container);
            String keyText = isDpad ? dpadKeysLabel()
                    : (keyId != null ? labelOfId(keyId) : Lang.tr("not assigned"));
            TextView tvSub = new TextView(ui());
            tvSub.setText(buttonTypeName(type) + Lang.tr("  |  Key: ") + keyText);
            tvSub.setTextColor(Color.parseColor("#8BE9FD"));
            tvSub.setTextSize(13f);
            tvSub.setGravity(Gravity.CENTER);
            tvSub.setPadding(0, 0, 0, dpToPx(6));
            outer.addView(tvSub);

            final LinearLayout layout = new LinearLayout(ui());
            layout.setOrientation(LinearLayout.VERTICAL);
            addSideScroll(outer, layout);

            if ("HIDE_MOUSE".equals(type)) {
                // [HOLD CURSOR] temporary mouse unlock key
                LinearLayout holdRow = cloudRow();
                btnHoldCursorKey = createSubMenuOption("", "#2E3447", v -> startHkWait(3));
                btnHoldCursorKey.setTextSize(12f);
                holdRow.addView(btnHoldCursorKey);
                layout.addView(holdRow);
                LinearLayout holdClearRow = cloudRow();
                holdClearRow.addView(createSubMenuOption(Lang.tr("ล้างคีย์ปลดเมาส์"), "#FF5555", v -> {
                    cancelHkWait();
                    holdCursorKeyId = -1;
                    saveHoldCursorKey();
                    refreshHoldCursorKeyUi();
                }));
                layout.addView(holdClearRow);
                refreshHoldCursorKeyUi();

                addSensRow(layout, container, 0); // X speed
                addSensRow(layout, container, 1); // Y speed
                addYDownSettings(layout, container); // [Y-DOWN]

                // [removed] the "X axis boost" and "stickiness" rows were removed from the View settings.
                // An empty group is kept only because addFlickSettings() needs it for the Constant/Bit switch.
                final LinearLayout constExtra = new LinearLayout(ui());
                constExtra.setOrientation(LinearLayout.VERTICAL);
                layout.addView(constExtra);

                addHzRow(layout, container);
                Integer stNow = buttonSteadyMap.get(container);
                addIntRow(layout, "ความนิ่ง (0 = ปิด): ", 0, 10, stNow != null ? stNow : 0, v -> {
                    buttonSteadyMap.put(container, v);
                    applyViewSettingsFromButton();
                });
                addFlickSettings(layout, container, constExtra);
                addCorrectionSettings(layout, container);
                addStraightLineSettings(layout, container);
                addFreefireSettings(layout, container);
            }

            if (isDpad) {
                addDpadKeySettings(layout);
            }

            // [MS_L FIX] assign left click without having to capture a real click
            if ("NORMAL".equals(type) || "RAPID_FIRE".equals(type)) {
                Button btnMsL = createSubMenuOption("ตั้งเป็นคลิกซ้าย (MS_L)", "#2E3447", null);
                btnMsL.setOnClickListener(v -> setLeftClickButton(container));
                layout.addView(btnMsL);
            }

            // [RECOIL MOVED] recoil compensation is set from the fire button's settings
            // [BUTTON DELAY] every tap button; not rapid tap, joystick or view/lock
            if (!"RAPID_FIRE".equals(type) && !"DPAD".equals(type)
                    && !"HIDE_MOUSE".equals(type) && !"MOUSE_LOCK".equals(type) && !"HOLD_CURSOR".equals(type)) {
                addDelayRow(layout, container);
            }
            if ("FIRE".equals(type)) {
                layout.addView(createRecoilRow());
                addFireRapidSettings(layout, container);
            }

            if ("RAPID_FIRE".equals(type)) {
                layout.addView(createSettingsLabel(Lang.tr("Rapid tap mode")));
                LinearLayout rapidModeRow = new LinearLayout(ui());
                rapidModeRow.setOrientation(LinearLayout.HORIZONTAL);
                rapidModeRow.setGravity(Gravity.CENTER);
                final Button btnRapidHold = createSubMenuOption(Lang.tr("Hold to repeat"), "#2E3447", null);
                final Button btnRapidToggle = createSubMenuOption(Lang.tr("Press start/stop"), "#2E3447", null);
                rapidModeRow.addView(btnRapidHold);
                rapidModeRow.addView(btnRapidToggle);
                layout.addView(rapidModeRow);
                final Runnable refreshRapidMode = () -> {
                    boolean tg = isRapidToggle(container);
                    styleModeButton(btnRapidHold, !tg);
                    styleModeButton(btnRapidToggle, tg);
                };
                btnRapidHold.setOnClickListener(v -> {
                    buttonRapidToggleMap.put(container, false);
                    rapidStop(container);
                    refreshRapidMode.run();
                    savePresetToCloud();
                });
                btnRapidToggle.setOnClickListener(v -> {
                    buttonRapidToggleMap.put(container, true);
                    refreshRapidMode.run();
                    savePresetToCloud();
                });
                refreshRapidMode.run();

                Integer r = buttonIntervalMap.get(container);
                addIntRow(layout, Lang.tr("Interval between taps (ms): "), 1, 500, r != null ? r : 100,
                        v -> buttonIntervalMap.put(container, v));
                Integer p = buttonPressMsMap.get(container);
                addIntRow(layout, Lang.tr("Click duration (ms): "), 1, 100, p != null ? p : 25,
                        v -> buttonPressMsMap.put(container, v));
            }

            

            buttonSettingsParams = sidePanelParams();

            buttonSettingsView = outer;
            windowManager.addView(buttonSettingsView, buttonSettingsParams);
            bringCursorToFront();
            updateEditModeUI();
        } catch (Exception e) {
            Log.e("OVERLAY", "openButtonSettings failed", e);
        }
    }

    private void addFireRapidSettings(LinearLayout layout, final View container) {
        layout.addView(createSettingsLabel("แตะรัว (กดปุ่มค้าง)"));
        LinearLayout row = new LinearLayout(ui());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        final Button off = createSubMenuOption("ปิด", "#2E3447", null);
        final Button on = createSubMenuOption("เปิด", "#2E3447", null);
        row.addView(off);
        row.addView(on);
        layout.addView(row);
        final Runnable refresh = () -> {
            boolean r = Boolean.TRUE.equals(buttonFireRapidMap.get(container));
            styleModeButton(off, !r);
            styleModeButton(on, r);
        };
        off.setOnClickListener(v -> {
            buttonFireRapidMap.put(container, false);
            rapidStop(container);
            refresh.run();
            savePresetToCloud();
        });
        on.setOnClickListener(v -> {
            buttonFireRapidMap.put(container, true);
            refresh.run();
            savePresetToCloud();
        });
        refresh.run();

        LinearLayout keyRow = cloudRow();
        btnFireRapidKey = createSubMenuOption("", "#2E3447", v -> startHkWait(4));
        keyRow.addView(btnFireRapidKey);
        keyRow.addView(createSubMenuOption("ใช้คลิกซ้าย", "#2E3447", v -> {
            cancelHkWait();
            saveFireRapidKey(-1);
            refreshFireRapidKeyUi();
        }));
        keyRow.addView(createSubMenuOption("ใช้คลิกขวา", "#2E3447", v -> {
            cancelHkWait();
            saveFireRapidKey(makeKeyId(60002, 0));
            refreshFireRapidKeyUi();
        }));
        layout.addView(keyRow);
        refreshFireRapidKeyUi();

        Integer r = buttonIntervalMap.get(container);
        addIntRow(layout, Lang.tr("Interval between taps (ms): "), 1, 500, r != null ? r : 100,
                v -> buttonIntervalMap.put(container, v));
        Integer p = buttonPressMsMap.get(container);
        addIntRow(layout, Lang.tr("Click duration (ms): "), 1, 100, p != null ? p : 25,
                v -> buttonPressMsMap.put(container, v));
    }

    private void savePresetToCloud() {
        if (batchLoading) return;
        final String key = presetKey(onExternalDisplay());
        final String json;
        try {
            JSONArray jsonArray = new JSONArray();
            for (View btn : new ArrayList<>(mappingButtons)) {
                if (btn == null) continue;
                WindowManager.LayoutParams p = (WindowManager.LayoutParams) btn.getLayoutParams();
                if (p == null) continue;

                JSONObject obj = new JSONObject();
                obj.put("x", p.x);
                obj.put("y", p.y);
                obj.put("type", btn.getTag() != null ? btn.getTag().toString() : "NORMAL");
                Integer kc = buttonKeyMap.get(btn);
                obj.put("key", kc != null ? kc : -1);
                Integer sz = buttonSizeDpMap.get(btn);
                if (sz != null) obj.put("size", sz);
                Float sxv = buttonSensXMap.get(btn);
                if (sxv != null) obj.put("sx", (double) sxv);
                Float syv = buttonSensYMap.get(btn);
                if (syv != null) obj.put("sy", (double) syv);
                Float sydv = buttonSensYDownMap.get(btn); // [Y-DOWN]
                if (sydv != null) obj.put("syd", (double) sydv);
                Boolean sydonv = buttonSensYDownOnMap.get(btn);
                if (sydonv != null) obj.put("sydon", (boolean) sydonv);
                Integer dlv = buttonDelayMap.get(btn);
                if (dlv != null) obj.put("dl", (int) dlv);
                Integer hzv = buttonHzMap.get(btn);
                if (hzv != null) obj.put("hz", (int) hzv);
                Integer stv = buttonSteadyMap.get(btn);
                if (stv != null) obj.put("st", (int) stv);
                float[] fc = buttonFlickMap.get(btn);
                if (fc != null) {
                    obj.put("fm", (int) fc[0]);
                    obj.put("lm", (double) fc[1]);
                    obj.put("br", (double) fc[2]);
                    obj.put("bg", (double) fc[3]);
                    obj.put("bm", (double) fc[4]);
                    obj.put("ty", (double) (fc.length > 5 ? fc[5] : 9.0));
                    obj.put("sl", fc.length > 6 ? (int) fc[6] : 0);
                    obj.put("sa", (double) (fc.length > 7 ? fc[7] : 10.0));
                    obj.put("ss", (double) (fc.length > 8 ? fc[8] : 0.8));
                    obj.put("yl", fc.length > 9 ? (int) fc[9] : (fc.length > 6 ? (int) fc[6] : 0));
                    obj.put("ya", (double) (fc.length > 10 ? fc[10] : (fc.length > 7 ? fc[7] : 10.0)));
                    obj.put("ys", (double) (fc.length > 11 ? fc[11] : (fc.length > 8 ? fc[8] : 0.8)));
                    obj.put("dx", (double) (fc.length > 12 ? fc[12] : 20.0));
                    obj.put("dy", (double) (fc.length > 13 ? fc[13] : 20.0));
                    obj.put("bx", (double) (fc.length > 14 ? fc[14] : 1.0));
                    obj.put("by", (double) (fc.length > 15 ? fc[15] : 1.0));
                    if (fc.length > 19) {
                        obj.put("ce", (double) fc[16]);
                        obj.put("cm", (double) fc[17]);
                        obj.put("cs", (double) fc[18]);
                        obj.put("ci", (double) fc[19]);
                    }
                    if (fc.length > 22) {
                        obj.put("fp", (double) fc[20]);
                        obj.put("fa", (double) fc[21]);
                        obj.put("fz", (double) fc[22]);
                    }
                }
                Integer rr = buttonIntervalMap.get(btn);
                if (rr != null) obj.put("ims", (int) rr);
                Boolean tgv = buttonRapidToggleMap.get(btn);
                if (tgv != null) obj.put("tg", tgv ? 1 : 0);
                Integer pp = buttonPressMsMap.get(btn);
                if (pp != null) obj.put("pms", (int) pp);
                if (Boolean.TRUE.equals(buttonFireRapidMap.get(btn))) obj.put("rf", 1);
                jsonArray.put(obj);
            }
            json = jsonArray.toString();
        } catch (Exception e) {
            return;
        }
        try {
            SharedPreferences prefs = getSharedPreferences(mappingPrefsName(), MODE_PRIVATE);
            prefs.edit()
                    .putString(key, json)
                    .putString(key + "_size", (int) maxScreenWidth + "," + (int) maxScreenHeight)
                    .apply();
        } catch (Exception ignored) {}
    }

    private void loadPresetFromCloud() {
        handler.post(() -> {
            if (destroyed) return;
            batchLoading = true;
            revealPending = true; // [NO-BLINK] keep every new button invisible until all of them are ready
            handler.removeCallbacks(revealButtonsRunnable);
            try {
                stopAllRapidTaps();
                for (View btn : mappingButtons) {
                    try { windowManager.removeView(btn); } catch (Exception ignored) {}
                }
                mappingButtons.clear();
                buttonKeyMap.clear();
                buttonTextViewMap.clear();
                buttonSizeDpMap.clear();
                buttonAlphaMap.clear();
                buttonSensXMap.clear();
                buttonSensYMap.clear(); buttonSensYDownMap.clear(); buttonSensYDownOnMap.clear();
                buttonDelayMap.clear(); buttonHzMap.clear(); buttonSteadyMap.clear();
                buttonFlickMap.clear();
                clearAllRapidData();
                if (dPadController != null) dPadController.release();
                dPadController = null;

                SharedPreferences prefs = getSharedPreferences(mappingPrefsName(), MODE_PRIVATE);
                String jsonStr = prefs.getString(presetKey(onExternalDisplay()), "");

                if (!jsonStr.isEmpty()) {
                    JSONArray jsonArray = new JSONArray(jsonStr);
                    for (int i = 0; i < jsonArray.length(); i++) {
                        JSONObject obj = jsonArray.getJSONObject(i);
                        int x = obj.getInt("x");
                        int y = obj.getInt("y");
                        String type = obj.has("type") ? obj.getString("type") : "NORMAL";
                        // skip the "hide buttons" button left over in old presets (that feature was removed)
                        if ("HIDE_BTNS".equals(type)) continue;
                        int key = obj.has("key") ? obj.getInt("key") : -1;
                        if ("FIRE".equals(type) && key == -1) {
                            key = makeKeyId(60001, 0);
                        }
                        int before = mappingButtons.size();
                        addNewMappingButton(type, x, y, false, key, false);
                        if (mappingButtons.size() > before) {
                            View added = mappingButtons.get(mappingButtons.size() - 1);
                            if (obj.has("sx")) buttonSensXMap.put(added, (float) obj.getDouble("sx"));
                            if (obj.has("sy")) buttonSensYMap.put(added, (float) obj.getDouble("sy"));
                            if (obj.has("syd")) buttonSensYDownMap.put(added, (float) obj.getDouble("syd")); // [Y-DOWN]
                            if (obj.has("sydon")) buttonSensYDownOnMap.put(added, obj.getBoolean("sydon"));
                            else if (obj.has("syd")) buttonSensYDownOnMap.put(added, true); // พรีเซ็ตที่เซฟค่าลงไว้ก่อนมีสวิตช์ = เปิด
                            if (obj.has("dl")) buttonDelayMap.put(added, obj.getInt("dl"));
                            if (obj.has("hz")) buttonHzMap.put(added, obj.getInt("hz"));
                            if (obj.has("st")) buttonSteadyMap.put(added, obj.getInt("st"));
                            if (obj.has("fm")) {
                                final float sl0 = (float) obj.optDouble("sl", 0.0);
                                final float sa0 = (float) obj.optDouble("sa", 10.0);
                                final float ss0 = (float) obj.optDouble("ss", 0.8);
                                buttonFlickMap.put(added, new float[]{
                                        obj.getInt("fm"),
                                        (float) obj.optDouble("lm", 0.8),
                                        (float) obj.optDouble("br", 0.8),
                                        (float) obj.optDouble("bg", 0.0),
                                        (float) obj.optDouble("bm", 4.0),
                                        (float) obj.optDouble("ty", 9.0),
                                        sl0, sa0, ss0,
                                        (float) obj.optDouble("yl", sl0),
                                        (float) obj.optDouble("ya", sa0),
                                        (float) obj.optDouble("ys", ss0),
                                        (float) obj.optDouble("dx", 20.0),
                                        (float) obj.optDouble("dy", 20.0),
                                        (float) obj.optDouble("bx", 1.0),
                                        (float) obj.optDouble("by", 1.0)});
                                final float[] cc = flickCfg(added);
                                cc[20] = (float) obj.optDouble("fp", 1.0);
                                cc[21] = (float) obj.optDouble("fa", 6.0);
                                cc[22] = (float) obj.optDouble("fz", 1.0);
                                cc[16] = (float) obj.optDouble("ce", 0.0);
                                cc[17] = (float) obj.optDouble("cm", 0.0);
                                cc[18] = (float) obj.optDouble("cs", 10.7);
                                cc[19] = (float) obj.optDouble("ci", 1.55);
                            }
                            if (obj.has("ims")) {
                                buttonIntervalMap.put(added, obj.getInt("ims"));
                            } else if (obj.has("rate")) {
                                // old presets stored taps/sec, convert to ms
                                int oldRate = Math.max(1, obj.getInt("rate"));
                                buttonIntervalMap.put(added, Math.max(1, Math.round(1000f / oldRate)));
                            }
                            if (obj.has("tg")) buttonRapidToggleMap.put(added, obj.getInt("tg") == 1);
                            if (obj.has("pms")) buttonPressMsMap.put(added, obj.getInt("pms"));
                            if (obj.optInt("rf") == 1) buttonFireRapidMap.put(added, true);
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally {
                batchLoading = false;
            }
            // [fix: buttons not appearing together] reveal every loaded button at once, after all windows have drawn
            // their first frame (they are added asynchronously by the system, so showing them earlier makes them pop in one by one)
            handler.postDelayed(revealButtonsRunnable, 200);
            // [LOGO FIX] the buttons that were just added sit above the logo in the window stack:
            // put the logo back on top (the cursor is raised again inside bringLogoToFront)
            bringLogoToFront();
            bringCursorToFront();
            updateEditModeUI();
        });
    }

    // ===== [VIP] Check the VIP status and unlock/lock the MouseController features =====
    // Reads vip/{uid}.lifetime / expiresAt from Firestore (server only). Not VIP / not signed in -> locked.
    private long vipExpiresAt = 0;
    private int vipTickCount = 0;
    private final Runnable vipTick = new Runnable() {
        @Override public void run() {
            if (destroyed) return;
            // check the expiry time locally every 30 s (locks right away when it runs out)
            if (vipExpiresAt > 0 && System.currentTimeMillis() > vipExpiresAt) applyVip(false, 0);
            // ask the server about every 3 minutes
            if (vipTickCount++ % 6 == 0) refreshVipStatus();
            handler.postDelayed(this, 30000);
        }
    };

    private void startVipCheck() {
        handler.removeCallbacks(vipTick);
        vipTickCount = 0;
        // a new MouseController starts locked: if we already know the user is VIP, unlock it right away
        if (vipExpiresAt > System.currentTimeMillis()) applyVip(true, vipExpiresAt);
        handler.post(vipTick);
    }

    private void refreshVipStatus() {
        try {
            com.google.firebase.auth.FirebaseUser u =
                    com.google.firebase.auth.FirebaseAuth.getInstance().getCurrentUser();
            if (u == null) { applyVip(false, 0); return; }
            com.google.firebase.firestore.FirebaseFirestore.getInstance()
                    .collection("vip").document(u.getUid())
                    .get(com.google.firebase.firestore.Source.SERVER)
                    .addOnCompleteListener(task -> {
                        if (destroyed) return;
                        if (!task.isSuccessful() || task.getResult() == null) return; // offline: keep the current state
                        // [LIFETIME] same rule as the VIP page in MainActivity: lifetime first, then expiresAt
                        if (Boolean.TRUE.equals(task.getResult().get("lifetime"))) {
                            applyVip(true, Long.MAX_VALUE);
                            return;
                        }
                        com.google.firebase.Timestamp ts = task.getResult().getTimestamp("expiresAt");
                        long exp = ts != null ? ts.toDate().getTime() : 0;
                        applyVip(exp > System.currentTimeMillis(), exp);
                    });
        } catch (Throwable ignored) {}
    }

    // [VIP] Always force the lock when the user is not VIP (even if the state looks the same), stop Recoil,
    // and refresh the Recoil panel so the screen matches the real state.
    private void applyVip(boolean vip, long exp) {
        vipExpiresAt = exp;
        if (mouseController == null) return;
        boolean was = mouseController.isVipUnlocked();
        if (vip && was) return;
        mouseController.setVipUnlocked(vip);
        if (vip) applyViewSettingsFromButton(); // put the user's saved values back into the MouseController
        else stopRecoil();
        refreshRecoilUi();
        refreshUrume(); // [VIP] แสดง/ซ่อน Input Overlay ตามสถานะ
        bringCursorToFront();
        if (vip != was) {
            Toast.makeText(this, vip ? "VIP: ปลดล็อคฟีเจอร์แล้ว" : "ฟีเจอร์นี้ใช้ได้เฉพาะ VIP",
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void startAppMonitor() {
        if (isChecking || monitorHandler == null) return;
        isChecking = true;
        monitorHandler.post(checkAppRunnable);
        handler.removeCallbacks(focusGuardRunnable);
        handler.post(focusGuardRunnable);
    }

    private long lastDisplayCheckAt = 0;

    private Runnable checkAppRunnable = new Runnable() {
        @Override
        public void run() {
            if (destroyed) return;
            try {
                String cur0 = getForegroundAppRobust();
                if (probeActive && !targetPackage.isEmpty() && getPackageName().equals(cur0)) {
                    cur0 = targetPackage;
                }
                final String currentApp = cur0;

                // [FIX วางไฟล์แล้วเซฟตั้งค่าทุกอย่าง] ตอนหน้าเลือกไฟล์ (import/export ไฟล์ปุ่ม) เปิดอยู่ โฟกัสจะย้ายไปที่หน้านั้นชั่วคราว
                // ทำให้ currentApp ไม่ตรงกับ targetPackage แล้วระบบเข้าใจผิดว่าผู้ใช้ออกจากเกมไปแล้ว (ทั้งที่ยังไม่ได้ออก)
                // ถือว่ายัง "อยู่หน้าจอ" ต่อไปตราบใดที่ pickerOpen เป็น true กันไม่ให้ applyForegroundChange(false) ทำงานผิดจังหวะ
                final boolean nowForeground =
                        targetPackage.isEmpty() || targetPackage.equals(currentApp) || pickerOpen;

                // [changed] check every time (previously only when gameDisplayId >= 0, which prevented moving back to the phone screen)
                // [PERF] display lookup runs on the main thread: once per second is enough
                long tick = android.os.SystemClock.uptimeMillis();
                if (tick - lastDisplayCheckAt >= 1000) {
                  lastDisplayCheckAt = tick;
                  handler.post(() -> {
                    // [FIX วางไฟล์แล้วเซฟตั้งค่าทุกอย่าง] ไม่ต้องตรวจสอบจอใหม่ตอนหน้าเลือกไฟล์เปิดอยู่ เพื่อไม่ให้หลุดไปเข้าใจผิดว่าจอเปลี่ยน
                    // แล้วเผลอไปเรียก rebuildOverlayForDisplay() -> saveSettings() ทับค่าตั้งค่าทั้งหมดระหว่าง import/export ไฟล์ปุ่ม
                    if (destroyed || targetDisplay == null || pendingDisplaySwitch != null || pickerOpen) return;
                    android.view.Display want = findTargetDisplay();
                    if (want != null && want.getDisplayId() != targetDisplay.getDisplayId()) {
                        scheduleDisplayReevaluation();
                    }
                  });
                }

                if (!targetPackage.isEmpty()) {
                    if (targetPackage.equals(currentApp)) {
                        targetSeen = true;
                        awaySince = 0;
                        if (suspended) {
                            suspended = false;
                            resumeSystemSettings();
                        }
                    } else if (isKnownGame(currentApp)) {
                        final String game = currentApp; // [KNOWN GAMES] another remembered game came to the front
                        handler.post(() -> switchGame(game));
                    } else if (pickerOpen) {
                        awaySince = 0;
                    } else if (targetSeen && !suspended) {
                        long nowMs = android.os.SystemClock.uptimeMillis();
                        if (awaySince == 0) awaySince = nowMs;
                        if (nowMs - awaySince >= AWAY_STOP_MS) {
                            suspended = true; // the service stays alive, only the system settings are put back
                            suspendSystemSettings();
                            handler.post(() -> stopCaptureWhenAway());
                        }
                    }
                }

                if (nowForeground != isTargetInForeground) {
                    // [NO-BLINK] only switch after the new state was seen several times in a row
                    fgFlipCount++;
                    // [FAST LEAVE] a fresh pause event and no other game screen resumed = leave at once
                    boolean leftNow = !openActivities.containsValue(targetPackage)
                            && System.currentTimeMillis() - targetPausedStamp < 1500;
                    if (fgFlipCount >= (nowForeground ? FG_ENTER_SAMPLES : leftNow ? 1 : FG_LEAVE_SAMPLES)) {
                        fgFlipCount = 0;
                        handler.post(() -> {
                            if (!destroyed) applyForegroundChange(nowForeground);
                        });
                    }
                } else {
                    fgFlipCount = 0;
                }
            } catch (Exception e) {}
            updateDiscordGame();
            if (isChecking && !destroyed && monitorHandler != null) monitorHandler.postDelayed(this, suspended ? 500 : 250);
        }
    };

    // ===== [DISCORD] ชื่อเกมบนสถานะ =====
    private String discordPkg = "", discordLabel = "";

    private void updateDiscordGame() {
        String pkg = targetPackage;
        if (destroyed || !targetSeen || !isTargetInForeground || pkg.isEmpty()) {
            DiscordPresence.setGame("");
            return;
        }
        if (!pkg.equals(discordPkg)) {
            try {
                android.content.pm.PackageManager pm = getPackageManager();
                discordLabel = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
                discordPkg = pkg;
            } catch (Exception e) {
                return;
            }
        }
        DiscordPresence.setGame(discordLabel);
    }

    // ===== [KNOWN GAMES] =====
    private volatile boolean suspended = false;
    private int[] resumeSize = null; // {long, short, portrait} of the screen size to put back

    // the games added in the app (same list MainActivity saves)
    private boolean isKnownGame(String pkg) {
        return getSharedPreferences("MynovoPrefs", MODE_PRIVATE)
                .getStringSet("savedPackagesSet", new java.util.HashSet<String>()).contains(pkg);
    }

    private void switchGame(String pkg) {
        if (destroyed || batchLoading || pkg.equals(targetPackage)) return;
        savePresetToCloud(); // the old game's buttons
        targetPackage = pkg;
        targetSeen = true;
        loadPresetFromCloud();
        if (realFpsMonitor != null) { realFpsMonitor.stop(); realFpsMonitor = null; }
        if (isTargetInForeground && fpsWanted()) startFpsFeature();
    }

    private boolean fpsWanted() {
        return getSharedPreferences("MynovoCore", MODE_PRIVATE).getBoolean("fps_overlay_enabled", false);
    }

    private void suspendSystemSettings() {
        new Thread(() -> {
            synchronized (this) {
                resumeSize = null;
                if (ratio169On()) {
                    String out = runShizukuShell("wm size");
                    java.util.regex.Matcher m = out == null ? null : java.util.regex.Pattern
                            .compile("Override size: (\\d+)x(\\d+)").matcher(out);
                    if (m != null && m.find()) {
                        int w = Integer.parseInt(m.group(1)), h = Integer.parseInt(m.group(2));
                        resumeSize = new int[] { Math.max(w, h), Math.min(w, h), w < h ? 1 : 0 };
                    }
                    setRatio169(false);
                }
                restoreRefreshRate();
            }
        }).start();
    }

    // away from the game: finish the recording file, turn instant replay off and give up screen capture
    private void stopCaptureWhenAway() {
        if (destroyed || recorder == null || isTargetInForeground || pickerOpen) return;
        final ScreenRecorder r = recorder;
        recorder = null; // rec() creates a new one next time (asks for capture again)
        recProjectionGranted = false;
        new Thread(() -> {
            try { r.release(); } catch (Throwable t) { Log.w("REC", "release failed: " + t); }
        }, "RecAway").start();
    }

    private void resumeSystemSettings() {
        new Thread(() -> {
            synchronized (this) {
                if (resumeSize != null) setScreenSize(resumeSize[0], resumeSize[1], resumeSize[2] == 1);
                resumeSize = null;
            }
            if (fpsTargetHz > 0) applyRefreshRate(fpsTargetHz);
        }).start();
    }

    private void applyForegroundChange(boolean nowForeground) {
        releaseAllTapHolds();
        boolean prevForeground = isTargetInForeground;
        isTargetInForeground = nowForeground;
        blockMetaKey = nowForeground;

        if (!prevForeground && nowForeground) {
            activeTouchPointers.clear();
            TouchSimulator.releaseTouch();
            mouseLeftToken = 0;
            kbEscaped = false; // [KB] back in the game, grab the keyboard again
            kbGrabNotBefore = android.os.SystemClock.uptimeMillis() + ENTRY_DELAY_MS; // [ENTRY DELAY]
        }
        updateKbGrab(); // [KB] leaving the game = release the keyboard to the system

        if (floatingView == null) return;

        if (nowForeground) ensureWebFloat(); // [WEB FLOAT]
        else removeWebFloat(); // destroy the page so scripts, video and sound really stop
        refreshCrosshair(); // [AIM] โชว์เฉพาะตอนอยู่ในเกม
        refreshScreenText(); // [TEXT]
        refreshUrume(); // [URUME]

        if (nowForeground) {
            applyLogoHidden(logoHiddenByUser); // [KNOWN GAMES]
            if (fpsWanted() && fpsOverlay != null && !fpsOverlay.isShowing()) startFpsFeature();
            if (!isEditModeActive() && floatingView.getVisibility() != View.VISIBLE) {
                floatingView.setVisibility(View.VISIBLE);
            }
            // [fix: buttons not appearing together] show all buttons in one pass
            syncButtonsVisibility();
            if (mouseController != null) mouseController.resume();
            // [CURSOR ON ENTRY] coming back into the game -> normal mouse cursor again
            if (!prevForeground) scheduleCursorModeOnEntry();
            // [logo fix] make sure the logo sits on top once the game is in front
            // [BLINK FIX] foreground detection can flip back and forth (e.g. game in a floating window);
            // bringLogoToFront() removes + re-adds the logo window, so doing it on every flip made the logo blink
            // in a rhythm. Raise at most once per LOGO_RAISE_MIN_GAP_MS.
            long nowRaise = android.os.SystemClock.uptimeMillis();
            Log.i("OVERLAY", "foreground -> true (prev=" + prevForeground + ")");
            if (nowRaise - lastLogoRaiseAt >= LOGO_RAISE_MIN_GAP_MS) {
                lastLogoRaiseAt = nowRaise;
                handler.post(this::bringLogoToFront);
                handler.postDelayed(this::bringLogoToFront, 3000);
            }
        } else {
            stopRecoil(); // [RECOIL] left the game
            hideRestScreen(); // [REST]
            if (dPadController != null) dPadController.release();
            stopAllRapidTaps();
            TouchSimulator.releaseTouch();
            mouseLeftToken = 0;
            for (Runnable r : rapidFireRunnables.values()) handler.removeCallbacks(r);
            rapidFireRunnables.clear();
            activeTouchPointers.clear();

            if (isTypingMode) setTypingMode(false);

            if (mouseController != null) {
                mouseController.pause();
                isMouseMode = false;
            }

            if (menuView != null) menuView.setVisibility(View.GONE);
            closeSubWindows();
            updateEditModeUI();
            // hide all buttons in one pass (isTargetInForeground is already false -> GONE)
            syncButtonsVisibility();
            // [KNOWN GAMES] the service stays alive outside the game, so hide the logo and FPS box too.
            // Alpha only (not GONE): the window stays attached and comes straight back.
            applyLogoHidden(true);
            if (realFpsMonitor != null) { realFpsMonitor.stop(); realFpsMonitor = null; }
            if (fpsOverlay != null) fpsOverlay.hide(); // the saved on/off choice is kept
        }
    }

    private Runnable focusGuardRunnable = new Runnable() {
        @Override
        public void run() {
            if (destroyed) return;
            try {
                if (isTargetInForeground && !isEditModeActive() && mouseController != null) {
                    mouseController.checkAndRegainFocus();
                }
                // [CURSOR ON ENTRY] keep the normal cursor until the user changes the mode by hand
                if (!isEditModeActive()) enforceCursorModeGuard();
                // [LOGO FIX] logo watchdog: re-attach / re-show the logo if it went missing
                ensureLogoVisible();
                checkIdleRest(); // [REST]
                // [REC] create / re-create the bottom replay bar (also follows the overlay to another display)
                ensureReplayBar();
                ensureWebFloat(); // [WEB FLOAT]
                // [KB] a grab is wanted but InputServer is not connected yet (e.g. activate.sh run later) -> try reconnecting
                // [lag fix] previously retried every 400 ms constantly, now every 3 seconds
                if (kbGrabRequested && !ShellServerClient.isConnected()) {
                    long nowMs = android.os.SystemClock.uptimeMillis();
                    if (nowMs - lastKbReconnectAt >= 3000) {
                        lastKbReconnectAt = nowMs;
                        ShellServerClient.ensureConnectedAsync();
                        refreshKbGrabButton();
                    }
                }
            } catch (Exception ignored) {}
            if (isChecking && !destroyed) handler.postDelayed(this, 400);
        }
    };

    private java.lang.reflect.Method shizukuNewProcess = null;
    private long lastShizukuCheck = 0;
    private String fgSource = "usage";

    // [changed] which display the game is really running on -> the final decision (no longer locked to GAME_DISPLAY)
    // must be seen identically two rounds in a row before switching displays, to avoid flicker
    private void applyObservedGameDisplay(int observed) {
        lastObservedReal = observed;
        int real = mapDisplay(observed);
        int desired = gameDisplayId > 0 ? gameDisplayId : 0;
        if (real == desired) {
            pendingExtId = -1;
            pendingExtCount = 0;
            return;
        }
        if (pendingExtId == real) pendingExtCount++;
        else { pendingExtId = real; pendingExtCount = 1; }

        if (pendingExtCount >= 2) {
            pendingExtId = -1;
            pendingExtCount = 0;
            if (real > 0) ensureDisplayAccessible(real);
            gameDisplayId = (real > 0) ? real : -1;
            displayConfirmed = true;
        }
    }

    private String getTopAppViaShizuku() {
        Process proc = null;
        java.util.concurrent.ScheduledFuture<?> killer = null;
        try {
            if (!Shizuku.pingBinder()) return null;
            if (shizukuNewProcess == null) {
                shizukuNewProcess = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
                shizukuNewProcess.setAccessible(true);
            }
            proc = (Process) shizukuNewProcess.invoke(null, new Object[]{
                    new String[]{"sh", "-c", "dumpsys activity activities | grep -E 'Display #|ResumedActivity'"}, null, null});
            killer = killAfterTimeout(proc);
            java.util.regex.Pattern pat = java.util.regex.Pattern.compile("u\\d+\\s+([A-Za-z0-9_.]+)/");
            java.util.regex.Pattern dispPat = java.util.regex.Pattern.compile("Display #(\\d+)");
            String top = null, fallback = null;
            boolean targetResumed = false;
            boolean onDefault = false;
            int otherId = -1;
            int curDisplay = -1;
            java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(proc.getInputStream()));
            String line;
            while ((line = reader.readLine()) != null) {
                java.util.regex.Matcher dm2 = dispPat.matcher(line);
                if (dm2.find()) {
                    curDisplay = Integer.parseInt(dm2.group(1));
                    continue;
                }
                java.util.regex.Matcher m = pat.matcher(line);
                if (!m.find()) continue;

                boolean isGlobalLine = line.contains("topResumedActivity") || line.contains("mLastResumed");

                if (!targetPackage.isEmpty() && targetPackage.equals(m.group(1))) {
                    targetResumed = true;
                    if (!isGlobalLine && curDisplay >= 0) {
                        if (curDisplay == android.view.Display.DEFAULT_DISPLAY) onDefault = true;
                        else otherId = curDisplay;
                    }
                }
                if (line.contains("topResumedActivity")) { if (top == null) top = m.group(1); }
                else if (fallback == null) fallback = m.group(1);
            }
            try { reader.close(); } catch (Exception ignored) {}
            try { proc.waitFor(); } catch (Exception ignored) {}

            if (targetResumed) {
                // [lag fix] the activities result is clear and matches the current display -> no need to run
                // "dumpsys window displays" again (very heavy); use it only when ambiguous or the display changed
                int quick = -1;
                if (onDefault && otherId <= 0) quick = 0;
                else if (!onDefault && otherId > 0) quick = otherId;
                int desired = gameDisplayId > 0 ? gameDisplayId : 0;

                int real;
                if (displayConfirmed && quick >= 0 && quick == desired) {
                    real = quick;
                } else {
                    real = queryDisplayViaWindow(targetPackage);
                    if (real < 0) real = quick;
                }
                if (real >= 0) applyObservedGameDisplay(real);
                return targetPackage;
            }
            return top != null ? top : fallback;
        } catch (Throwable t) {
            return null;
        } finally {
            closeShell(proc, killer);
        }
    }

    private volatile String shizukuTopApp = null;
    private volatile long shizukuAt = 0;
    private volatile boolean shizukuBusy = false;
    private long usageChangedAt = 0;
    private String prevUsage = "";

    // [FAST LEAVE] time of the last "game activity paused" event, and whether it has not been handled yet
    private long targetPausedStamp = 0;
    private boolean targetJustPaused = false;

    private String getForegroundAppRobust() {
        String usage = getForegroundApp();
        long now = android.os.SystemClock.uptimeMillis();
        if (!usage.equals(prevUsage)) { prevUsage = usage; usageChangedAt = now; }
        if (targetJustPaused) { // [FAST LEAVE] ask Shizuku right away instead of waiting up to 10 s
            targetJustPaused = false;
            usageChangedAt = now;
            lastShizukuCheck = 0;
        }

        // [lag fix] previously ran dumpsys via Shizuku every 1 second all the time (very heavy, made the game/system stutter)
        // now: if UsageStats says the game has been steady in the foreground, check less often (every 2.5 s)
        // if the app changed recently, or it is not the game, check every 1 second as before
        boolean stableOnTarget = !targetPackage.isEmpty()
                && targetPackage.equals(usage)
                && now - usageChangedAt > 3000
                && displayConfirmed;
        long shizukuInterval = (stableOnTarget || targetPackage.isEmpty()) ? 10000 : suspended ? 5000 : 1000; // dumpsys is heavy, run it rarely in game

        if (!shizukuBusy && now - lastShizukuCheck >= shizukuInterval) {
            lastShizukuCheck = now;
            shizukuBusy = true;
            new Thread(() -> {
                try {
                    String r = getTopAppViaShizuku();
                    if (r != null) { shizukuTopApp = r; shizukuAt = android.os.SystemClock.uptimeMillis(); }
                } finally { shizukuBusy = false; }
            }).start();
        }
        String sz = shizukuTopApp;
        // [lag fix] extend the lifetime of the Shizuku result to match the longer check interval
        if (sz != null && shizukuAt > usageChangedAt && now - shizukuAt < 6000) {
            fgSource = "shizuku";
            return sz;
        }
        fgSource = "usage";
        return usage;
    }

    private String lastForegroundApp = "None";
    private long lastUsageQueryTime = 0;
    private final java.util.LinkedHashMap<String, String> openActivities = new java.util.LinkedHashMap<>();

    private String getForegroundApp() {
        try {
            UsageStatsManager usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
            long now = System.currentTimeMillis();
            long from = (lastUsageQueryTime == 0) ? now - 1000L * 3600 : lastUsageQueryTime - 1000L;
            UsageEvents usageEvents = usm.queryEvents(from, now);
            UsageEvents.Event event = new UsageEvents.Event();
            while (usageEvents.hasNextEvent()) {
                usageEvents.getNextEvent(event);
                int type = event.getEventType();
                String pkg = event.getPackageName();
                String cls = event.getClassName();
                if (pkg == null) continue;
                String key = pkg + "/" + (cls != null ? cls : "");
                // 2 = ACTIVITY_PAUSED
                if (type == 2 && pkg.equals(targetPackage) && event.getTimeStamp() > targetPausedStamp) {
                    targetPausedStamp = event.getTimeStamp();
                    targetJustPaused = true;
                    openActivities.remove(key); // [FAST LEAVE] stop counting it as on screen right now
                }
                if (type == UsageEvents.Event.ACTIVITY_RESUMED) {
                    openActivities.remove(key);
                    openActivities.put(key, pkg);
                } else if (type == 23 || type == 24) {
                    openActivities.remove(key);
                }
            }
            lastUsageQueryTime = now;

            String top = "None";
            for (String p : openActivities.values()) top = p;
            if (!targetPackage.isEmpty() && openActivities.containsValue(targetPackage)) top = targetPackage;
            lastForegroundApp = top;
            return top;
        } catch (Exception e) { return lastForegroundApp; }
    }

    @Override
    public void onDestroy() {
        DiscordPresence.setGame(""); // [DISCORD]
        removeTapDots();
        removeWebFloat(); // [WEB FLOAT]
        hideRestScreen(); // [REST]
        endScreenDrag(false); removeScreenText(); // [TEXT]
        removeTouchWatcher();
        destroyed = true;
        blockMetaKey = false;
        pickerOpen = false;
        instance = null;
        isChecking = false;
        probeActive = false;
        stopRecoil(); // [RECOIL]

        // [KB] release the keyboard to the system and stop receiving key frames
        try {
            kbGrabRequested = false;
            ShellServerClient.setKeyListener(null);
            ShellServerClient.requestKbGrab(false);
        } catch (Throwable ignored) {}

        // [FPS] stop the monitor and hide the overlay
        try {
            if (realFpsMonitor != null) { realFpsMonitor.stop(); realFpsMonitor = null; }
            if (fpsOverlay != null) { fpsOverlay.hide(); fpsOverlay = null; }
        } catch (Throwable ignored) {}

        try {
            final DisplayProbeActivity probe = DisplayProbeActivity.instance;
            if (probe != null) probe.runOnUiThread(probe::finish);
        } catch (Exception ignored) {}

        try {
            if (pendingDisplaySwitch != null) handler.removeCallbacks(pendingDisplaySwitch);
            if (displayListener != null) {
                android.hardware.display.DisplayManager dm =
                        (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
                if (dm != null) dm.unregisterDisplayListener(displayListener);
            }
        } catch (Exception ignored) {}

        // [REC] stop recording (the file is finalized) and release the projection
        try {
            removeReplayBar();
            if (recorder != null) { recorder.release(); recorder = null; }
        } catch (Throwable ignored) {}

        if (killOnDestroy) {
            final int pid = android.os.Process.myPid();
            new Thread(() -> {
                try { TouchSimulator.releaseTouch(); } catch (Exception ignored) {}
                try { restoreNavBlocking(); } catch (Exception ignored) {}
                try { Thread.sleep(150); } catch (Exception ignored) {}
                android.os.Process.killProcess(pid);
            }).start();
        }

        try { handler.removeCallbacksAndMessages(null); } catch (Exception ignored) {}
        revealPending = false;
        try {
            if (monitorHandler != null) monitorHandler.removeCallbacksAndMessages(null);
            monitorThread.quitSafely();
        } catch (Exception ignored) {}

        try { closeWarningDialog(); } catch (Exception ignored) {}
        try { closeButtonSettings(); } catch (Exception ignored) {}
        try { removeEditXyPad(); } catch (Exception ignored) {}
        try { closeRecWindow(); } catch (Exception ignored) {}
        try { closeCrosshairSettings(); removeCrosshair(); } catch (Exception ignored) {} // [AIM]
        removeUrume(); // [URUME]
        try { closeRatioPage(); } catch (Exception ignored) {}

        try {
            if (mouseController != null) {
                mouseController.destroy();
                mouseController = null;
            }
        } catch (Exception ignored) {}

        try { stopAllRapidTaps(); } catch (Exception ignored) {}

        for (View btn : mappingButtons) { try { windowManager.removeView(btn); } catch (Exception ignored) {} }
        mappingButtons.clear();
        buttonKeyMap.clear();
        buttonTextViewMap.clear();
        buttonDelayMap.clear(); buttonHzMap.clear(); buttonSteadyMap.clear();
        buttonFlickMap.clear();
        try { clearAllRapidData(); } catch (Exception ignored) {}
        rapidFireRunnables.clear();
        activeTouchPointers.clear();
        dPadController = null;
        isMouseMode = false;
        mouseLeftToken = 0;

        try { if (editModeBackgroundView != null) windowManager.removeView(editModeBackgroundView); } catch (Exception ignored) {}
        try { if (floatingView != null) windowManager.removeView(floatingView); } catch (Exception ignored) {}
        try { if (menuView != null) windowManager.removeView(menuView); } catch (Exception ignored) {}
        try { if (addMenuView != null) windowManager.removeView(addMenuView); } catch (Exception ignored) {}
        try { if (iconSettingsView != null) windowManager.removeView(iconSettingsView); } catch (Exception ignored) {}
        try { if (cloudView != null) windowManager.removeView(cloudView); } catch (Exception ignored) {}

        try { if (overlayBuilt) saveSettings(); } catch (Exception ignored) {}
        try { stopForeground(true); } catch (Exception ignored) {}

        if (!killOnDestroy) {
            new Thread(() -> {
                try { TouchSimulator.releaseTouch(); } catch (Exception ignored) {}
                try { restoreNavBlocking(); } catch (Exception ignored) {}
            }).start();
        }

        super.onDestroy();
    }
}