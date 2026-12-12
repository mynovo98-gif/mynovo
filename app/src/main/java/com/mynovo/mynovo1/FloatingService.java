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
    private static final long AWAY_STOP_MS = 3000;

    private volatile boolean isTargetInForeground = true;

    private boolean isTypingMode = false;
    private boolean batchLoading = false;

    private List<View> mappingButtons = new ArrayList<>();
    private Map<View, Integer> buttonKeyMap = new HashMap<>();
    private Map<View, TextView> buttonTextViewMap = new HashMap<>();
    private Map<View, Integer> buttonSizeDpMap = new HashMap<>();
    private Map<View, Float> buttonAlphaMap = new HashMap<>();
    private Map<View, Float> buttonSensXMap = new HashMap<>();
    private Map<View, Float> buttonSensYMap = new HashMap<>();
    private Map<View, Integer> buttonHzMap = new HashMap<>();
    private Map<View, float[]> buttonFlickMap = new HashMap<>();

    // [0]=flick mode (1=bit) [1]=lockMaxV [2..4]=bit params [5]=ty
    // X axis straight line: [6]=on/off [7]=max angle (deg) [8]=strength (0-1)
    // Y axis straight line: [9]=on/off [10]=max angle (deg) [11]=strength (0-1)
    private static final float[] FLICK_DEFAULTS = {1f, 0.8f, 0.8f, 0f, 4f, 9f, 0f, 10f, 0.8f, 0f, 10f, 0.8f};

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
            if (!tapHeldPtr.containsValue(p)) return p;
        }
        return TAP_PTR_BASE;
    }

    private void releaseAllTapHolds() {
        for (Integer p : new ArrayList<>(tapHeldPtr.values())) TouchSimulator.simulateRelease(p);
        tapHeldPtr.clear();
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
    private float globalBtnAlpha = 1.0f;
    private int dpadSize;
    private DPadController dPadController;

    private View targetUiView = null;

    private boolean isWaitingForKey = false;
    private View pendingMappingButton = null;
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

    private void restoreNavBlocking() {
        restoreRefreshRate();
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

    // [speed] cache of drawable resource ids (getIdentifier is called many times per button while loading a preset)
    private final Map<String, Integer> drawableIdCache = new HashMap<>();

    private int getDrawableId(String resName, int fallbackResId) {
        Integer cached = drawableIdCache.get(resName);
        int id;
        if (cached != null) {
            id = cached;
        } else {
            try {
                id = getResources().getIdentifier(resName, "drawable", getPackageName());
            } catch (Exception e) {
                id = 0;
            }
            drawableIdCache.put(resName, id);
        }
        return (id != 0) ? id : fallbackResId;
    }

    // [speed] decode the button images on a background thread so the main thread does not have to
    // when the buttons are created right after entering the game (Resources caches the decoded drawables)
    private void preloadButtonDrawables() {
        final Context c = ui();
        new Thread(() -> {
            String[] names = {"ic_dpad_blue", "btn_fps_eye", "btn_fire",
                    "btn_circle_outline", "ic_close", "ic_circle"};
            for (String n : names) {
                try {
                    int id = c.getResources().getIdentifier(n, "drawable", getPackageName());
                    if (id != 0) c.getResources().getDrawable(id, null);
                } catch (Throwable ignored) {}
            }
        }, "PreloadDrawables").start();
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
    }

    private void clearAllRapidData() {
        for (RapidTap rt : rapidTapMap.values()) rt.release();
        rapidTapMap.clear();
        buttonIntervalMap.clear();
        buttonRapidToggleMap.clear();
        buttonPressMsMap.clear();
        rapidMouseHeld = null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        Lang.init(this);
        for (int i = 0; i < 4; i++) dpadKeyIds[i] = makeKeyId(DPAD_CANON[i], DPAD_DEFAULT_SC[i]);
        try {
            SharedPreferences cp = getSharedPreferences("MynovoCore", MODE_PRIVATE);
            for (int i = 0; i < 4; i++) {
                dpadKeyIds[i] = cp.getInt("dpad_key_" + i, dpadKeyIds[i]);
            }
            toggleBtnsKeyId = cp.getInt("toggle_btns_key", -1);
            lastExtDisplayId = cp.getInt("last_ext_display", -1);
            kbGrabEnabled = cp.getBoolean("kb_grab_enabled", true); // [KB]
            fpsTargetHz = cp.getInt("fps_target_hz", 0);
            presetSlot = Math.max(0, Math.min(2, cp.getInt("preset_slot", 0)));
            // [RECOIL]
            recoilOn = cp.getBoolean("recoil_on", false);
            recoilDir = cp.getInt("recoil_dir", 1) >= 0 ? 1 : -1;
            recoilStrength = Math.max(0, Math.min(100, cp.getInt("recoil_strength", 20)));
        } catch (Exception ignored) {}
    }

    // [FIX] Remove whatever was added to the WindowManager if buildOverlay() failed halfway,
    // so a retry from tryBuild() starts clean instead of stacking duplicate windows.
    private void teardownPartialOverlay() {
        try { removeViewSafely(editModeBackgroundView); } catch (Throwable ignored) {}
        try { removeViewSafely(floatingView); } catch (Throwable ignored) {}
        try { removeViewSafely(menuView); } catch (Throwable ignored) {}
        try { removeViewSafely(addMenuView); } catch (Throwable ignored) {}
        try { removeViewSafely(iconSettingsView); } catch (Throwable ignored) {}
        try { removeViewSafely(cloudView); } catch (Throwable ignored) {}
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

            TouchSimulator.setContext(this);
            ShellServerClient.setKeyListener(kbListener); // [KB]
            ensureInputServerViaShizuku(); // start InputServer through Shizuku (faster injection path)
            pushDisplayIdToSimulator(targetDisplay.getDisplayId());
            loadSettings();

            enableGestureNav();
            if (fpsTargetHz > 0) applyRefreshRate(fpsTargetHz);
            new Thread(this::enableKeyBlockService).start();
            blockMetaKey = true;
            startForegroundServiceForAndroid16();

            createEditModeBackground();
            createFloatingIcon();
            createMenuWindow();
            createAddMenuWindow();
            createIconSettingsWindow();
            createCloudWindow();

            // [FIX] the create*() helpers swallow their own exceptions, so verify that the floating icon
            // really got attached. If not, fail loudly (logged) and let tryBuild() retry.
            if (floatingView == null || floatingView.getParent() == null) {
                throw new IllegalStateException("floating icon was not attached to the window manager");
            }
            // [FIX] only mark the overlay as built once everything above succeeded
            overlayBuilt = true;

            mouseController = new MouseController(ui(), windowManager, maxScreenWidth, maxScreenHeight, cursorSize, mouseSensitivity, this);
            applyVsyncInject();
            startVipCheck(); // [VIP] check VIP status and unlock/lock the MouseController features
            if (onExternalDisplay()) Log.i("MC_DEX", "display=" + targetDisplay.getDisplayId() + " refresh=" + targetDisplay.getRefreshRate() + "Hz");

            // [FPS] create the FPS overlay and restore the previously saved on/off state
            fpsOverlay = new FpsOverlay(displayContext, windowManager);
            try {
                boolean wantFps = getSharedPreferences("MynovoCore", MODE_PRIVATE)
                        .getBoolean("fps_overlay_enabled", false);
                if (wantFps) startFpsFeature();
            } catch (Exception ignored) {}

            if (!monitorThread.isAlive()) monitorThread.start();
            monitorHandler = new Handler(monitorThread.getLooper());

            checkFirstTimeLaunch();
            registerDisplayListener();
            updateKbGrab(); // [KB]
            Log.i("OVERLAY", "overlay built on display=" + targetDisplay.getDisplayId()
                    + " sdk=" + Build.VERSION.SDK_INT);
        } catch (Throwable e) {
            Log.e("OVERLAY", "buildOverlay failed", e);
            overlayBuilt = false; // let tryBuild() retry
            teardownPartialOverlay();
            return false;
        }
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

    private void rebuildOverlayForDisplay(android.view.Display newDisplay) {
        if (destroyed || newDisplay == null) return;
        if (targetDisplay != null && targetDisplay.getDisplayId() == newDisplay.getDisplayId()) return;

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
            removeViewSafely(floatingView);
            removeViewSafely(menuView);
            removeViewSafely(addMenuView);
            removeViewSafely(iconSettingsView);
            removeViewSafely(cloudView);
            for (View btn : new ArrayList<>(mappingButtons)) removeViewSafely(btn);

            mappingButtons.clear();
            buttonKeyMap.clear();
            buttonTextViewMap.clear();
            buttonSizeDpMap.clear();
            buttonAlphaMap.clear();
            buttonSensXMap.clear();
            buttonSensYMap.clear();
            buttonHzMap.clear();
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

            mouseController = new MouseController(ui(), windowManager, maxScreenWidth, maxScreenHeight,
                    cursorSize, mouseSensitivity, this);
            applyVsyncInject();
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
    }

    private void removeViewSafely(View v) {
        try {
            if (v != null && v.getParent() != null && windowManager != null) {
                windowManager.removeView(v);
            }
        } catch (Exception ignored) {}
    }

    @Override
    public boolean onMouseClickUI(float x, float y, int action) {
        return dispatchTouchToUi(x, y, action);
    }

    @Override
    public void onMouseLockedLeftDown() {
        if (destroyed || isEditModeActive() || !isTargetInForeground || !isMouseMode) return;

        startRecoil(); // [RECOIL] fire held -> start pulling the view

        View fireBtn = findFireButton();
        if (fireBtn != null) {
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
        dispatchMouseKey(code, down);
    }

    // Mouse wheel: amount > 0 = wheel forward (up), < 0 = wheel backward (down).
    // The wheel has no "release" event, so it is handled as a quick press + release.
    @Override
    public void onMouseScroll(float amount) {
        if (destroyed || amount == 0f) return;
        final int code = amount > 0f ? KEY_WHEEL_UP : KEY_WHEEL_DOWN;
        if (isWaitingForKey && pendingMappingButton != null) {
            assignMouseCodeToPending(code);
            return;
        }
        if (tapDebounced(0x8000 + code)) return;
        dispatchMouseKey(code, true);
        dispatchMouseKey(code, false);
    }

    // Trigger every on-screen button that is mapped to the given mouse code (no scan code)
    private void dispatchMouseKey(int code, boolean down) {
        if (destroyed) return;

        // Waiting for a key in edit mode: assign this mouse button to the pending button
        if (down && isWaitingForKey && pendingMappingButton != null) {
            assignMouseCodeToPending(code);
            return;
        }
        if (isEditModeActive() || !isTargetInForeground) return;

        for (Map.Entry<View, Integer> e : new ArrayList<>(buttonKeyMap.entrySet())) {
            Integer v = e.getValue();
            View b = e.getKey();
            if (v == null || b == null) continue;
            if (idScan(v) != 0 || idKeyCode(v) != code) continue;
            String tag = String.valueOf(b.getTag());
            if ("DPAD".equals(tag)) continue;

            if ("HIDE_MOUSE".equals(tag)) {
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
                        TouchSimulator.simulatePress(hptr, l[0] + b.getWidth() / 2, l[1] + b.getHeight() / 2);
                    }
                } else {
                    Integer hp = tapHeldPtr.remove(b);
                    if (hp != null) TouchSimulator.simulateRelease(hp);
                }
            } else {
                if (down && !tapDebounced(code * 31 + System.identityHashCode(b))) {
                    int[] loc = new int[2];
                    b.getLocationOnScreen(loc);
                    int ptr = TAP_PTR_BASE + (tapPtrCounter++ % TAP_PTR_POOL);
                    TouchSimulator.simulateClick(ptr, loc[0] + b.getWidth() / 2, loc[1] + b.getHeight() / 2);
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
        if (destroyed) return;
        if (isWaitingForKey && pendingMappingButton != null) {
            assignMouseRightToPending();
            return;
        }

        final int rightId = makeKeyId(60002, 0);
        boolean handled = false;
        for (Map.Entry<View, Integer> e : new ArrayList<>(buttonKeyMap.entrySet())) {
            Integer v = e.getValue();
            View b = e.getKey();
            if (v == null || b == null || v.intValue() != rightId) continue;
            String tag = String.valueOf(b.getTag());
            if ("DPAD".equals(tag)) continue;
            handled = true;
            if (isEditModeActive() || !isTargetInForeground) continue;
            if ("HIDE_MOUSE".equals(tag)) {
                toggleViewModeFromKey();
            } else if ("MOUSE_LOCK".equals(tag)) {
                toggleMouseLock();
            } else {
                if (tapDebounced(60002)) continue;
                int[] loc = new int[2];
                b.getLocationOnScreen(loc);
                TouchSimulator.simulateClick(loc[0] + b.getWidth() / 2, loc[1] + b.getHeight() / 2);
            }
        }
        if (handled) return;

        if (!hasViewKeyAssigned()) toggleMouseLock();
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
    public boolean onKeyEvent(KeyEvent event) {
        return handleKey(event);
    }

    @Override
    public void onWindowFocusLost() {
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
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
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
            bg.setColor(Color.parseColor("#1E2235"));
            bg.setCornerRadius(dpToPx(20));
            bg.setStroke(dpToPx(1), Color.parseColor("#3B4261"));
            dialogLayout.setBackground(bg);

            TextView tvTitle = new TextView(ui());
            tvTitle.setText(titleText);
            tvTitle.setTextColor(Color.parseColor("#8BE9FD"));
            tvTitle.setTextSize(16f);
            tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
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
        try {
            SharedPreferences prefs = getSharedPreferences("MynovoSettings", MODE_PRIVATE);
            boolean isFirstTime = prefs.getBoolean("is_first_launch", true);

            if (isFirstTime) {
                handler.postDelayed(() -> {
                    if (destroyed) return;
                    showWarningDialog(
                        Lang.tr("Welcome to Blue Mouse Pro!"),
                        Lang.tr("For the app to work at full performance:\n\n1. Set battery usage to 'Unrestricted'\n2. Make sure Shizuku permission is granted"),
                        () -> prefs.edit().putBoolean("is_first_launch", false).apply()
                    );
                }, 1500);
            }
        } catch (Exception e) {}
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
                    WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, overlayType(),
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
                    if (isWaitingForKey && pendingMappingButton != null) {
                        if ((event.getButtonState() & MotionEvent.BUTTON_SECONDARY) != 0) {
                            assignMouseRightToPending();
                        } else {
                            assignMouseLeftToPending();
                        }
                        return true;
                    }
                    if (isWaitingForKey) cancelKeyWait();

                    long clickTime = System.currentTimeMillis();
                    if (clickTime - lastBgClickTime < DOUBLE_CLICK_TIME_DELTA) {
                        int btnSize = dpToPx(globalBtnSizeDp);
                        int spawnX = (int) event.getRawX() - (btnSize / 2);
                        int spawnY = (int) event.getRawY() - (btnSize / 2);
                        addNewMappingButton("NORMAL", spawnX, spawnY, true, -1, false);
                        lastBgClickTime = 0;
                    } else {
                        lastBgClickTime = clickTime;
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
            float wantAlpha = on ? 0.3f : 0f;
            boolean alphaOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                    || editBgParams.alpha == wantAlpha;
            if (touchable == on && alphaOk) return;

            if (on) editBgParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            else editBgParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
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
        globalBtnAlpha = Math.max(BTN_MIN_ALPHA, Math.min(1.0f, prefs.getFloat("btnViewAlpha", 1.0f)));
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
             .putFloat("btnViewAlpha", globalBtnAlpha)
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
        try {
            if (pkg == null || pkg.isEmpty() || !Shizuku.pingBinder()) return -1;
            if (shizukuNewProcess == null) {
                shizukuNewProcess = Shizuku.class.getDeclaredMethod(
                        "newProcess", String[].class, String[].class, String.class);
                shizukuNewProcess.setAccessible(true);
            }
            Process proc = (Process) shizukuNewProcess.invoke(null, new Object[]{
                    new String[]{"sh", "-c",
                            "dumpsys window displays | grep -E 'mDisplayId=|mFocusedApp=|mCurrentFocus='"},
                    null, null});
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
        }
    }

    // Fallback method: dumpsys activity activities
    private int queryDisplayViaActivities(String pkg) {
        try {
            if (pkg == null || pkg.isEmpty() || !Shizuku.pingBinder()) return -1;
            if (shizukuNewProcess == null) {
                shizukuNewProcess = Shizuku.class.getDeclaredMethod(
                        "newProcess", String[].class, String[].class, String.class);
                shizukuNewProcess.setAccessible(true);
            }
            Process proc = (Process) shizukuNewProcess.invoke(null, new Object[]{
                    new String[]{"sh", "-c", "dumpsys activity activities | grep -E 'Display #|ResumedActivity'"},
                    null, null});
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
        }
    }

    private volatile boolean probeActive = false;

    private String runShizukuShell(String cmd) {
        try {
            if (!Shizuku.pingBinder()) return null;
            if (shizukuNewProcess == null) {
                shizukuNewProcess = Shizuku.class.getDeclaredMethod(
                        "newProcess", String[].class, String[].class, String.class);
                shizukuNewProcess.setAccessible(true);
            }
            Process p = (Process) shizukuNewProcess.invoke(null, new Object[]{
                    new String[]{"sh", "-c", cmd + " 2>&1"}, null, null});
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String l;
            while ((l = r.readLine()) != null) sb.append(l).append('\n');
            try { r.close(); } catch (Exception ignored) {}
            try { p.waitFor(); } catch (Exception ignored) {}
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    // Start InputServer through Shizuku (same as running activate.sh in adb shell).
    // Injection via InputServer is much faster than the Shizuku binder path (via=shizuku).
    private void ensureInputServerViaShizuku() {
        new Thread(() -> {
            try {
                // already running? (activate.sh was run before)
                for (int i = 0; i < 4 && !ShellServerClient.isConnected() && !destroyed; i++) {
                    ShellServerClient.ensureConnectedAsync();
                    Thread.sleep(500);
                }
                if (ShellServerClient.isConnected() || destroyed) return;

                if (!Shizuku.pingBinder() || Shizuku.checkSelfPermission()
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    Log.w("InputServer", "Shizuku not ready, cannot start InputServer");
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
                try { Thread.sleep(250); } catch (InterruptedException ignored) {}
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
                tryBuild(0);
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
            targetSeen = false;
            ownAppCount = 0;
            awaySince = 0;
            pendingExtId = -1;
            pendingExtCount = 0;
            pendingDefaultCount = 0;

            unblockUntrustedTouches();
            preloadButtonDrawables(); // [speed] decode button images in the background

            if (!overlayInitialized) {
                overlayInitialized = true;
                try { startForegroundServiceForAndroid16(); } catch (Exception ignored) {}
                if (forcedDisplayId == 0) {
                    // [FIX] game was launched on the phone screen (no DeX): build the overlay right away
                    // instead of waiting up to 4 s for dumpsys polling
                    gameDisplayId = -1;
                    displayConfirmed = true;
                    tryBuild(0);
                } else {
                    waitForGameDisplayThenBuild(targetPackage);
                }
                return START_NOT_STICKY;
            }

            if (forcedDisplayId > 0) {
                gameDisplayId = forcedDisplayId;
            } else if (forcedDisplayId == 0) {
                gameDisplayId = -1;
            } else {
                int detected = detectInitialDisplaySync(targetPackage);
                gameDisplayId = (detected != android.view.Display.DEFAULT_DISPLAY) ? detected : -1;
            }

            if (targetDisplay != null) {
                android.view.Display want = findTargetDisplay();
                if (want != null && want.getDisplayId() != targetDisplay.getDisplayId()) {
                    rebuildOverlayForDisplay(want);
                }
            }

            startAppMonitor();
            handler.post(this::loadPresetFromCloud);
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
                || isWaitingForKey;
    }

    // [fix: buttons not appearing together / slow] Every button is its own window and the container IS the root view
    // of that window. Changing the root view's visibility (GONE / INVISIBLE) makes the system destroy the window's
    // surface, so showing the buttons again had to create a surface + draw for each window one after another
    // (that is why they popped up one by one). Now the buttons always stay VISIBLE (surface stays alive) and are
    // hidden / shown only through their alpha, applied to ALL buttons in one tight pass on the main thread.
    //   not in the game -> alpha 0, hidden by hotkey -> alpha 0, edit mode -> alpha 1, otherwise globalBtnAlpha
    private void syncButtonsVisibility() {
        boolean edit = isEditModeActive();
        boolean hide = !isTargetInForeground
                || (buttonsHidden && !edit && toggleBtnsKeyId != -1);
        float a = hide ? 0f : (edit ? 1.0f : globalBtnAlpha);
        for (View b : mappingButtons) {
            if (b == null) continue;
            if (b.getVisibility() != View.VISIBLE) b.setVisibility(View.VISIBLE);
            if (b.getAlpha() != a) b.setAlpha(a);
        }
    }

    // [changed] buttons can be hidden only when a hotkey is set in system settings (the on-screen "hide buttons" button was removed)
    private void applyButtonsHiddenState() {
        if (destroyed || !isTargetInForeground) return;
        syncButtonsVisibility();
    }

    private void toggleButtonsHidden() {
        if (destroyed || isEditModeActive() || !isTargetInForeground) return;
        buttonsHidden = !buttonsHidden;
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
        if (menuView != null) menuView.requestFocus();
        if (cancelToggleKeyRunnable != null) handler.removeCallbacks(cancelToggleKeyRunnable);
        cancelToggleKeyRunnable = this::cancelToggleKeyWait;
        handler.postDelayed(cancelToggleKeyRunnable, 10000);
    }

    private void cancelToggleKeyWait() {
        if (cancelToggleKeyRunnable != null) handler.removeCallbacks(cancelToggleKeyRunnable);
        cancelToggleKeyRunnable = null;
        isWaitingToggleKey = false;
        refreshToggleKeyButton();
    }

    private void setToggleKey(int id) {
        toggleBtnsKeyId = id;
        try {
            getSharedPreferences("MynovoCore", MODE_PRIVATE).edit()
                    .putInt("toggle_btns_key", id).apply();
        } catch (Exception ignored) {}
        if (id == -1) {
            buttonsHidden = false;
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
            handler.post(() -> onKbKey(scanCode, value));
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

    // Work out whether we should grab right now, and issue the command when the state changes
    private void updateKbGrab() {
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

    private void refreshFpsToggleButton() {
        if (btnFpsToggleRef != null) btnFpsToggleRef.setText(fpsToggleButtonText());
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

        refreshRecoilUi();
        return box;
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
            injectRecoil(0f, recoilDir * recoilStrength * 0.0125f * dtMs);
            handler.postDelayed(this, 8);
        }
    };

    private void startRecoil() {
        if (!vipOk() || !recoilOn || recoilRunning || destroyed) return;
        recoilLastNs = 0;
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

    private void updateEditModeUI() {
        if (destroyed) return;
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

        setListeningForKey(editMode);

        for (View container : mappingButtons) {
            if (container == null) continue;
            // [changed] the button alpha (edit mode = 1.0, otherwise globalBtnAlpha, or 0 when hidden) is now set for
            // all buttons together in syncButtonsVisibility() at the end of this method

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

        // sets alpha / visibility of all buttons in one pass (it returns early only while the game is not in front,
        // in which case the buttons keep the alpha 0 they were given when the game left the front)
        applyButtonsHiddenState();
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
    private void bringLogoToFront() {
        if (destroyed || floatingView == null || floatingParams == null || windowManager == null) return;
        try {
            if (floatingView.getParent() != null) windowManager.removeViewImmediate(floatingView);
            windowManager.addView(floatingView, floatingParams);
        } catch (Exception ignored) {}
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

            int iconSize = dpToPx(42);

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
            floatingParams.x = dpToPx(140);

            final int halfY = -(iconSize / 2);
            final int fullY = dpToPx(0);
            floatingParams.y = halfY;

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
                            initialX = floatingParams.x;
                            initialY = floatingParams.y;
                            initialTouchX = event.getRawX();
                            initialTouchY = event.getRawY();
                            isMoved = false;
                            floatingParams.y = fullY;
                            windowManager.updateViewLayout(floatingView, floatingParams);
                            return true;

                        case MotionEvent.ACTION_MOVE:
                            int deltaX = (int) (event.getRawX() - initialTouchX);
                            int deltaY = (int) (event.getRawY() - initialTouchY);
                            if (Math.abs(deltaX) > dpToPx(5) || Math.abs(deltaY) > dpToPx(5)) {
                                isMoved = true;
                                floatingParams.x = initialX + deltaX;
                                floatingParams.y = fullY + deltaY;
                                windowManager.updateViewLayout(floatingView, floatingParams);
                            }
                            return true;

                        case MotionEvent.ACTION_UP:
                        case MotionEvent.ACTION_CANCEL:
                            if (!isMoved) {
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
                            floatingParams.y = halfY;
                            windowManager.updateViewLayout(floatingView, floatingParams);
                            return true;
                    }
                    return false;
                }
            });

            if (windowManager != null) windowManager.addView(floatingView, floatingParams);
        } catch (Exception e) {
            Log.e("OVERLAY", "createFloatingIcon failed", e);
        }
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
            menuLayout.setBackground(menuBg);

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
        ImageView imgBtn = new ImageView(ui());
        imgBtn.setImageResource(imageResId);
        imgBtn.setScaleType(ImageView.ScaleType.FIT_CENTER);
        imgBtn.setPadding(dpToPx(2), dpToPx(2), dpToPx(2), dpToPx(2));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dpToPx(54), dpToPx(54));
        params.setMargins(dpToPx(2), 0, dpToPx(2), 0);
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
        if (container == null || container.getVisibility() != View.VISIBLE) return false;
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
            if ("HIDE_MOUSE".equals(tag) || "MOUSE_LOCK".equals(tag) || "DPAD".equals(tag)) continue;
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

    private boolean dispatchTouchToUi(float x, float y, int action) {
        if (action == MotionEvent.ACTION_DOWN) {
            targetUiView = null;
            targetUiDownTime = android.os.SystemClock.uptimeMillis();
            if (isViewTouched(warningDialogView, x, y)) targetUiView = warningDialogView;
            else if (isViewTouched(floatingView, x, y)) targetUiView = floatingView;
            else if (isViewTouched(menuView, x, y)) targetUiView = menuView;
            else if (isViewTouched(addMenuView, x, y)) targetUiView = addMenuView;
            else if (isViewTouched(iconSettingsView, x, y)) targetUiView = iconSettingsView;
            else if (isViewTouched(cloudView, x, y)) targetUiView = cloudView;
            else if (isViewTouched(buttonSettingsView, x, y)) targetUiView = buttonSettingsView;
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
                    : type.equals("FIRE") ? Lang.tr("Fire") : "?");
        }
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

        if (menuView != null) menuView.requestFocus();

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
        if (menuView != null) menuView.requestFocus();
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

    // Walk-key section of the D-Pad button settings
    private void addDpadKeySettings(LinearLayout layout) {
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

    public boolean handleKey(KeyEvent event) {
        if (destroyed) return false;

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

        int keyCode = event.getKeyCode();
        if (keyCode == KeyEvent.KEYCODE_BACK) {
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

        // Hotkey pressed -> show/hide all buttons
        if (toggleBtnsKeyId != -1 && keyMatches(toggleBtnsKeyId, event)) {
            if (isDown && event.getRepeatCount() == 0 && !isEditModeActive()
                    && isTargetInForeground && !tapDebounced(0x7000 + event.getKeyCode())) {
                toggleButtonsHidden();
            }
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
                        && "RAPID_FIRE".equals(String.valueOf(en.getKey().getTag()))) {
                    rapidRelease(en.getKey());
                    h = true;
                }
            }
            for (Map.Entry<View, Integer> en : buttonKeyMap.entrySet()) {
                Integer v = en.getValue();
                if (v != null && keyMatches(v, event)) {
                    Integer hp = tapHeldPtr.remove(en.getKey());
                    if (hp != null) { TouchSimulator.simulateRelease(hp); h = true; }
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
                        TouchSimulator.simulatePress(hptr, l[0] + b.getWidth() / 2, l[1] + b.getHeight() / 2);
                    }
                    handled = true;
                    continue;
                }

                int baseKey = event.getScanCode() != 0 ? 1000 + event.getScanCode() : keyCode;
                if (tapDebounced(baseKey * 31 + System.identityHashCode(b))) { handled = true; continue; }

                int[] loc = new int[2];
                b.getLocationOnScreen(loc);
                int ptr = TAP_PTR_BASE + (tapPtrCounter++ % TAP_PTR_POOL);
                TouchSimulator.simulateClick(ptr, loc[0] + b.getWidth() / 2, loc[1] + b.getHeight() / 2);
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
                mouseController.setViewSensitivity(sx != null ? sx : 1f, sy != null ? sy : 1f);
                Integer hz = buttonHzMap.get(b);
                mouseController.setViewHz(hz != null ? hz : 500);
                float[] fc = flickCfg(b);
                mouseController.setViewFlickAccel(fc[0] > 0.5f);
                mouseController.setLockMaxV(fc[1]);
                mouseController.setBitParams(fc[2], fc[3], fc[4]);
                mouseController.setStraightCorrectionXY(
                        fc[6] > 0.5f, fc[7], fc[8],
                        fc[9] > 0.5f, fc[10], fc[11]);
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

    private void addSensRow(LinearLayout layout, final View container, final boolean isX) {
        final float MIN = 0.01f, MAX = 10.0f;
        final Map<View, Float> map = isX ? buttonSensXMap : buttonSensYMap;
        final String name = isX ? Lang.tr("X axis speed: ") : Lang.tr("Y axis speed: ");
        Float saved = map.get(container);
        float cur = saved != null ? saved : 1.0f;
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
                map.put(container, v);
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

    private String hzLabel(int hz) {
        return hz == 0 ? Lang.tr("Frame sync (0)") : String.valueOf(hz);
    }

    private void addHzRow(LinearLayout layout, final View container) {
        // 0 = frame sync: send once per display frame (Choreographer) instead of a fixed Hz
        final int[] STEPS = {0, 125, 250, 500, 1000};
        Integer saved = buttonHzMap.get(container);
        int want = saved != null ? saved : 500;
        int curIdx = 3;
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

        addNumberRow(bitGroup, Lang.tr("Start accelerating above speed (px/ms)"), 0.05f, 20f, cfg[2],
                v -> { cfg[2] = v; applyViewSettingsFromButton(); });
        addNumberRow(bitGroup, Lang.tr("Acceleration strength (0 = no extra)"), 0f, 20f, cfg[3],
                v -> { if (!vipOk()) return; cfg[3] = v; applyViewSettingsFromButton(); });
        addNumberRow(bitGroup, Lang.tr("Max acceleration (x)"), 1f, 50f, cfg[4],
                v -> { cfg[4] = v; applyViewSettingsFromButton(); });
        layout.addView(bitGroup);

        final Runnable refresh = () -> {
            // not VIP = show the mode that is really in use (Constant)
            boolean bit = vipOk() && cfg[0] > 0.5f;
            styleModeButton(btnConst, !bit);
            styleModeButton(btnBit, bit);
            bitGroup.setVisibility(bit ? View.VISIBLE : View.GONE);
            constExtra.setVisibility(bit ? View.GONE : View.VISIBLE);
        };
        // Constant: everyone can use it
        btnConst.setOnClickListener(v -> {
            cfg[0] = 0f; refresh.run(); applyViewSettingsFromButton(); savePresetToCloud();
        });
        // Bit: VIP only
        btnBit.setOnClickListener(v -> {
            if (!vipOk()) { toastVipOnly(); return; }
            cfg[0] = 1f; refresh.run(); applyViewSettingsFromButton(); savePresetToCloud();
        });
        refresh.run();
    }

    // Straight line correction (View button): X axis and Y axis are configured separately.
    // X axis = nearly horizontal drags, Y axis = nearly vertical drags (each has its own on/off, angle, strength)
    // [VIP] non-VIP users cannot turn it On.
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
        parent.addView(createSettingsLabel(name + "  [" + fmtNum(min) + " - " + fmtNum(max) + "]"));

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
                cb.on(Math.max(min, Math.min(max, v)));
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
        parent.addView(et);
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
        minus.setOnClickListener(v -> bar.setProgress(Math.max(0, bar.getProgress() - 1)));
        TextView plus = createStepButton("+");
        plus.setOnClickListener(v -> bar.setProgress(Math.min(bar.getMax(), bar.getProgress() + 1)));

        row.addView(minus);
        row.addView(bar);
        row.addView(plus);
        layout.addView(row);
    }

    private void bringCursorToFront() {
        if (batchLoading) return;
        if (mouseController != null) mouseController.bringCursorToFront();
    }

    private void toggleMouseLock() {
        if (isTypingMode) return;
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

