package com.mynovo.mynovo1;

import android.app.ActivityOptions;
import android.app.AppOpsManager;
import android.app.Dialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.cardview.widget.CardView;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import rikka.shizuku.Shizuku;

public class MainActivity extends AppCompatActivity {

    private static final String PREF_NAME = "MynovoPrefs";
    private static final String KEY_SAVED_GAMES_JSON = "savedGamesJson";
    private static final String KEY_SAVED_PACKAGES_SET = "savedPackagesSet";

    // [VIP] ชื่อคอลเลกชันที่เก็บโค้ด VIP ใน Firestore (ต้องตรงกับใน Firebase Console เป๊ะ รวมตัวพิมพ์ใหญ่/เล็ก)
    private static final String VIP_CODES_COLLECTION = "VIP";

    private List<AppInfo> allInstalledApps = new ArrayList<>();
    private List<AppInfo> filteredApps = new ArrayList<>();
    private List<GameItem> savedGamesList = new ArrayList<>();

    private LinearLayout layoutGamesContainer;
    private LinearLayout layoutPeripheralsContainer;
    private TextView tvActivatedNote;      // ข้อความ (แอคติเวทสำเร็จ...) ท้ายบล็อกอุปกรณ์ต่อพ่วง
    private View peripheralCardView;       // บล็อกอุปกรณ์ต่อพ่วง (ใช้ปรับระยะขอบตอนการ์ดแอคติเวทถูกซ่อน)
    private LinearLayout btnAddApp;
    private View deviceInfoCardView;       // [UI] บล็อกข้อมูลเครื่อง แสดงเมื่อแอคติเวทแล้ว
    private LinearLayout btnCardActivation;
    private TextView tvActivationStatus;

    private LinearLayout navStartGame, navAccount, navActivation, navSettings;
    private FrameLayout fragmentContainer;

    private Dialog currentDialog;
    private String currentDialogType = "";

    // ปุ่มที่เด้งขึ้นมาเหนือปุ่มในแถบเมนูล่าง (ตอนนี้คือปุ่มรูปปากกา)
    private ImageView cButton;

    // ปุ่มรูปเคอร์เซอร์ (res/drawable/btn_click.png) ที่เด้งขึ้นมาข้างๆ ปุ่มปากกา
    private ImageView cButton2;

    // ปุ่มใหม่ (รูป + ชื่อ) อยู่ถัดจากปุ่มเคอร์เซอร์ ใช้ res/drawable/ic_pen_extra.png
    private View cButton3;

    // ตัวเปิดตัวเลือกไฟล์ของระบบ กรองเฉพาะ GIF (ปุ่มใหม่กดแล้วเรียกตัวนี้)
    // ต้องประกาศเป็น field (ไม่ใช่ใน onCreate) เพราะต้อง register ก่อน Activity ถึง STARTED
    private final ActivityResultLauncher<String[]> gifPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null) return; // ผู้ใช้กดยกเลิก
                onGifPicked(uri);
            });

    // [CURSOR] ตัวเลือกรูปเคอร์เซอร์ (ปุ่มรูปเคอร์เซอร์ในเมนูกดแล้วเรียกตัวนี้)
    private final ActivityResultLauncher<String[]> cursorPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null) return; // ผู้ใช้กดยกเลิก
                onCursorPicked(uri);
            });

    // wizard Wireless activation (ใช้ WirelessAdbWizardManager ภายใน)
    private WirelessActivationDialog wirelessDialog;

    // [lag fix] เก็บ animator เครดิตไว้ เพื่อ pause/cancel ได้ ไม่วนวาดเฟรมตลอดเวลา
    private android.animation.ObjectAnimator creditsAnim;

    private final Shizuku.OnBinderReceivedListener BINDER_RECEIVED_LISTENER = new Shizuku.OnBinderReceivedListener() {
        @Override
        public void onBinderReceived() {
            runOnUiThread(() -> {
                checkRealActivationStatus();
                refreshCurrentDialog();
            });
        }
    };

    private final Shizuku.OnBinderDeadListener BINDER_DEAD_LISTENER = new Shizuku.OnBinderDeadListener() {
        @Override
        public void onBinderDead() {
            runOnUiThread(() -> {
                checkRealActivationStatus();
                refreshCurrentDialog();
            });
        }
    };

    private final Shizuku.OnRequestPermissionResultListener REQUEST_PERMISSION_RESULT_LISTENER = new Shizuku.OnRequestPermissionResultListener() {
        @Override
        public void onRequestPermissionResult(int requestCode, int grantResult) {
            runOnUiThread(() -> {
                if (grantResult == PackageManager.PERMISSION_GRANTED) TouchSimulator.setShizukuEnabled(MainActivity.this, true);
                checkRealActivationStatus();
                refreshCurrentDialog();
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    Toast.makeText(MainActivity.this, "✅ " + Lang.tr("Shizuku Connected Successfully!"), Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(MainActivity.this, "❌ " + Lang.tr("Shizuku Permission Denied"), Toast.LENGTH_SHORT).show();
                }
            });
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        installCrashLog();
        com.discord.socialsdk.DiscordSocialSdkInit.setEngineActivity(this); // สถานะ Discord

        // [SECURITY] เช็กว่า APK นี้เซ็นด้วยคีย์ release ของเราจริง ถ้าไม่ตรงให้ปิดแอปทันที
        if (!SignatureVerifier.isAppIntact(this)) {
            new android.app.AlertDialog.Builder(this)
                    .setMessage("ลายเซ็นแอปไม่ถูกต้อง กรุณาติดตั้งจากไฟล์ของผู้พัฒนา")
                    .setPositiveButton("ปิด", null)
                    .setOnDismissListener(d -> {
                        finishAffinity();
                        System.exit(0);
                    })
                    .show();
            return;
        }

        // [ภาษา] โหลดภาษาที่ผู้ใช้เลือกไว้ (ค่าเริ่มต้น = ไทย)
        Lang.init(this);

        setContentView(R.layout.activity_main);

        // ให้ client ของ shell server (Quick Activation) รู้จัก context
        TouchSimulator.setContext(this);

        DiscordService.sync(this); // [DISCORD] แสดงสถานะตั้งแต่เปิดแอป

        try {
            Shizuku.addBinderReceivedListenerSticky(BINDER_RECEIVED_LISTENER);
            Shizuku.addBinderDeadListener(BINDER_DEAD_LISTENER);
            Shizuku.addRequestPermissionResultListener(REQUEST_PERMISSION_RESULT_LISTENER);
        } catch (Exception ignored) {}

        fragmentContainer = findViewById(R.id.fragmentContainer);
        navStartGame = findViewById(R.id.navStartGame);
        navAccount = findViewById(R.id.navAccount);
        navActivation = findViewById(R.id.navActivation);
        navSettings = findViewById(R.id.navSettings);

        // [ภาษา] ตั้งชื่อแท็บแถบเมนูล่างตามภาษาที่เลือก
        applyNavLabels();

        loadStartGameView();

        navStartGame.setOnClickListener(v -> loadStartGameView());
        navAccount.setOnClickListener(v -> loadAccountView());
        // [VIP] แท็บนี้เดิมคือ Activation ตอนนี้เปิดหน้า VIP (ระบบ Activation ยังเข้าได้จากการ์ดในหน้าเริ่มเกม)
        navActivation.setOnClickListener(v -> loadVipView());
        navSettings.setOnClickListener(v -> loadSettingsView());

        // ปุ่มกลางแถบเมนูล่าง
        addCenterPenButton();
    }

    // ===== [SWIPE] ปัดซ้าย/ขวาเพื่อเปลี่ยนหน้า: เริ่มเกม <-> บัญชี <-> VIP <-> ตั้งค่า =====
    private int currentTab = 0;
    private float swipeStartX, swipeStartY;
    private boolean swipeTracking = false; // นิ้วเริ่มแตะในพื้นที่เนื้อหา
    private boolean swiping = false;       // ยืนยันแล้วว่าเป็นการปัดแนวนอน

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case android.view.MotionEvent.ACTION_DOWN: {
                android.graphics.Rect area = new android.graphics.Rect();
                swipeTracking = fragmentContainer != null && fragmentContainer.getGlobalVisibleRect(area)
                        && area.contains((int) ev.getX(), (int) ev.getY());
                swiping = false;
                swipeStartX = ev.getX();
                swipeStartY = ev.getY();
                break;
            }
            case android.view.MotionEvent.ACTION_POINTER_DOWN:
                swipeTracking = false; // สองนิ้ว ไม่นับ
                break;
            case android.view.MotionEvent.ACTION_MOVE: {
                if (!swipeTracking || swiping) break;
                float dx = Math.abs(ev.getX() - swipeStartX);
                float dy = Math.abs(ev.getY() - swipeStartY);
                int slop = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
                if (dy > slop && dy >= dx) {
                    swipeTracking = false; // เลื่อนขึ้นลง ปล่อยให้หน้าเลื่อนตามปกติ
                } else if (dx > slop * 2 && dx > dy * 1.5f) {
                    swiping = true;
                    // ยกเลิกการกดปุ่มที่นิ้วแตะอยู่ จะได้ไม่เผลอกดตอนปัด
                    android.view.MotionEvent cancel = android.view.MotionEvent.obtain(ev);
                    cancel.setAction(android.view.MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel);
                    cancel.recycle();
                }
                break;
            }
            case android.view.MotionEvent.ACTION_UP:
                if (swiping) {
                    swiping = false;
                    float dx = ev.getX() - swipeStartX;
                    if (Math.abs(dx) > 70 * getResources().getDisplayMetrics().density) {
                        switchTab(currentTab + (dx < 0 ? 1 : -1), dx < 0);
                    }
                    return true;
                }
                break;
            case android.view.MotionEvent.ACTION_CANCEL:
                swiping = false;
                swipeTracking = false;
                break;
        }
        return swiping || super.dispatchTouchEvent(ev);
    }

    private void switchTab(int tab, boolean fromRight) {
        if (tab < 0 || tab > 3) return; // สุดขอบแล้ว
        hideCButton();
        if (tab == 0) loadStartGameView();
        else if (tab == 1) loadAccountView();
        else if (tab == 2) loadVipView();
        else loadSettingsView();

        int width = fragmentContainer.getWidth();
        fragmentContainer.animate().cancel();
        fragmentContainer.setTranslationX(fromRight ? width * 0.3f : -width * 0.3f);
        fragmentContainer.setAlpha(0.3f);
        fragmentContainer.animate().translationX(0f).alpha(1f).setDuration(180).start();
    }

    // ตั้งข้อความแท็บแถบเมนูล่างตามภาษา (ข้อความอยู่ใน activity_main.xml เป็นค่าเริ่มต้น แล้วเขียนทับด้วยโค้ดนี้)
    private void applyNavLabels() {
        setNavText(R.id.tvNavStartGame, "Start Game");
        setNavText(R.id.tvNavAccount, "Account");
        setNavText(R.id.tvNavActivation, "VIP"); // [VIP] เปลี่ยนจาก "Activation"
        setNavText(R.id.tvNavSettings, "Settings");
    }

    private void setNavText(int viewId, String key) {
        try {
            TextView tv = findViewById(viewId);
            if (tv != null) tv.setText(Lang.tr(key));
        } catch (Exception ignored) {}
    }

    @Override
    protected void onPause() {
        super.onPause();
        hideCButton();
        // [lag fix] หยุด animation เครดิตตอนออกจากหน้าแอป
        try {
            if (creditsAnim != null && creditsAnim.isRunning()) creditsAnim.pause();
        } catch (Exception ignored) {}
    }

    @Override
    protected void onStop() {
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        // [VIP] หยุดตัวนับเวลา VIP ถอยหลัง
        stopVipCountdown();
        // [lag fix] เลิก animation เครดิต ไม่ให้ค้างและทำ Activity รั่ว
        try {
            if (creditsAnim != null) creditsAnim.cancel();
            creditsAnim = null;
        } catch (Exception ignored) {}
        // ปิด wizard ถ้ายังเปิดอยู่ (จะหยุด mDNS + ล้าง notification ให้เอง)
        try {
            if (wirelessDialog != null && wirelessDialog.isShowing()) wirelessDialog.getDialog().dismiss();
        } catch (Exception ignored) {}
        try {
            Shizuku.removeBinderReceivedListener(BINDER_RECEIVED_LISTENER);
            Shizuku.removeBinderDeadListener(BINDER_DEAD_LISTENER);
            Shizuku.removeRequestPermissionResultListener(REQUEST_PERMISSION_RESULT_LISTENER);
        } catch (Exception ignored) {}
    }

    // ===== [ทดสอบ] เก็บข้อความแครชไว้ แล้วโชว์ให้ก๊อปตอนเปิดแอปครั้งถัดไป =====
    private static boolean crashLogInstalled = false;

    private void installCrashLog() {
        final android.content.SharedPreferences sp =
                getApplicationContext().getSharedPreferences("crash_log", MODE_PRIVATE);
        if (!crashLogInstalled) {
            crashLogInstalled = true;
            final Thread.UncaughtExceptionHandler old = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
                sp.edit().putString("last", Build.MODEL + " API " + Build.VERSION.SDK_INT + "\n"
                        + android.util.Log.getStackTraceString(e)).commit();
                if (old != null) old.uncaughtException(t, e);
            });
        }
        final String last = sp.getString("last", null);
        if (last == null) return;
        new android.app.AlertDialog.Builder(this)
                .setTitle("Crash log")
                .setMessage(last)
                .setPositiveButton("Copy", (d, w) -> {
                    ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                            .setPrimaryClip(android.content.ClipData.newPlainText("crash", last));
                    sp.edit().remove("last").apply();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!SignatureVerifier.isAppIntact(this)) return;
        // [DISCORD] ส่งสถานะใหม่ทุกครั้งที่กลับเข้าแอป (เช่น เพิ่งเปิด Discord ทีหลัง)
        com.discord.socialsdk.DiscordSocialSdkInit.setEngineActivity(this);
        DiscordService.sync(this);
        // [lag fix] เล่น animation เครดิตต่อ
        try {
            if (creditsAnim != null && creditsAnim.isPaused()) creditsAnim.resume();
        } catch (Exception ignored) {}
        checkRealActivationStatus();
        checkInputDevicesStatus();
        refreshCurrentDialog();

        // ลองเชื่อม shell server เบื้องหลัง (เผื่อผู้ใช้เพิ่งรัน activate.sh แล้วสลับกลับมา) เสร็จแล้วอัปเดตสถานะ
        ShellServerClient.connectAsync(ok -> {
            checkRealActivationStatus();
            if (ok) refreshCurrentDialog();
        });

        // ถ้าเพิ่งส่งทัชไม่ผ่าน (ROM บล็อก) แสดงวิธีเปิดสวิตช์ของยี่ห้อนั้น
        RomGuide.showIfNeeded(this);
    }

    private void refreshCurrentDialog() {
        if (isFinishing() || isDestroyed()) return; // callback มาช้าหลังหน้าจอถูกปิดไปแล้ว
        if (currentDialog != null && currentDialog.isShowing()) {
            // Wireless wizard อัปเดตสถานะในตัวเอง ห้ามปิด-เปิดใหม่ ไม่งั้น flow pair/connect จะรีเซ็ต
            if ("WIRELESS".equals(currentDialogType)) {
                if (wirelessDialog != null) wirelessDialog.refresh();
                return;
            }
            currentDialog.dismiss();
            if ("SHIZUKU".equals(currentDialogType)) {
                showProShizukuActivationDialog();
            } else if ("PC".equals(currentDialogType)) {
                showPcActivationGuideDialog();
            }
        }
    }

    // เชื่อม shell server (Quick Activation) อยู่หรือไม่
    private boolean isShellServerActive() {
        return ShellServerClient.isConnected();
    }

    private boolean isReallyActivated() {
        // นับ shell server ด้วย
        if (isShellServerActive()) return true;
        // ผู้ใช้กด Deactivate แล้ว ไม่นับ Shizuku (จนกว่าจะกด Activate ใหม่)
        if (!TouchSimulator.isShizukuEnabled()) return false;
        try {
            if (Shizuku.pingBinder()) {
                return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
            }
        } catch (Exception ignored) {}
        return false;
    }

    private void checkRealActivationStatus() {
        boolean active = isReallyActivated();
        if (tvActivationStatus != null) {
            if (active) {
                if (isShellServerActive()) {
                    tvActivationStatus.setText(Lang.tr("Status: Activated & Ready (Command Active)"));
                } else {
                    tvActivationStatus.setText(Lang.tr("Status: Activated & Ready (Shizuku Active)"));
                }
                tvActivationStatus.setTextColor(Color.parseColor("#4ADE80"));
            } else {
                tvActivationStatus.setText(Lang.tr("Status: Not Activated (Tap to Activate)"));
                tvActivationStatus.setTextColor(Color.parseColor("#F87171"));
            }
        }
        // แอคติเวทแล้ว: ซ่อนการ์ดศูนย์แอคติเวท แล้วไปแสดงข้อความสำเร็จท้ายบล็อกอุปกรณ์ต่อพ่วง
        // ยังไม่แอคติเวท: แสดงการ์ดเดิมเหมือนเดิม
        if (btnCardActivation != null) btnCardActivation.setVisibility(active ? View.GONE : View.VISIBLE);
        if (deviceInfoCardView != null) deviceInfoCardView.setVisibility(active ? View.VISIBLE : View.GONE);
        if (tvActivatedNote != null) tvActivatedNote.setVisibility(active ? View.VISIBLE : View.GONE);
        if (peripheralCardView != null && peripheralCardView.getLayoutParams() instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) peripheralCardView.getLayoutParams();
            lp.setMargins(active ? 0 : 7, 0, 0, 0);
            // [UI] แอคติเวทแล้ว: แถบกว้างแค่พอดีข้อความ / ยังไม่แอคติเวท: แบ่งครึ่งกับศูนย์แอคติเวท
            lp.width = active ? ViewGroup.LayoutParams.WRAP_CONTENT : 0;
            lp.weight = active ? 0f : 1f;
            peripheralCardView.setMinimumWidth(active ? dp(280) : 0);
            peripheralCardView.setLayoutParams(lp);
        }
    }

    private void loadStartGameView() {
        currentTab = 0; // [SWIPE]
        ScrollView scrollView = new ScrollView(this);
        scrollView.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        scrollView.setFillViewport(true);

        LinearLayout rootContent = new LinearLayout(this);
        rootContent.setOrientation(LinearLayout.VERTICAL);
        rootContent.setPadding(dp(12), dp(8), dp(12), dp(8));

        btnCardActivation = new LinearLayout(this);
        btnCardActivation.setOrientation(LinearLayout.VERTICAL);
        styleBg(btnCardActivation, "#181C27");
        btnCardActivation.setPadding(dp(16), dp(8), dp(16), dp(8));
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.setMargins(0, 0, 0, 14);
        // ศูนย์แอคติเวทต่อท้ายกับอุปกรณ์ต่อพ่วง: ไม่เว้นช่องว่างด้านล่าง
        LinearLayout.LayoutParams activationParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        activationParams.setMargins(0, 0, 0, 0);
        btnCardActivation.setLayoutParams(activationParams);
        btnCardActivation.setClickable(true);
        btnCardActivation.setFocusable(true);

        TextView tvActTitle = new TextView(this);
        tvActTitle.setText(Lang.tr("Activation Center"));
        tvActTitle.setTextColor(Color.WHITE);
        tvActTitle.setTextSize(15f);
        tvActTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        btnCardActivation.addView(tvActTitle);

        tvActivationStatus = new TextView(this);
        tvActivationStatus.setText(Lang.tr("Status: Checking..."));
        tvActivationStatus.setTextSize(12f);
        tvActivationStatus.setPadding(0, 6, 0, 0);
        btnCardActivation.addView(tvActivationStatus);

        btnCardActivation.setOnClickListener(v -> handleActivationClick());

        LinearLayout peripheralCard = new LinearLayout(this);
        peripheralCard.setOrientation(LinearLayout.VERTICAL);
        styleBg(peripheralCard, "#181C27");
        peripheralCard.setPadding(dp(16), dp(8), dp(16), dp(8));
        peripheralCard.setLayoutParams(cardParams);

        TextView tvPeriTitle = new TextView(this);
        tvPeriTitle.setText(Lang.tr("Available peripherals"));
        tvPeriTitle.setTextColor(Color.parseColor("#7DD3FC"));
        tvPeriTitle.setTextSize(14f);
        tvPeriTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvPeriTitle.setPadding(0, 0, 0, 10);
        peripheralCard.addView(tvPeriTitle);

        layoutPeripheralsContainer = new LinearLayout(this);
        layoutPeripheralsContainer.setOrientation(LinearLayout.VERTICAL);
        peripheralCard.addView(layoutPeripheralsContainer);

        tvActivatedNote = new TextView(this);
        tvActivatedNote.setText("(แอคติเวทสำเร็จเปิดใช้งานแอป)");
        tvActivatedNote.setTextColor(Color.parseColor("#4ADE80"));
        tvActivatedNote.setTextSize(12f);
        tvActivatedNote.setPadding(0, 10, 0, 0);
        tvActivatedNote.setVisibility(View.GONE);
        peripheralCard.addView(tvActivatedNote);
        peripheralCardView = peripheralCard;
        // แตะการ์ดอุปกรณ์ต่อพ่วง = เปิดหน้าต่างเปิด/ปิดแอคติเวท
        peripheralCard.setClickable(true);
        peripheralCard.setFocusable(true);
        peripheralCard.setOnClickListener(v -> handleActivationClick());

        TextView tvMyGameHeader = new TextView(this);
        tvMyGameHeader.setText(Lang.tr("My game"));
        tvMyGameHeader.setTextColor(Color.parseColor("#7DD3FC"));
        tvMyGameHeader.setTextSize(14f);
        tvMyGameHeader.setTypeface(null, android.graphics.Typeface.BOLD);
        tvMyGameHeader.setPadding(4, 4, 0, 8);

        btnAddApp = new LinearLayout(this);
        btnAddApp.setOrientation(LinearLayout.HORIZONTAL);
        btnAddApp.setGravity(Gravity.CENTER);
        styleBg(btnAddApp, "#2563EB");
        btnAddApp.setPadding(dp(20), dp(6), dp(20), dp(6));
        // ปุ่มสั้นลง: กว้างเท่าข้อความ + ระยะขอบข้าง (ปรับ 40 ให้กว้าง/แคบกว่านี้ได้)
        LinearLayout.LayoutParams addAppParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        addAppParams.setMargins(0, 0, 0, 14);
        btnAddApp.setLayoutParams(addAppParams);
        btnAddApp.setClickable(true);
        btnAddApp.setFocusable(true);

        TextView tvAddText = new TextView(this);
        tvAddText.setText(Lang.tr("＋ Add Game (Max 5)"));
        tvAddText.setTextColor(Color.WHITE);
        tvAddText.setTextSize(13f);
        tvAddText.setTypeface(null, android.graphics.Typeface.BOLD);
        btnAddApp.addView(tvAddText);

        btnAddApp.setOnClickListener(v -> {
            if (savedGamesList.size() >= 5) {
                Toast.makeText(this, Lang.tr("Maximum 5 games allowed"), Toast.LENGTH_SHORT).show();
                return;
            }
            showAppSelectionDialog();
        });

        // ===== แถวบน: Activation Center + Available peripherals + My game + Add Game (เต็มความกว้าง) =====
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams topRowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topRowParams.setMargins(0, 0, 0, dp(8));
        topRow.setLayoutParams(topRowParams);

        LinearLayout leftColumn = new LinearLayout(this);
        leftColumn.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams leftColumnParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        leftColumn.setLayoutParams(leftColumnParams);
        // ศูนย์แอคติเวท | อุปกรณ์ต่อพ่วง วางข้างกันเป็นบล็อกแยก (สูงเท่ากัน)
        LinearLayout cardsRow = new LinearLayout(this);
        cardsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams cardsRowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardsRowParams.setMargins(0, 0, 0, dp(8));
        cardsRow.setLayoutParams(cardsRowParams);

        LinearLayout.LayoutParams actCardParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        actCardParams.setMargins(0, 0, 7, 0);
        cardsRow.addView(btnCardActivation, actCardParams);

        LinearLayout.LayoutParams periCardParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        periCardParams.setMargins(7, 0, 0, 0);
        cardsRow.addView(peripheralCard, periCardParams);

        View deviceInfoCard = makeDeviceInfoCard();
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        infoParams.setMargins(dp(8), 0, 0, 0);
        deviceInfoCard.setVisibility(View.GONE);
        cardsRow.addView(deviceInfoCard, infoParams);
        deviceInfoCardView = deviceInfoCard;

        leftColumn.addView(cardsRow);
        LinearLayout gameHeaderRow = new LinearLayout(this);
        gameHeaderRow.setGravity(Gravity.CENTER_VERTICAL);
        gameHeaderRow.addView(tvMyGameHeader, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        addAppParams.setMargins(0, 0, 0, 0);
        // ปุ่มคุณภาพภาพ (ซ้ายของปุ่มเพิ่มเกม)
        TextView btnGraphics = new TextView(this);
        btnGraphics.setText(Lang.tr("คุณภาพภาพ"));
        btnGraphics.setTextColor(Color.WHITE);
        btnGraphics.setTextSize(13f);
        btnGraphics.setTypeface(null, android.graphics.Typeface.BOLD);
        btnGraphics.setGravity(Gravity.CENTER);
        btnGraphics.setPadding(dp(20), dp(6), dp(20), dp(6));
        styleBg(btnGraphics, "#2563EB");
        btnGraphics.setOnClickListener(v -> {
            List<String> names = new ArrayList<>();
            List<String> packages = new ArrayList<>();
            for (GameItem item : savedGamesList) {
                names.add(item.name);
                packages.add(item.packageName);
            }
            GraphicsDialog.show(this, names, packages);
        });
        LinearLayout.LayoutParams graphicsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        graphicsParams.setMargins(0, 0, dp(10), 0);
        gameHeaderRow.addView(btnGraphics, graphicsParams);

        // ปุ่มความละเอียด (ถัดจากปุ่มคุณภาพภาพ) เปิดระบบปรับความละเอียดหน้าจอ + DPI
        TextView btnResolution = new TextView(this);
        btnResolution.setText(Lang.tr("ความละเอียด"));
        btnResolution.setTextColor(Color.WHITE);
        btnResolution.setTextSize(13f);
        btnResolution.setTypeface(null, android.graphics.Typeface.BOLD);
        btnResolution.setGravity(Gravity.CENTER);
        btnResolution.setPadding(dp(20), dp(6), dp(20), dp(6));
        styleBg(btnResolution, "#16A34A");
        btnResolution.setOnClickListener(v -> showResolutionDialog());
        LinearLayout.LayoutParams resolutionParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        resolutionParams.setMargins(0, 0, dp(10), 0);
        gameHeaderRow.addView(btnResolution, resolutionParams);

        gameHeaderRow.addView(btnAddApp, addAppParams);
        leftColumn.addView(gameHeaderRow);
        topRow.addView(leftColumn);

        rootContent.addView(topRow);

        layoutGamesContainer = new LinearLayout(this);
        layoutGamesContainer.setOrientation(LinearLayout.VERTICAL);
        rootContent.addView(layoutGamesContainer);

        scrollView.addView(rootContent);
        fragmentContainer.removeAllViews();
        fragmentContainer.addView(scrollView);

        loadSavedGames();
        checkRealActivationStatus();
        checkInputDevicesStatus();
    }

    // [UI] บล็อกข้อมูลเครื่อง
    @SuppressWarnings("deprecation")
    private View makeDeviceInfoCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        styleBg(card, "#181C27");
        card.setPadding(dp(16), dp(8), dp(16), dp(8));

        TextView title = new TextView(this);
        title.setText("ข้อมูลเครื่อง");
        title.setTextColor(Color.parseColor("#7DD3FC"));
        title.setTextSize(14f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setPadding(0, 0, 0, dp(4));
        card.addView(title);

        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        Display display = getWindowManager().getDefaultDisplay();
        display.getRealMetrics(dm);

        android.app.ActivityManager.MemoryInfo mem = new android.app.ActivityManager.MemoryInfo();
        ((android.app.ActivityManager) getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(mem);

        TextView info = new TextView(this);
        info.setText("รุ่น: " + Build.MANUFACTURER + " " + Build.MODEL
                + "  |  Android: " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"
                + "\nหน้าจอ: " + dm.widthPixels + "x" + dm.heightPixels
                + " @ " + Math.round(display.getRefreshRate()) + " Hz"
                + "  |  RAM: " + String.format(java.util.Locale.US, "%.1f GB", mem.totalMem / 1073741824.0));
        info.setTextColor(Color.WHITE);
        info.setTextSize(12f);
        card.addView(info);

        // CPU / GPU
        info.append("\nCPU: " + getCpuName() + " (" + Runtime.getRuntime().availableProcessors() + " คอร์)");
        if (cachedGpuName != null) {
            info.append("\nGPU: " + cachedGpuName);
        } else {
            // อ่านชื่อ GPU ในเธรดแยก จะได้ไม่หน่วงหน้าจอ
            new Thread(() -> {
                final String gpu = readGpuName();
                runOnUiThread(() -> {
                    if (gpu != null) cachedGpuName = gpu;
                    info.append("\nGPU: " + (gpu != null ? gpu : "ไม่ทราบ"));
                });
            }).start();
        }
        return card;
    }

    private static String cachedGpuName;

    // ชื่อชิป: Android 12+ อ่านรหัสชิปได้จาก Build.SOC_MODEL แล้วแปลงเป็นชื่อการตลาด
    private String getCpuName() {
        String code = Build.HARDWARE;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !Build.UNKNOWN.equals(Build.SOC_MODEL)) {
            code = Build.SOC_MODEL;
        }
        String name;
        switch (code.toUpperCase(java.util.Locale.ROOT)) {
            case "SM8250": name = "Snapdragon 865"; break;
            case "SM8350": name = "Snapdragon 888"; break;
            case "SM8450": name = "Snapdragon 8 Gen 1"; break;
            case "SM8475": name = "Snapdragon 8+ Gen 1"; break;
            case "SM8550": name = "Snapdragon 8 Gen 2"; break;
            case "SM8650": name = "Snapdragon 8 Gen 3"; break;
            case "SM8750": name = "Snapdragon 8 Elite"; break;
            default: return code; // รุ่นที่ไม่อยู่ในรายการ แสดงรหัสชิปตรงๆ
        }
        return name + " (" + code + ")";
    }

    // ชื่อ GPU: ต้องสร้าง OpenGL context ชั่วคราวแบบไม่แสดงบนจอ แล้วถาม GL_RENDERER
    private String readGpuName() {
        android.opengl.EGLDisplay dpy = android.opengl.EGL14.eglGetDisplay(android.opengl.EGL14.EGL_DEFAULT_DISPLAY);
        int[] version = new int[2];
        if (!android.opengl.EGL14.eglInitialize(dpy, version, 0, version, 1)) return null;
        android.opengl.EGLContext ctx = android.opengl.EGL14.EGL_NO_CONTEXT;
        android.opengl.EGLSurface surface = android.opengl.EGL14.EGL_NO_SURFACE;
        try {
            android.opengl.EGLConfig[] configs = new android.opengl.EGLConfig[1];
            int[] count = new int[1];
            android.opengl.EGL14.eglChooseConfig(dpy, new int[]{
                    android.opengl.EGL14.EGL_RENDERABLE_TYPE, android.opengl.EGL14.EGL_OPENGL_ES2_BIT,
                    android.opengl.EGL14.EGL_SURFACE_TYPE, android.opengl.EGL14.EGL_PBUFFER_BIT,
                    android.opengl.EGL14.EGL_NONE}, 0, configs, 0, 1, count, 0);
            if (count[0] == 0) return null;
            ctx = android.opengl.EGL14.eglCreateContext(dpy, configs[0], android.opengl.EGL14.EGL_NO_CONTEXT,
                    new int[]{android.opengl.EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, android.opengl.EGL14.EGL_NONE}, 0);
            surface = android.opengl.EGL14.eglCreatePbufferSurface(dpy, configs[0], new int[]{
                    android.opengl.EGL14.EGL_WIDTH, 1, android.opengl.EGL14.EGL_HEIGHT, 1,
                    android.opengl.EGL14.EGL_NONE}, 0);
            if (!android.opengl.EGL14.eglMakeCurrent(dpy, surface, surface, ctx)) return null;
            return android.opengl.GLES20.glGetString(android.opengl.GLES20.GL_RENDERER);
        } catch (Exception e) {
            return null;
        } finally {
            android.opengl.EGL14.eglMakeCurrent(dpy, android.opengl.EGL14.EGL_NO_SURFACE,
                    android.opengl.EGL14.EGL_NO_SURFACE, android.opengl.EGL14.EGL_NO_CONTEXT);
            if (surface != android.opengl.EGL14.EGL_NO_SURFACE) android.opengl.EGL14.eglDestroySurface(dpy, surface);
            if (ctx != android.opengl.EGL14.EGL_NO_CONTEXT) android.opengl.EGL14.eglDestroyContext(dpy, ctx);
            android.opengl.EGL14.eglReleaseThread();
            android.opengl.EGL14.eglTerminate(dpy);
        }
    }

    // ===================== ระบบ Account (Firebase Email/Password) =====================

    private void loadAccountView() {
        currentTab = 1; // [SWIPE]
        FirebaseUser user = null;
        try {
            user = FirebaseAuth.getInstance().getCurrentUser();
        } catch (Exception ignored) {}
        if (user != null) showAccountLoggedIn(user);
        else showAccountLogin();
    }

    private void showAccountLogin() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);
        layout.setPadding(40, 32, 40, 32);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(Lang.tr("Account & Cloud Sync"));
        tvTitle.setTextColor(Color.parseColor("#7DD3FC"));
        tvTitle.setTextSize(18f);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setGravity(Gravity.CENTER);
        tvTitle.setPadding(0, 0, 0, 24);
        layout.addView(tvTitle);

        final EditText etEmail = makeAccountInput(Lang.tr("Email"), false);
        final EditText etPass = makeAccountInput(Lang.tr("Password (min 6)"), true);
        layout.addView(etEmail);
        layout.addView(etPass);

        layout.addView(makeAccountButton(Lang.tr("เข้าสู่ระบบ"), "#7463E8", v -> {
            String email = etEmail.getText().toString().trim();
            String pass = etPass.getText().toString();
            if (email.isEmpty() || pass.isEmpty()) {
                Toast.makeText(this, Lang.tr("กรอกอีเมลและรหัสผ่านก่อน"), Toast.LENGTH_SHORT).show();
                return;
            }
            FirebaseAuth.getInstance().signInWithEmailAndPassword(email, pass)
                    .addOnCompleteListener(task -> {
                        if (isFinishing()) return;
                        if (task.isSuccessful()) {
                            Toast.makeText(this, "✅ " + Lang.tr("Login สำเร็จ"), Toast.LENGTH_SHORT).show();
                            loadAccountView();
                        } else {
                            Toast.makeText(this, "❌ " + (task.getException() != null
                                    ? task.getException().getMessage() : Lang.tr("Login failed")),
                                    Toast.LENGTH_LONG).show();
                        }
                    });
        }));

        layout.addView(makeAccountButton(Lang.tr("สร้างแอคเคาท์"), "#252B3A", v -> {
            String email = etEmail.getText().toString().trim();
            String pass = etPass.getText().toString();
            if (email.isEmpty() || pass.length() < 6) {
                Toast.makeText(this, Lang.tr("กรอกอีเมล และรหัสผ่านอย่างน้อย 6 ตัว"), Toast.LENGTH_SHORT).show();
                return;
            }
            FirebaseAuth.getInstance().createUserWithEmailAndPassword(email, pass)
                    .addOnCompleteListener(task -> {
                        if (isFinishing()) return;
                        if (task.isSuccessful()) {
                            Toast.makeText(this, "✅ " + Lang.tr("สมัครสำเร็จ"), Toast.LENGTH_SHORT).show();
                            loadAccountView();
                        } else {
                            Toast.makeText(this, "❌ " + (task.getException() != null
                                    ? task.getException().getMessage() : Lang.tr("Register failed")),
                                    Toast.LENGTH_LONG).show();
                        }
                    });
        }));

        TextView tvForgot = new TextView(this);
        tvForgot.setText(Lang.tr("รีเซ็ตรหัส/เปลี่ยนรหัส"));
        tvForgot.setTextColor(Color.parseColor("#7DD3FC"));
        tvForgot.setTextSize(12f);
        tvForgot.setGravity(Gravity.CENTER);
        tvForgot.setPadding(0, 20, 0, 0);
        tvForgot.setOnClickListener(v -> {
            String email = etEmail.getText().toString().trim();
            if (email.isEmpty()) {
                Toast.makeText(this, Lang.tr("กรอกอีเมลก่อน"), Toast.LENGTH_SHORT).show();
                return;
            }
            FirebaseAuth.getInstance().sendPasswordResetEmail(email)
                    .addOnCompleteListener(task -> {
                        if (isFinishing()) return;
                        Toast.makeText(this, task.isSuccessful()
                                ? Lang.tr("ส่งลิงก์รีเซ็ตรหัสผ่านแล้ว") + " ✅"
                                : "❌ " + Lang.tr("ส่งไม่สำเร็จ"), Toast.LENGTH_LONG).show();
                    });
        });
        layout.addView(tvForgot);

        scroll.addView(layout);
        fragmentContainer.removeAllViews();
        fragmentContainer.addView(scroll);
    }

    private void showAccountLoggedIn(FirebaseUser user) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);
        layout.setPadding(40, 32, 40, 32);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(Lang.tr("Signed in"));
        tvTitle.setTextColor(Color.parseColor("#4ADE80"));
        tvTitle.setTextSize(18f);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setGravity(Gravity.CENTER);
        layout.addView(tvTitle);

        TextView tvEmail = new TextView(this);
        tvEmail.setText(user.getEmail() != null ? user.getEmail() : Lang.tr("(no email)"));
        tvEmail.setTextColor(Color.WHITE);
        tvEmail.setTextSize(14f);
        tvEmail.setGravity(Gravity.CENTER);
        tvEmail.setPadding(0, 12, 0, 24);
        layout.addView(tvEmail);

        layout.addView(makeAccountButton(Lang.tr("LOGOUT"), "#F87171", v -> {
            FirebaseAuth.getInstance().signOut();
            Toast.makeText(this, Lang.tr("Logged out"), Toast.LENGTH_SHORT).show();
            loadAccountView();
        }));

        fragmentContainer.removeAllViews();
        fragmentContainer.addView(layout);
    }

    // ===================== ระบบ VIP (แทนแท็บ Activation เดิม) =====================
    // เช็กสถานะจาก Firestore: คอลเลกชัน "vip" เอกสารชื่อ = uid ของผู้ใช้ มีฟิลด์ expiresAt (Timestamp)
    // ต้องมี dependency com.google.firebase:firebase-firestore ใน build.gradle
    // และตั้ง Firestore Rules ให้ผู้ใช้อ่านเอกสารตัวเองได้อย่างเดียว ห้ามเขียนจากแอป

    // ---------- ตัวช่วยหน้า VIP (เพิ่มใหม่) ----------
    private final Handler vipHandler = new Handler(Looper.getMainLooper());
    private Runnable vipTicker;

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // [UI] พื้นหลังมุมมน + เอฟเฟกต์ตอนกด ใช้ร่วมกันทั้งแอป
    private void styleBg(View v, String hex) {
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(Color.parseColor(hex));
        bg.setCornerRadius(dp(14));
        v.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33FFFFFF), bg, null));
    }

    // กล่องเปล่า สีโทนเดียวกับแอป
    private View makeVipBox(float weight, int heightDp) {
        View box = new View(this);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(Color.parseColor("#181C27"));
        bg.setStroke(dp(1), Color.parseColor("#44475A"));
        bg.setCornerRadius(dp(12));
        box.setBackground(bg);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                0, heightDp > 0 ? dp(heightDp) : ViewGroup.LayoutParams.MATCH_PARENT, weight);
        p.setMargins(dp(5), dp(5), dp(5), dp(5));
        box.setLayoutParams(p);
        return box;
    }

    private void stopVipCountdown() {
        if (vipTicker != null) vipHandler.removeCallbacks(vipTicker);
        vipTicker = null;
    }

    // นับเวลา VIP ถอยหลัง (หยุดเองเมื่อออกจากหน้านี้)
    private void startVipCountdown(final TextView tv, final java.util.Date exp) {
        stopVipCountdown();
        vipTicker = new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || !tv.isAttachedToWindow()) return;
                long left = exp.getTime() - System.currentTimeMillis();
                if (left <= 0) {
                    tv.setText("VIP หมดอายุแล้ว");
                    tv.setTextColor(Color.parseColor("#F87171"));
                    return;
                }
                long s = left / 1000;
                tv.setText(String.format(java.util.Locale.US, "⏳ เหลืออีก %d วัน %02d:%02d:%02d",
                        s / 86400, (s % 86400) / 3600, (s % 3600) / 60, s % 60));
                vipHandler.postDelayed(this, 1000);
            }
        };
        vipHandler.post(vipTicker);
    }

    // ---------- หน้า VIP (โครงเดิม ย้ายขึ้นบน + เพิ่มกล่อง) ----------
    private void loadVipView() {
        currentTab = 2; // [SWIPE]
        stopVipCountdown();

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);

        // หน้าหลัก: เรียงจากบนลงล่าง
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(10), dp(8), dp(10), dp(8));

        // แถวบน: กล่องซ้าย | เนื้อหาเดิม | กล่องขวา
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.addView(makeVipBox(1f, 0));

        // ===== เนื้อหาเดิม (เปลี่ยนจากจัดกลางจอ เป็นชิดบน) =====
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        layout.setPadding(dp(8), dp(4), dp(8), dp(4));
        layout.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2.4f));

        TextView tvTitle = new TextView(this);
        tvTitle.setText("VIP");
        tvTitle.setTextColor(Color.parseColor("#F1FA8C"));
        tvTitle.setTextSize(20f);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setGravity(Gravity.CENTER);
        tvTitle.setPadding(0, 0, 0, 16);
        layout.addView(tvTitle);

        final TextView tvStatus = new TextView(this);
        tvStatus.setTextSize(14f);
        tvStatus.setGravity(Gravity.CENTER);
        tvStatus.setPadding(0, 0, 0, 8);
        layout.addView(tvStatus);

        // เวลานับถอยหลัง (เพิ่มใหม่)
        final TextView tvCountdown = new TextView(this);
        tvCountdown.setTextSize(15f);
        tvCountdown.setTypeface(null, android.graphics.Typeface.BOLD);
        tvCountdown.setTextColor(Color.parseColor("#7DD3FC"));
        tvCountdown.setGravity(Gravity.CENTER);
        tvCountdown.setPadding(0, 0, 0, 16);
        tvCountdown.setVisibility(View.GONE);
        layout.addView(tvCountdown);

        FirebaseUser user = null;
        try { user = FirebaseAuth.getInstance().getCurrentUser(); } catch (Exception ignored) {}

        if (user == null) {
            tvStatus.setText("กรุณาเข้าสู่ระบบก่อนใช้งาน VIP");
            tvStatus.setTextColor(Color.parseColor("#F87171"));
            layout.addView(makeAccountButton("ไปหน้าเข้าสู่ระบบ", "#7463E8", v -> loadAccountView()));
        } else {
            final FirebaseUser fUser = user;
            tvStatus.setText("กำลังตรวจสอบสถานะ...");
            tvStatus.setTextColor(Color.WHITE);

            try {
                // [แก้] บังคับอ่านจาก Firestore server เสมอ (Source.SERVER) ไม่ใช้ local cache
                // กันปัญหาลบ/แก้ข้อมูล VIP ใน Firestore แล้วแอปยังขึ้นสถานะเก่าจากแคชในเครื่อง
                com.google.firebase.firestore.FirebaseFirestore.getInstance()
                        .collection("vip").document(user.getUid())
                        .get(com.google.firebase.firestore.Source.SERVER)
                        .addOnCompleteListener(task -> {
                            if (isFinishing()) return;
                            boolean vip = false;
                            boolean lifetime = false;
                            java.util.Date exp = null;
                            if (task.isSuccessful() && task.getResult() != null && task.getResult().exists()) {
                                // [LIFETIME] VIP ตลอดชีพ: เช็กก่อน expiresAt เสมอ
                                // ถอดสิทธิ์ได้ทุกเมื่อ: ลบ field นี้ (หรือลบทั้งเอกสาร vip/{uid}) จาก Firebase Console
                                Boolean lt = task.getResult().getBoolean("lifetime");
                                lifetime = lt != null && lt;
                                if (!lifetime && task.getResult().getTimestamp("expiresAt") != null) {
                                    exp = task.getResult().getTimestamp("expiresAt").toDate();
                                    vip = exp.after(new java.util.Date());
                                }
                            }
                            if (lifetime) {
                                tvStatus.setText("VIP ตลอดชีพ");
                                tvStatus.setTextColor(Color.parseColor("#4ADE80"));
                                tvCountdown.setVisibility(View.GONE);
                            } else if (vip) {
                                tvStatus.setText("VIP ใช้งานได้ถึง " + exp);
                                tvStatus.setTextColor(Color.parseColor("#4ADE80"));
                                tvCountdown.setVisibility(View.VISIBLE);
                                startVipCountdown(tvCountdown, exp);
                            } else {
                                tvStatus.setText("ยังไม่ได้เป็น VIP หรือหมดอายุแล้ว");
                                tvStatus.setTextColor(Color.parseColor("#F87171"));
                            }
                        });
            } catch (Exception e) {
                tvStatus.setText("ตรวจสอบสถานะไม่สำเร็จ");
                tvStatus.setTextColor(Color.parseColor("#F87171"));
            }

            // ===== ช่องกรอกโค้ด VIP (เดิม) =====
            TextView tvCodeLabel = new TextView(this);
            tvCodeLabel.setText("กรอกโค้ด VIP");
            tvCodeLabel.setTextColor(Color.parseColor("#7DD3FC"));
            tvCodeLabel.setTextSize(14f);
            tvCodeLabel.setTypeface(null, android.graphics.Typeface.BOLD);
            tvCodeLabel.setGravity(Gravity.CENTER);
            layout.addView(tvCodeLabel);

            final EditText etCode = makeAccountInput("เช่น VIP-ABC123", false);
            etCode.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            layout.addView(etCode);

            final View btnRedeem = makeAccountButton("ใช้โค้ด", "#4ADE80", null);
            ((TextView) btnRedeem).setTextColor(Color.parseColor("#0D0F15"));
            btnRedeem.setOnClickListener(v -> {
                String raw = etCode.getText().toString().trim();
                if (raw.isEmpty()) {
                    Toast.makeText(this, "กรอกโค้ดก่อน", Toast.LENGTH_SHORT).show();
                    return;
                }
                btnRedeem.setEnabled(false);
                btnRedeem.setAlpha(0.5f);
                redeemVipCode(fUser, raw, () -> {
                    btnRedeem.setEnabled(true);
                    btnRedeem.setAlpha(1f);
                });
            });
            layout.addView(btnRedeem);
        }

        topRow.addView(layout);
        topRow.addView(makeVipBox(1f, 0));
        page.addView(topRow);

        // แถวล่าง: 4 กล่องเปล่า
        LinearLayout bottomRow = new LinearLayout(this);
        bottomRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brp.setMargins(0, dp(10), 0, 0);
        bottomRow.setLayoutParams(brp);
        for (int i = 0; i < 4; i++) bottomRow.addView(makeVipBox(1f, 90));
        page.addView(bottomRow);

        scroll.addView(page);
        fragmentContainer.removeAllViews();
        fragmentContainer.addView(scroll);
    }

    // แลกโค้ด VIP
    // Firestore: VIP/{CODE} = { days: number (int64), used: false }  (สร้างจาก Firebase Console, ID ต้องเป็นตัวพิมพ์ใหญ่)
    //            days = -1  => โค้ดตลอดชีพ (lifetime)
    //            vip/{uid}  = { expiresAt: timestamp, code: string }  หรือ { lifetime: true, code: string }
    //            ถอดสิทธิ์ VIP ตลอดชีพได้ทุกเมื่อ: ลบ field "lifetime" (หรือทั้งเอกสาร) ใน Console
    // อ่านโค้ด -> เขียน batch (ทำเครื่องหมายโค้ดว่าใช้แล้ว + ต่ออายุ vip) พร้อมกันแบบ atomic
    // ความปลอดภัยอยู่ที่ Firestore Rules (ดูไฟล์ firestore.rules) ไม่ใช่ในแอป
    private void redeemVipCode(final FirebaseUser user, String raw, final Runnable onDone) {
        final String code = raw.trim().toUpperCase(java.util.Locale.ROOT);
        if (!code.matches("[A-Z0-9_-]{3,40}")) {
            Toast.makeText(this, "รูปแบบโค้ดไม่ถูกต้อง", Toast.LENGTH_SHORT).show();
            onDone.run();
            return;
        }

        final com.google.firebase.firestore.FirebaseFirestore db =
                com.google.firebase.firestore.FirebaseFirestore.getInstance();
        // [แก้] เดิมอ่านจาก "codes" ซึ่งไม่มีใน Firestore -> ขึ้น "ไม่พบโค้ดนี้" เสมอ ตอนนี้อ่านจากคอลเลกชัน VIP
        final com.google.firebase.firestore.DocumentReference codeRef =
                db.collection(VIP_CODES_COLLECTION).document(code);
        final com.google.firebase.firestore.DocumentReference vipRef = db.collection("vip").document(user.getUid());

        codeRef.get().addOnCompleteListener(t1 -> {
            if (isFinishing()) return;

            // [แก้] แยกกรณี "อ่านไม่ได้" (เช่น PERMISSION_DENIED จาก Rules / ไม่มีเน็ต) ออกจาก "ไม่มีเอกสาร"
            // เดิมรวมเป็นข้อความ "ไม่พบโค้ดนี้" เหมือนกัน ทำให้หาสาเหตุไม่ได้
            if (!t1.isSuccessful()) {
                String msg = t1.getException() != null ? t1.getException().getMessage() : "error";
                Toast.makeText(this, "อ่านโค้ดไม่สำเร็จ: " + msg, Toast.LENGTH_LONG).show();
                onDone.run();
                return;
            }
            if (t1.getResult() == null || !t1.getResult().exists()) {
                Toast.makeText(this, "ไม่พบโค้ดนี้", Toast.LENGTH_LONG).show();
                onDone.run();
                return;
            }

            com.google.firebase.firestore.DocumentSnapshot cs = t1.getResult();
            Boolean used = cs.getBoolean("used");
            Long days = cs.getLong("days");
            if (used == null || used) {
                Toast.makeText(this, "โค้ดนี้ถูกใช้ไปแล้ว", Toast.LENGTH_LONG).show();
                onDone.run();
                return;
            }
            if (days == null || (days <= 0 && days != -1)) {
                Toast.makeText(this, "โค้ดไม่ถูกต้อง", Toast.LENGTH_LONG).show();
                onDone.run();
                return;
            }
            // [LIFETIME] days == -1 = โค้ด VIP ตลอดชีพ (สร้างได้จาก Firebase Console เท่านั้น เพราะ
            // Firestore Rules ห้าม client เขียนคอลเลกชัน VIP — ถอดสิทธิ์ทีหลังได้โดยลบ field "lifetime"
            // หรือลบเอกสาร vip/{uid} ทิ้งจาก Console เมื่อไหร่ก็ได้ ไม่ต้องรอหมดอายุ)
            final boolean isLifetime = (days == -1);
            final long addDays = days;

            vipRef.get().addOnCompleteListener(t2 -> {
                if (isFinishing()) return;
                // ถ้ายังเป็น VIP อยู่ ให้ต่อจากวันหมดอายุเดิม
                long base = System.currentTimeMillis();
                if (!isLifetime && t2.isSuccessful() && t2.getResult() != null
                        && t2.getResult().getTimestamp("expiresAt") != null) {
                    long old = t2.getResult().getTimestamp("expiresAt").toDate().getTime();
                    if (old > base) base = old;
                }
                java.util.Date newExp = new java.util.Date(base + addDays * 86400000L);

                java.util.Map<String, Object> codeUpd = new java.util.HashMap<>();
                codeUpd.put("used", true);
                codeUpd.put("usedBy", user.getUid());
                codeUpd.put("usedAt", com.google.firebase.firestore.FieldValue.serverTimestamp());

                java.util.Map<String, Object> vipData = new java.util.HashMap<>();
                if (isLifetime) {
                    vipData.put("lifetime", true);
                } else {
                    vipData.put("expiresAt", newExp);
                }
                vipData.put("code", code);

                com.google.firebase.firestore.WriteBatch batch = db.batch();
                batch.update(codeRef, codeUpd);
                batch.set(vipRef, vipData);
                batch.commit().addOnCompleteListener(t3 -> {
                    if (isFinishing()) return;
                    onDone.run();
                    if (t3.isSuccessful()) {
                        Toast.makeText(this, isLifetime ? "ใช้โค้ดสำเร็จ: VIP ตลอดชีพ"
                                : "ใช้โค้ดสำเร็จ +" + addDays + " วัน", Toast.LENGTH_LONG).show();
                        loadVipView(); // โหลดหน้าใหม่เพื่อแสดงวันหมดอายุล่าสุด
                    } else {
                        // [แก้] แสดงสาเหตุจริง (เช่น PERMISSION_DENIED) แทนข้อความเดาเอง
                        String msg = t3.getException() != null ? t3.getException().getMessage() : "";
                        Toast.makeText(this, "ใช้โค้ดไม่สำเร็จ" + (msg.isEmpty() ? "" : ": " + msg),
                                Toast.LENGTH_LONG).show();
                    }
                });
            });
        });
    }

    private EditText makeAccountInput(String hint, boolean password) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(Color.parseColor("#7C86A8"));
        et.setTextColor(Color.WHITE);
        et.setTextSize(14f);
        et.setSingleLine(true);
        et.setPadding(dp(16), dp(12), dp(16), dp(12));
        styleBg(et, "#0D0F15");
        et.setInputType(password
                ? (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD)
                : (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(0, 8, 0, 8);
        et.setLayoutParams(p);
        return et;
    }

    private View makeAccountButton(String text, String colorHex, View.OnClickListener l) {
        TextView btn = new TextView(this);
        btn.setText(text);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(13f);
        btn.setTypeface(null, android.graphics.Typeface.BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(16), dp(12), dp(16), dp(12));
        styleBg(btn, colorHex);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(0, 12, 0, 0);
        btn.setLayoutParams(p);
        btn.setOnClickListener(l);
        return btn;
    }

    // ===================== หน้าตั้งค่าแอป (มีตัวเลือกเปลี่ยนภาษา) =====================
    // ภาษาที่เลือกเก็บถาวรผ่าน Lang.set() (SharedPreferences "MynovoCore" คีย์ "lang")
    private void loadSettingsView() {
        currentTab = 3; // [SWIPE]
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(40, 32, 40, 32);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(Lang.tr("System Settings"));
        tvTitle.setTextColor(Color.parseColor("#7DD3FC"));
        tvTitle.setTextSize(18f);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setGravity(Gravity.CENTER);
        tvTitle.setPadding(0, 0, 0, 24);
        layout.addView(tvTitle);

        // การ์ดภาษา
        LinearLayout langCard = new LinearLayout(this);
        langCard.setOrientation(LinearLayout.VERTICAL);
        styleBg(langCard, "#181C27");
        langCard.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout.LayoutParams langCardParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        langCard.setLayoutParams(langCardParams);

        TextView tvLangLabel = new TextView(this);
        tvLangLabel.setText("🌐 " + Lang.tr("Language"));
        tvLangLabel.setTextColor(Color.WHITE);
        tvLangLabel.setTextSize(14f);
        tvLangLabel.setTypeface(null, android.graphics.Typeface.BOLD);
        tvLangLabel.setPadding(0, 0, 0, 12);
        langCard.addView(tvLangLabel);

        final String current = Lang.code();
        for (int i = 0; i < Lang.CODES.length; i++) {
            final String code = Lang.CODES[i];
            final String name = Lang.NAMES[i];
            final boolean selected = code.equals(current);

            TextView btn = new TextView(this);
            btn.setText((selected ? "✓  " : "      ") + name);
            btn.setTextColor(selected ? Color.parseColor("#0D0F15") : Color.WHITE);
            btn.setTextSize(13f);
            btn.setTypeface(null, android.graphics.Typeface.BOLD);
            btn.setGravity(Gravity.CENTER_VERTICAL);
            btn.setPadding(dp(16), dp(12), dp(16), dp(12));
            styleBg(btn, selected ? "#4ADE80" : "#252B3A");
            btn.setClickable(true);
            btn.setFocusable(true);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bp.setMargins(0, 8, 0, 8);
            btn.setLayoutParams(bp);

            btn.setOnClickListener(v -> {
                if (code.equals(Lang.code())) return;
                Lang.set(MainActivity.this, code);
                Toast.makeText(MainActivity.this, "✅ " + name, Toast.LENGTH_SHORT).show();
                applyNavLabels();   // เปลี่ยนชื่อแท็บแถบเมนูล่างทันที
                loadSettingsView(); // วาดหน้าตั้งค่าใหม่ด้วยภาษาที่เลือก
            });
            langCard.addView(btn);
        }

        layout.addView(langCard);

        // [DISCORD] สวิตช์แสดงสถานะตลอด
        android.widget.Switch swDiscord = new android.widget.Switch(this);
        swDiscord.setText("แสดงสถานะ Discord ตลอด (แม้ปิดแอป)");
        swDiscord.setTextColor(Color.WHITE);
        swDiscord.setTextSize(14f);
        swDiscord.setPadding(dp(16), dp(12), dp(16), dp(12));
        styleBg(swDiscord, "#181C27");
        swDiscord.setChecked(DiscordPresence.isAlways(this));
        swDiscord.setOnCheckedChangeListener((v, on) -> {
            DiscordPresence.setAlways(this, on);
            DiscordService.sync(this);
        });
        LinearLayout.LayoutParams discordParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        discordParams.setMargins(0, dp(10), 0, 0);
        layout.addView(swDiscord, discordParams);

        scroll.addView(layout);
        fragmentContainer.removeAllViews();
        fragmentContainer.addView(scroll);
    }

    // ===== ปุ่มกลางแถบเมนูล่าง (แทรกระหว่าง Account กับ Activation/VIP) =====
    // แทรกจากโค้ด ไม่ต้องแก้ activity_main.xml
    // สลับแล้ว: ปุ่มในแถบเมนู = รูปตัว C (res/drawable/btn_pen.png)
    //           ปุ่มที่เด้งขึ้นมา = รูปปากกา (res/drawable/ic_command_menu.png)
    private void addCenterPenButton() {
        try {
            ViewGroup parent = (ViewGroup) navAccount.getParent();
            if (!(parent instanceof LinearLayout)) {
                Log.w("NAV", "nav parent is not LinearLayout -> skip pen button");
                return;
            }
            if (parent.findViewWithTag("NAV_PEN") != null) return;

            float d = getResources().getDisplayMetrics().density;
            int size = Math.round(44 * d);

            FrameLayout slot = new FrameLayout(this);
            slot.setTag("NAV_PEN");
            slot.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

            ImageView pen = new ImageView(this);
            pen.setImageResource(R.drawable.btn_pen); // สลับ: ในแถบเมนูใช้รูปตัว C
            pen.setScaleType(ImageView.ScaleType.FIT_CENTER);
            pen.setContentDescription("Command Menu");
            pen.setClickable(true);
            pen.setFocusable(true);
            pen.setLayoutParams(new FrameLayout.LayoutParams(size, size, Gravity.CENTER));

            // กดปุ่มในแถบเมนู -> ปุ่มที่เด้งขึ้นมาเหนือปุ่มนี้ (กดซ้ำเพื่อซ่อน)
            pen.setOnClickListener(v -> toggleCButton(pen));

            // เอาเมาส์ไปชี้ (hover) ปุ่ม ก็ให้ปุ่มที่เด้งขึ้นมาแสดงได้เลย ไม่ต้องคลิก (เผื่อใช้งานผ่านเมาส์จริงที่ต่อกับแอปนี้)
            pen.setOnHoverListener((v, event) -> {
                if (event.getAction() == android.view.MotionEvent.ACTION_HOVER_ENTER) {
                    showCButton(pen);
                    return true;
                }
                return false;
            });

            slot.addView(pen);

            parent.addView(slot, parent.indexOfChild(navAccount) + 1);
        } catch (Exception e) {
            Log.w("NAV", "addCenterPenButton failed: " + e);
        }
    }

    private void onPenButtonClick() {
        showTerminalDialog();
    }

    // ===== ปุ่มที่เด้งขึ้นมาเหนือปุ่มในแถบเมนู =====
    private void toggleCButton(View pen) {
        if (cButton != null && cButton.getParent() != null) hideCButton();
        else showCButton(pen);
    }

    private void hideCButton() {
        if (cButton != null && cButton.getParent() instanceof ViewGroup) {
            ((ViewGroup) cButton.getParent()).removeView(cButton);
        }
        if (cButton2 != null && cButton2.getParent() instanceof ViewGroup) {
            ((ViewGroup) cButton2.getParent()).removeView(cButton2);
        }
        if (cButton3 != null && cButton3.getParent() instanceof ViewGroup) {
            ((ViewGroup) cButton3.getParent()).removeView(cButton3);
        }
    }

    private void showCButton(View pen) {
        if (cButton != null && cButton.getParent() != null) return;
        ViewGroup content = findViewById(android.R.id.content);
        float d = getResources().getDisplayMetrics().density;
        int size = Math.round(44 * d);
        int gap = Math.round(90 * d);      // ระยะจากกลางปุ่มในแถบขึ้นไปถึงกลางปุ่มที่เด้ง (เพิ่ม = สูงขึ้น, ลด = ต่ำลง)
        int offsetX = Math.round(-4 * d);  // เลื่อนซ้าย/ขวา (ลบ = ซ้าย, บวก = ขวา)

        int[] pl = new int[2];
        int[] cl = new int[2];
        pen.getLocationInWindow(pl);
        content.getLocationInWindow(cl);
        int cx = pl[0] - cl[0] + pen.getWidth() / 2;
        int cy = pl[1] - cl[1] + pen.getHeight() / 2;

        cButton = new ImageView(this);
        cButton.setImageResource(R.drawable.ic_command_menu); // สลับ: ปุ่มที่เด้งขึ้นมาใช้รูปปากกา
        cButton.setScaleType(ImageView.ScaleType.FIT_CENTER);
        cButton.setContentDescription("Pen");
        cButton.setElevation(24 * d);
        cButton.setClickable(true);
        cButton.setOnClickListener(v -> {
            hideCButton();
            showTerminalDialog(); // ระบบคอมมานัด (Terminal)
        });

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                size, size, Gravity.TOP | Gravity.START);
        lp.leftMargin = cx - size / 2 + offsetX;
        lp.topMargin = cy - gap - size / 2;
        content.addView(cButton, lp);

        // ปุ่มรูปเคอร์เซอร์ อยู่ข้างๆ (ขวา) ปุ่มปากกา
        int spacing = Math.round(12 * d); // ระยะห่างระหว่างสองปุ่ม ปรับได้
        cButton2 = new ImageView(this);
        cButton2.setImageResource(R.drawable.btn_click);
        cButton2.setScaleType(ImageView.ScaleType.FIT_CENTER);
        cButton2.setContentDescription("Click");
        cButton2.setElevation(24 * d);
        cButton2.setClickable(true);
        cButton2.setOnClickListener(v -> {
            hideCButton();
            try {
                cursorPickerLauncher.launch(new String[]{"image/png", "image/jpeg", "image/webp"});
            } catch (Exception e) {
                Toast.makeText(MainActivity.this, Lang.tr("Cannot open the file picker"), Toast.LENGTH_LONG).show();
            }
        });
        // กดค้าง = คืนเคอร์เซอร์เดิม (ลบรูปที่อัปไว้)
        cButton2.setOnLongClickListener(v -> {
            hideCButton();
            java.io.File f = new java.io.File(getFilesDir(), "custom_cursor.png");
            boolean had = f.exists();
            if (had) f.delete();
            Toast.makeText(MainActivity.this,
                    had ? "คืนเคอร์เซอร์เดิมแล้ว" : "ยังไม่ได้อัปรูปเคอร์เซอร์",
                    Toast.LENGTH_SHORT).show();
            return true;
        });

        FrameLayout.LayoutParams lp2 = new FrameLayout.LayoutParams(
                size, size, Gravity.TOP | Gravity.START);
        lp2.leftMargin = lp.leftMargin + size + spacing;
        lp2.topMargin = lp.topMargin;
        content.addView(cButton2, lp2);

        // ปุ่มใหม่ (รูป + ชื่อ) อยู่ถัดจากปุ่มเคอร์เซอร์
        // TODO: วางไฟล์ไอคอนที่แนบมาไว้ที่ res/drawable/ic_pen_extra.png (หรือ .webp) ในโปรเจกต์
        LinearLayout btn3 = new LinearLayout(this);
        btn3.setOrientation(LinearLayout.VERTICAL);
        btn3.setGravity(Gravity.CENTER_HORIZONTAL);
        btn3.setClickable(true);
        btn3.setElevation(24 * d);

        ImageView icon3 = new ImageView(this);
        icon3.setImageResource(R.drawable.ic_pen_extra);
        icon3.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon3.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        btn3.addView(icon3);

        TextView label3 = new TextView(this);
        label3.setText("อัปโหลด GIF");
        label3.setTextColor(Color.WHITE);
        label3.setTextSize(10f);
        label3.setGravity(Gravity.CENTER);
        label3.setPadding(0, Math.round(2 * d), 0, 0);
        btn3.addView(label3);

        btn3.setOnClickListener(v -> {
            hideCButton();
            try {
                gifPickerLauncher.launch(new String[]{"image/gif"});
            } catch (Exception e) {
                Toast.makeText(MainActivity.this, Lang.tr("Cannot open the file picker"), Toast.LENGTH_LONG).show();
            }
        });

        cButton3 = btn3;
        FrameLayout.LayoutParams lp3 = new FrameLayout.LayoutParams(
                size, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        lp3.leftMargin = lp2.leftMargin + size + spacing;
        lp3.topMargin = lp.topMargin;
        content.addView(cButton3, lp3);
    }

    // [CURSOR] เรียกเมื่อผู้ใช้เลือกรูปเคอร์เซอร์ ย่อรูปไม่เกิน 256px แล้วเก็บเป็น filesDir/custom_cursor.png
    // (รูปโปร่งใส PNG ใช้ได้ดีที่สุด) กดค้างที่ปุ่มเพื่อคืนเคอร์เซอร์เดิม
    private void onCursorPicked(final Uri uri) {
        new Thread(() -> {
            boolean ok = false;
            try {
                android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                    android.graphics.BitmapFactory.decodeStream(in, null, bounds);
                }
                int sample = 1;
                while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 256) sample *= 2;

                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inSampleSize = sample;
                android.graphics.Bitmap bmp;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                    bmp = android.graphics.BitmapFactory.decodeStream(in, null, o);
                }
                if (bmp != null) {
                    int w = bmp.getWidth(), h = bmp.getHeight();
                    int max = Math.max(w, h);
                    if (max > 256) {
                        float k = 256f / max;
                        bmp = android.graphics.Bitmap.createScaledBitmap(bmp,
                                Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)), true);
                    }
                    java.io.File out = new java.io.File(getFilesDir(), "custom_cursor.png");
                    try (java.io.OutputStream os = new java.io.FileOutputStream(out)) {
                        ok = bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, os);
                    }
                }
            } catch (Throwable t) {
                Log.w("CURSOR", "onCursorPicked failed: " + t);
            }
            final boolean done = ok;
            runOnUiThread(() -> Toast.makeText(this,
                    done ? "อัปรูปเคอร์เซอร์สำเร็จ (กดปุ่มค้างเพื่อคืนค่าเดิม)" : "อัปรูปเคอร์เซอร์ไม่สำเร็จ",
                    done ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show());
        }).start();
    }

    // เรียกเมื่อผู้ใช้เลือกไฟล์ GIF จากตัวเลือกไฟล์ของระบบเสร็จแล้ว
    // คัดลอกไฟล์เก็บเข้า "คลัง GIF" ของแอป (filesDir/rest_gifs/) ยังไม่ผูกกับพรีเช็ตใด
    // ไปเลือกให้แต่ละพรีเช็ตได้ที่ ตั้งค่าพักหน้าจอ > เลือก GIF (ในเกม)
    private void onGifPicked(final Uri uri) {
        new Thread(() -> {
            // ตั้งชื่อไฟล์จากชื่อเดิมของ GIF (ตัดอักขระแปลกๆ ออก)
            String base = "gif";
            try (android.database.Cursor c = getContentResolver().query(
                    uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) base = c.getString(0);
            } catch (Exception ignored) {}
            if (base.toLowerCase().endsWith(".gif")) base = base.substring(0, base.length() - 4);
            base = base.replaceAll("[^A-Za-z0-9ก-๙_\\- ]", "_");
            if (base.isEmpty()) base = "gif";
            if (base.length() > 30) base = base.substring(0, 30);

            java.io.File dir = new java.io.File(getFilesDir(), "rest_gifs");
            dir.mkdirs();
            java.io.File out = new java.io.File(dir, base + ".gif");
            for (int i = 2; out.exists(); i++) out = new java.io.File(dir, base + "_" + i + ".gif");

            boolean ok = false;
            try (java.io.InputStream in = getContentResolver().openInputStream(uri);
                 java.io.OutputStream os = new java.io.FileOutputStream(out)) {
                if (in != null) {
                    ok = true;
                    byte[] buf = new byte[16 * 1024];
                    long total = 0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > 20L * 1024 * 1024) { ok = false; break; } // จำกัด 20 MB
                        os.write(buf, 0, n);
                    }
                }
            } catch (Exception e) {
                ok = false;
            }
            if (!ok) out.delete();
            final boolean done = ok;
            runOnUiThread(() -> Toast.makeText(this,
                    done ? "อัปโหลด GIF สำเร็จ" : "อัปโหลดไม่สำเร็จ หรือไฟล์ใหญ่เกิน 20 MB",
                    done ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show());
        }).start();
    }

    // ===== Terminal: พิมพ์คำสั่ง shell เอง สั่งผ่าน Shizuku =====
    // เพิ่มปุ่มลัด: 16:9 (ปรับสัดส่วนจอ), RESET (wm size reset), CLEAR (ล้างหน้าจอ log)
    // [เพิ่ม] ปุ่ม COPY มุมบนซ้าย คัดลอกข้อความใน log ทั้งหมดไปคลิปบอร์ด
    private void showTerminalDialog() {
        final float density = getResources().getDisplayMetrics().density;
        final int screenH = getResources().getDisplayMetrics().heightPixels;

        // ความสูงช่อง output ปรับตามหน้าจอ (แนวนอนจะไม่ล้นจนช่องพิมพ์/ปุ่ม RUN ถูกตัด)
        int outputH = Math.round(screenH * 0.30f);
        outputH = Math.max(Math.round(90 * density), Math.min(outputH, Math.round(240 * density)));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        styleBg(root, "#181C27");
        root.setPadding(24, 24, 24, 24);

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(0, 0, 0, 12);

        // ปุ่มคัดลอก (มุมบนซ้าย)
        final TextView btnCopy = makeQuickButton("COPY", "#4ADE80", "#0D0F15");
        LinearLayout.LayoutParams copyParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        copyParams.setMargins(0, 0, 16, 0);
        btnCopy.setLayoutParams(copyParams);
        btnCopy.setPadding(28, 12, 28, 12);
        headerRow.addView(btnCopy);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(Lang.tr("Terminal (Shizuku)"));
        tvTitle.setTextColor(Color.parseColor("#7DD3FC"));
        tvTitle.setTextSize(16f);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        headerRow.addView(tvTitle);

        root.addView(headerRow);

        // พื้นที่แสดงผลลัพธ์ (output log) เลื่อนได้
        final ScrollView outputScroll = new ScrollView(this);
        LinearLayout.LayoutParams outputScrollParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, outputH);
        outputScroll.setLayoutParams(outputScrollParams);
        styleBg(outputScroll, "#0D0F15");
        outputScroll.setPadding(16, 16, 16, 16);

        final String readyText = "$ " + Lang.tr("Ready for commands... (start Shizuku Service + grant permission first)") + "\n";
        final String unavailableText = Lang.tr("Unavailable. Start the Shizuku Service and grant permission first (see Activation)");
        final TextView tvOutput = new TextView(this);
        tvOutput.setText(readyText);
        tvOutput.setTextColor(Color.parseColor("#4ADE80"));
        tvOutput.setTextSize(12f);
        tvOutput.setTypeface(android.graphics.Typeface.MONOSPACE);
        outputScroll.addView(tvOutput);
        root.addView(outputScroll);

        btnCopy.setOnClickListener(v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(android.content.ClipData.newPlainText(
                        "terminal", tvOutput.getText().toString()));
                Toast.makeText(this, Lang.tr("Copied"), Toast.LENGTH_SHORT).show();
            }
        });

        // แถวปุ่มลัด: 16:9 / RESET / CLEAR
        LinearLayout quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        quickRow.setGravity(Gravity.CENTER_VERTICAL);
        quickRow.setPadding(0, 12, 0, 0);

        final TextView btn169 = makeQuickButton("16:9", "#7DD3FC", "#0D0F15");
        final TextView btnReset = makeQuickButton("RESET", "#F87171", "#FFFFFF");
        final TextView btnClear = makeQuickButton("CLEAR", "#44475A", "#FFFFFF");
        quickRow.addView(btn169);
        quickRow.addView(btnReset);
        quickRow.addView(btnClear);
        root.addView(quickRow);

        // แถวพิมพ์คำสั่ง + ปุ่ม Run
        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setPadding(0, 12, 0, 0);

        final EditText etCommand = new EditText(this);
        etCommand.setHint(Lang.tr("Type a shell command e.g. ls, pwd, dumpsys ..."));
        etCommand.setHintTextColor(Color.parseColor("#7C86A8"));
        etCommand.setTextColor(Color.WHITE);
        etCommand.setTextSize(13f);
        etCommand.setTypeface(android.graphics.Typeface.MONOSPACE);
        etCommand.setSingleLine(true);
        etCommand.setPadding(20, 16, 20, 16);
        styleBg(etCommand, "#0D0F15");
        etCommand.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        etCommand.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_GO);
        LinearLayout.LayoutParams etCommandParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        etCommandParams.setMargins(0, 0, 10, 0);
        etCommand.setLayoutParams(etCommandParams);
        inputRow.addView(etCommand);

        final TextView btnRun = new TextView(this);
        btnRun.setText("RUN");
        btnRun.setTextColor(Color.WHITE);
        btnRun.setTextSize(13f);
        btnRun.setTypeface(null, android.graphics.Typeface.BOLD);
        btnRun.setGravity(Gravity.CENTER);
        btnRun.setPadding(28, 16, 28, 16);
        styleBg(btnRun, "#7463E8");
        inputRow.addView(btnRun);
        root.addView(inputRow);

        // ครอบด้วย ScrollView เผื่อจอเตี้ย (แนวนอน/มีคีย์บอร์ด) จะเลื่อนดูได้ ไม่โดนตัด
        ScrollView dialogScroll = new ScrollView(this);
        dialogScroll.setFillViewport(true);
        dialogScroll.addView(root);

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setView(dialogScroll);
        builder.setNegativeButton(Lang.tr("Close"), null);
        AlertDialog dialog = builder.create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.parseColor("#181C27")));
        }

        // ตัวช่วยปิด/เปิดปุ่มทั้งหมดระหว่างรันคำสั่ง
        final View[] lockables = new View[]{btnRun, btn169, btnReset};

        // รันคำสั่งที่พิมพ์ ผ่าน Shizuku (background thread) แล้วเอาผลลัพธ์มาต่อท้าย output log
        Runnable executeCommand = () -> {
            String cmd = etCommand.getText().toString().trim();
            if (cmd.isEmpty()) return;

            tvOutput.append("\n$ " + cmd + "\n");
            etCommand.setText("");
            setViewsEnabled(lockables, false);

            new Thread(() -> {
                String result = runShizukuShell(cmd);
                runOnUiThread(() -> {
                    if (result == null) {
                        tvOutput.append(unavailableText + "\n");
                    } else {
                        tvOutput.append(result.isEmpty() ? Lang.tr("(no output)") + "\n" : result);
                    }
                    outputScroll.post(() -> outputScroll.fullScroll(View.FOCUS_DOWN));
                    setViewsEnabled(lockables, true);
                });
            }).start();
        };

        btnRun.setOnClickListener(v -> executeCommand.run());
        etCommand.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_GO) {
                executeCommand.run();
                return true;
            }
            return false;
        });

        // ปุ่ม 16:9
        btn169.setOnClickListener(v -> {
            tvOutput.append("\n$ " + Lang.tr("[16:9] adjusting screen ratio...") + "\n");
            setViewsEnabled(lockables, false);
            new Thread(() -> {
                String result = applyAspect169();
                runOnUiThread(() -> {
                    if (result == null) {
                        tvOutput.append("❌ " + unavailableText + "\n");
                    } else {
                        tvOutput.append(result);
                    }
                    outputScroll.post(() -> outputScroll.fullScroll(View.FOCUS_DOWN));
                    setViewsEnabled(lockables, true);
                });
            }).start();
        });

        // ปุ่ม RESET (คืนขนาดจอเดิมของเครื่อง)
        btnReset.setOnClickListener(v -> {
            tvOutput.append("\n$ wm size reset\n");
            setViewsEnabled(lockables, false);
            new Thread(() -> {
                String result = runShizukuShell("wm size reset");
                String now = (result == null) ? null : runShizukuShell("wm size");
                runOnUiThread(() -> {
                    if (result == null) {
                        tvOutput.append("❌ " + unavailableText + "\n");
                    } else {
                        if (!result.trim().isEmpty()) tvOutput.append(result);
                        tvOutput.append("↺ " + Lang.tr("Original screen size restored") + "\n" + (now == null ? "" : now));
                    }
                    outputScroll.post(() -> outputScroll.fullScroll(View.FOCUS_DOWN));
                    setViewsEnabled(lockables, true);
                });
            }).start();
        });

        // ปุ่ม CLEAR (ล้าง log บนหน้าจอ ไม่กระทบการตั้งค่าจอ)
        btnClear.setOnClickListener(v -> {
            tvOutput.setText(readyText);
            outputScroll.post(() -> outputScroll.fullScroll(View.FOCUS_UP));
        });

        dialog.show();
        // ขยายความกว้าง dialog ให้เต็มจอ เพราะ terminal ต้องการพื้นที่เยอะ
        if (dialog.getWindow() != null) {
            dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private TextView makeQuickButton(String text, String bgHex, String textHex) {
        TextView btn = new TextView(this);
        btn.setText(text);
        btn.setTextColor(Color.parseColor(textHex));
        btn.setTextSize(12f);
        btn.setTypeface(null, android.graphics.Typeface.BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(16, 14, 16, 14);
        styleBg(btn, bgHex);
        btn.setClickable(true);
        btn.setFocusable(true);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p.setMargins(0, 0, 10, 0);
        btn.setLayoutParams(p);
        return btn;
    }

    private void setViewsEnabled(View[] views, boolean enabled) {
        for (View v : views) {
            v.setEnabled(enabled);
            v.setAlpha(enabled ? 1f : 0.5f);
        }
    }

    // ===== ระบบปรับความละเอียดหน้าจอ + DPI (สไตล์เดียวกับ K7XD Playtwo) ใช้ "wm size" / "wm density" ผ่าน Shizuku =====
    private int resAspectW = 20, resAspectH = 9;     // สัดส่วนภาพที่เลือกอยู่ล่าสุด (จำไว้ข้ามการเปิดไดอะล็อก)
    private int resSelectedW = 0, resSelectedH = 0;  // ความละเอียดที่เลือกอยู่ล่าสุด
    private int resSelectedDpi = 0;                  // DPI ที่เลือกอยู่ล่าสุด (0 = ยังไม่เคยตั้ง)

    private TextView sectionLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(14f);
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        tv.setPadding(0, dp(10), 0, dp(6));
        return tv;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(Color.parseColor("#2A2F3D"));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 2);
        p.setMargins(0, dp(10), 0, 0);
        v.setLayoutParams(p);
        return v;
    }

    private RadioButton makeRadio(String text) {
        RadioButton rb = new RadioButton(this);
        rb.setText(text);
        rb.setTextColor(Color.WHITE);
        rb.setTextSize(13f);
        rb.setPadding(dp(6), dp(6), dp(16), dp(6));
        return rb;
    }

    private View wrapScrollH(View child) {
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(child);
        return hs;
    }

    // เปิดไดอะล็อกปรับความละเอียดหน้าจอ + DPI
    private void showResolutionDialog() {
        final int[][] aspectPairs = {{4, 3}, {16, 9}, {20, 9}, {22, 9}};
        final String[] aspectLabels = {"4:3", "16:9", "20:9", "22:9"};
        // ด้านสั้นอ้างอิงที่ใช้คำนวณความกว้างตามสัดส่วนที่เลือก (ตรงกับชุดในแอปต้นแบบ)
        final int[] refHeights = {540, 720, 900, 1080, 1440, 2160};
        final int[] dpiPresets = {240, 320, 480};

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        styleBg(root, "#181C27");
        root.setPadding(dp(18), dp(16), dp(18), dp(16));

        TextView title = new TextView(this);
        title.setText(Lang.tr("เพิ่ม"));
        title.setTextColor(Color.WHITE);
        title.setTextSize(18f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(title);

        // --- สัดส่วนภาพ ---
        root.addView(sectionLabel(Lang.tr("สัดส่วนภาพ")));
        final RadioGroup rgAspect = new RadioGroup(this);
        rgAspect.setOrientation(LinearLayout.HORIZONTAL);
        final RadioButton[] aspectBtns = new RadioButton[aspectLabels.length];
        for (int i = 0; i < aspectLabels.length; i++) {
            aspectBtns[i] = makeRadio(aspectLabels[i]);
            rgAspect.addView(aspectBtns[i]);
            if (aspectPairs[i][0] == resAspectW && aspectPairs[i][1] == resAspectH) {
                aspectBtns[i].setChecked(true);
            }
        }
        root.addView(wrapScrollH(rgAspect));

        // --- ความละเอียดหน้าจอ (เติมแบบไดนามิกตามสัดส่วนที่เลือก) ---
        root.addView(divider());
        root.addView(sectionLabel(Lang.tr("ความละเอียดหน้าจอ")));
        final LinearLayout resContainer = new LinearLayout(this);
        resContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(resContainer);

        // --- ความหนาแน่นพิกเซล (DPI) ---
        root.addView(divider());
        root.addView(sectionLabel(Lang.tr("ความหนาแน่นพิกเซล")));
        final RadioGroup rgDpi = new RadioGroup(this);
        final RadioButton[] dpiBtns = new RadioButton[dpiPresets.length + 1];
        for (int i = 0; i < dpiPresets.length; i++) {
            dpiBtns[i] = makeRadio(dpiPresets[i] + " DPI");
            final int presetVal = dpiPresets[i];
            dpiBtns[i].setOnClickListener(v -> resSelectedDpi = presetVal);
            rgDpi.addView(dpiBtns[i]);
        }
        final RadioButton rbCustomDpi = makeRadio(Lang.tr("DPI กำหนดเอง"));
        dpiBtns[dpiPresets.length] = rbCustomDpi;
        rgDpi.addView(rbCustomDpi);
        root.addView(rgDpi);

        LinearLayout dpiFieldRow = new LinearLayout(this);
        dpiFieldRow.setOrientation(LinearLayout.HORIZONTAL);
        dpiFieldRow.setGravity(Gravity.CENTER_VERTICAL);
        dpiFieldRow.setPadding(0, dp(6), 0, 0);
        final EditText etCustomDpi = new EditText(this);
        etCustomDpi.setInputType(InputType.TYPE_CLASS_NUMBER);
        etCustomDpi.setTextColor(Color.WHITE);
        etCustomDpi.setTextSize(14f);
        styleBg(etCustomDpi, "#0D0F15");
        etCustomDpi.setPadding(dp(14), dp(6), dp(14), dp(6));
        LinearLayout.LayoutParams etDpiParams = new LinearLayout.LayoutParams(
                dp(100), ViewGroup.LayoutParams.WRAP_CONTENT);
        etCustomDpi.setLayoutParams(etDpiParams);
        etCustomDpi.setOnClickListener(v -> rbCustomDpi.setChecked(true));
        etCustomDpi.setOnFocusChangeListener((v, hasFocus) -> { if (hasFocus) rbCustomDpi.setChecked(true); });
        dpiFieldRow.addView(etCustomDpi);
        TextView dpiUnit = new TextView(this);
        dpiUnit.setText("DPI");
        dpiUnit.setTextColor(Color.WHITE);
        dpiUnit.setPadding(dp(10), 0, 0, 0);
        dpiFieldRow.addView(dpiUnit);
        root.addView(dpiFieldRow);

        // เลือก DPI ตามค่าล่าสุดที่เคยตั้งไว้ (หรือ preset ถ้าตรงกันพอดี)
        boolean dpiMatchedPreset = false;
        for (int i = 0; i < dpiPresets.length; i++) {
            if (resSelectedDpi == dpiPresets[i]) { dpiBtns[i].setChecked(true); dpiMatchedPreset = true; break; }
        }
        if (!dpiMatchedPreset) {
            rbCustomDpi.setChecked(true);
            etCustomDpi.setText(String.valueOf(resSelectedDpi > 0 ? resSelectedDpi
                    : getResources().getDisplayMetrics().densityDpi));
        }

        // สร้าง/อัปเดตรายการความละเอียดใหม่ทุกครั้งที่เปลี่ยนสัดส่วนภาพ
        final Runnable[] rebuildRes = new Runnable[1];
        rebuildRes[0] = () -> {
            resContainer.removeAllViews();
            RadioGroup rgRes = new RadioGroup(this);
            rgRes.setOrientation(LinearLayout.VERTICAL);
            boolean matchedExisting = false;
            for (int h : refHeights) {
                int w = Math.round(h * (float) resAspectW / resAspectH);
                w -= (w % 2); // ปัดให้เป็นเลขคู่ (wm size ต้องการค่าคู่)
                RadioButton rb = makeRadio(w + " x " + h);
                final int fw = w, fh = h;
                rb.setOnClickListener(v -> { resSelectedW = fw; resSelectedH = fh; });
                rgRes.addView(rb);
                if (fw == resSelectedW && fh == resSelectedH) { rb.setChecked(true); matchedExisting = true; }
            }
            if (!matchedExisting) {
                // ค่าเริ่มต้น: เลือกตัวกลางๆ (ด้านสั้น 1080) แล้วจำไว้เป็นค่าที่เลือก
                for (int i = 0; i < rgRes.getChildCount(); i++) {
                    RadioButton rb = (RadioButton) rgRes.getChildAt(i);
                    if (rb.getText().toString().endsWith(" x 1080")) {
                        rb.setChecked(true);
                        rb.callOnClick();
                        break;
                    }
                }
            }
            resContainer.addView(rgRes);
        };
        rebuildRes[0].run();

        rgAspect.setOnCheckedChangeListener((group, checkedId) -> {
            for (int i = 0; i < aspectBtns.length; i++) {
                if (aspectBtns[i].getId() == checkedId) {
                    resAspectW = aspectPairs[i][0];
                    resAspectH = aspectPairs[i][1];
                    resSelectedW = 0; resSelectedH = 0; // สัดส่วนเปลี่ยน ต้องเลือกความละเอียดใหม่
                    rebuildRes[0].run();
                    break;
                }
            }
        });

        // --- ปุ่ม ยกเลิก / บันทึก ---
        root.addView(divider());
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER);
        btnRow.setPadding(0, dp(12), 0, 0);

        TextView btnCancel = new TextView(this);
        btnCancel.setText(Lang.tr("ยกเลิก"));
        btnCancel.setTextColor(Color.parseColor("#9CA3AF"));
        btnCancel.setTextSize(15f);
        btnCancel.setGravity(Gravity.CENTER);
        btnCancel.setPadding(dp(28), dp(14), dp(28), dp(14));
        btnRow.addView(btnCancel);

        TextView btnSave = new TextView(this);
        btnSave.setText(Lang.tr("บันทึก"));
        btnSave.setTextColor(Color.WHITE);
        btnSave.setTypeface(null, android.graphics.Typeface.BOLD);
        btnSave.setTextSize(15f);
        btnSave.setGravity(Gravity.CENTER);
        btnSave.setPadding(dp(28), dp(14), dp(28), dp(14));
        styleBg(btnSave, "#2563EB");
        LinearLayout.LayoutParams saveParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        saveParams.setMargins(dp(16), 0, 0, 0);
        btnRow.addView(btnSave, saveParams);
        root.addView(btnRow);

        ScrollView dialogScroll = new ScrollView(this);
        dialogScroll.setFillViewport(true);
        dialogScroll.addView(root);

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setView(dialogScroll);
        final AlertDialog dialog = builder.create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.parseColor("#181C27")));
        }

        btnCancel.setOnClickListener(v -> dialog.dismiss());

        btnSave.setOnClickListener(v -> {
            if (resSelectedW <= 0 || resSelectedH <= 0) {
                Toast.makeText(this, Lang.tr("กรุณาเลือกความละเอียดหน้าจอ"), Toast.LENGTH_SHORT).show();
                return;
            }
            int dpiToApply;
            if (rbCustomDpi.isChecked()) {
                String raw = etCustomDpi.getText().toString().trim();
                if (raw.isEmpty()) {
                    Toast.makeText(this, Lang.tr("กรุณาใส่ค่า DPI"), Toast.LENGTH_SHORT).show();
                    return;
                }
                try {
                    dpiToApply = Integer.parseInt(raw);
                } catch (NumberFormatException e) {
                    Toast.makeText(this, Lang.tr("ค่า DPI ไม่ถูกต้อง"), Toast.LENGTH_SHORT).show();
                    return;
                }
            } else {
                dpiToApply = dpiPresets[0];
                for (int i = 0; i < dpiPresets.length; i++) if (dpiBtns[i].isChecked()) dpiToApply = dpiPresets[i];
            }
            if (dpiToApply < 100 || dpiToApply > 900) {
                Toast.makeText(this, Lang.tr("ค่า DPI ควรอยู่ระหว่าง 100-900"), Toast.LENGTH_SHORT).show();
                return;
            }
            resSelectedDpi = dpiToApply;
            applyResolutionAndDpi(resSelectedW, resSelectedH, resSelectedDpi, dialog);
        });

        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    // สั่ง "wm size WxH" + "wm density D" ผ่าน Shizuku (เธรดพื้นหลัง) แล้วแจ้งผลลัพธ์
    private void applyResolutionAndDpi(int w, int h, int dpi, Dialog dialog) {
        Toast.makeText(this, Lang.tr("กำลังปรับความละเอียด..."), Toast.LENGTH_SHORT).show();
        // ปิดหน้าต่างก่อนสั่ง wm เพราะการเปลี่ยนขนาดจอ/DPI อาจทำให้ Activity ถูกสร้างใหม่
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
        final Context appContext = getApplicationContext();
        new Thread(() -> {
            // wm size ต้องเรียงตามแนวปกติของเครื่อง (มือถือ = ด้านสั้นก่อน, แท็บเล็ตแนวนอน = ด้านยาวก่อน)
            String physical = runShizukuShell("wm size");
            Matcher pm = Pattern.compile("Physical size:\\s*(\\d+)x(\\d+)")
                    .matcher(physical == null ? "" : physical);
            boolean landscapeNative = pm.find()
                    && Integer.parseInt(pm.group(1)) > Integer.parseInt(pm.group(2));
            int sizeW = landscapeNative ? Math.max(w, h) : Math.min(w, h);
            int sizeH = landscapeNative ? Math.min(w, h) : Math.max(w, h);
            String sizeResult = runShizukuShell("wm size " + sizeW + "x" + sizeH);
            String dpiResult = (sizeResult == null) ? null : runShizukuShell("wm density " + dpi);
            final boolean ok = sizeResult != null && dpiResult != null;
            runOnUiThread(() -> {
                if (!ok) {
                    if (isFinishing() || isDestroyed()) return;
                    new android.app.AlertDialog.Builder(this)
                            .setMessage(Lang.tr("ไม่สามารถปรับความละเอียดได้ กรุณาเปิด Shizuku Service และอนุญาตสิทธิ์ก่อน (ดูที่หน้าแอคติเวท)"))
                            .setPositiveButton(Lang.tr("ปิด"), null)
                            .show();
                } else {
                    Toast.makeText(appContext, "✅ " + Lang.tr("ปรับความละเอียดเป็น ") + w + "x" + h
                            + " @ " + dpi + " DPI " + Lang.tr("สำเร็จ"), Toast.LENGTH_LONG).show();
                }
            });
        }).start();
    }

    // ปรับจอให้เป็น 16:9 ด้วย "wm size" (เรียกจากเธรดพื้นหลังเท่านั้น)
    // คืนข้อความผลลัพธ์ หรือ null ถ้า Shizuku ใช้ไม่ได้
    // หลักการ: คงด้านสั้นไว้ แล้วลดด้านยาวให้ได้ 16:9 (เช่น 1080x2400 -> 1080x1920)
    // ถ้าอยากกลับ กดปุ่ม RESET (wm size reset)
    private String applyAspect169() {
        String sizeOut = runShizukuShell("wm size");
        if (sizeOut == null) return null;

        Matcher m = Pattern.compile("Physical size:\\s*(\\d+)x(\\d+)").matcher(sizeOut);
        if (!m.find()) {
            return Lang.tr("Cannot read the screen size") + "\n" + sizeOut;
        }
        int w = Integer.parseInt(m.group(1));
        int h = Integer.parseInt(m.group(2));
        int shortSide = Math.min(w, h);
        int longSide = Math.max(w, h);

        int target = (shortSide * 16) / 9;
        target = target - (target % 2); // ทำให้เป็นเลขคู่

        if (target >= longSide) {
            return Lang.tr("This screen is already 16:9 or wider (") + w + "x" + h + Lang.tr(") no adjustment needed") + "\n";
        }

        int nw, nh;
        if (w <= h) { // จอตั้งเป็นค่าเริ่มต้น (มือถือทั่วไป)
            nw = w;
            nh = target;
        } else {      // จอแนวนอนเป็นค่าเริ่มต้น (แท็บเล็ต)
            nw = target;
            nh = h;
        }

        String cmd = "wm size " + nw + "x" + nh;
        String out = runShizukuShell(cmd);
        if (out == null) return null;

        String now = runShizukuShell("wm size");
        StringBuilder sb = new StringBuilder();
        sb.append("$ ").append(cmd).append("\n");
        if (!out.trim().isEmpty()) sb.append(out);
        sb.append(Lang.tr("16:9 set (")).append(nw).append("x").append(nh).append(")\n");
        if (now != null) sb.append(now);
        sb.append(Lang.tr("If the screen looks odd, press RESET to restore the original")).append("\n");
        return sb.toString();
    }

    private void handleActivationClick() {
        if (isReallyActivated()) {
            showDeactivationDialog();
        } else {
            showActivationMethodSelector();
        }
    }

    private void showActivationMethodSelector() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(32, 24, 32, 24);
        styleBg(container, "#181C27");

        TextView tvTitle = new TextView(this);
        tvTitle.setText(Lang.tr("Please select the activation method."));
        tvTitle.setTextColor(Color.parseColor("#7DD3FC"));
        tvTitle.setTextSize(15f);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setPadding(0, 0, 0, 24);
        container.addView(tvTitle);

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setView(container);
        AlertDialog dialog = builder.create();

        container.addView(createMethodButton(Lang.tr("Shizuku Activation"), v -> {
            dialog.dismiss();
            showProShizukuActivationDialog();
        }));

        container.addView(createMethodButton(Lang.tr("Wireless Activation (ADB)"), v -> {
            dialog.dismiss();
            showWirelessActivationGuide();
        }));

        container.addView(createMethodButton(Lang.tr("Wired / Computer Activation"), v -> {
            dialog.dismiss();
            showPcActivationGuideDialog();
        }));

        container.addView(createMethodButton(Lang.tr("Quick Activation (Command)"), v -> {
            dialog.dismiss();
            ShellActivationDialog.show(MainActivity.this);
        }));

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.parseColor("#181C27")));
        }
        dialog.show();
    }

    private View createMethodButton(String text, View.OnClickListener listener) {
        TextView btn = new TextView(this);
        btn.setText(text);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(13f);
        btn.setTypeface(null, android.graphics.Typeface.BOLD);
        btn.setPadding(dp(16), dp(12), dp(16), dp(12));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 8, 0, 8);
        btn.setLayoutParams(params);
        styleBg(btn, "#252B3A");
        btn.setOnClickListener(listener);

        return btn;
    }

    private void showProShizukuActivationDialog() {
        boolean binderRunning = false;
        boolean hasPermission = false;
        try {
            binderRunning = Shizuku.pingBinder();
            if (binderRunning) {
                hasPermission = (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED);
            }
        } catch (Exception ignored) {}

        final boolean isBinderRunning = binderRunning;
        final boolean isHasPermission = hasPermission;

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(32, 24, 32, 24);
        styleBg(container, "#181C27");

        TextView tvTitle = new TextView(this);
        tvTitle.setText(Lang.tr("Shizuku Activation"));
        tvTitle.setTextColor(Color.parseColor("#7DD3FC"));
        tvTitle.setTextSize(18f);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setPadding(0, 0, 0, 24);
        container.addView(tvTitle);

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setView(container);
        AlertDialog dialog = builder.create();

        container.addView(createProStepRow(Lang.tr("1. Start Shizuku service"), isBinderRunning, v -> {
            try {
                Intent intent = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
                if (intent != null) {
                    startActivity(intent);
                    Toast.makeText(this, Lang.tr("Open Start in the Shizuku app, then come back to this page"), Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this, Lang.tr("Shizuku app not found on this device"), Toast.LENGTH_SHORT).show();
                }
            } catch (Exception e) {
                Toast.makeText(this, Lang.tr("Please open the Shizuku app yourself"), Toast.LENGTH_SHORT).show();
            }
        }));

        container.addView(createProStepRow(Lang.tr("2. Grant permission to use Shizuku"), isHasPermission, v -> {
            try {
                if (Shizuku.pingBinder()) {
                    Shizuku.requestPermission(0);
                    Toast.makeText(this, "⚠️ " + Lang.tr("Tap 'Allow' in the Shizuku window"), Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this, "⚠️ " + Lang.tr("Start the Shizuku Service in step 1 first"), Toast.LENGTH_SHORT).show();
                }
            } catch (Exception e) {
                Toast.makeText(this, Lang.tr("Error requesting permission"), Toast.LENGTH_SHORT).show();
            }
        }));

        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        row3.setGravity(Gravity.CENTER_VERTICAL);
        row3.setPadding(0, 16, 0, 8);

        TextView tvText3 = new TextView(this);
        tvText3.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
        tvText3.setText(Lang.tr("3. Tap to Activate"));
        tvText3.setTextColor(Color.WHITE);
        tvText3.setTextSize(13f);
        row3.addView(tvText3);

        TextView btnActivate = new TextView(this);
        btnActivate.setText(Lang.tr(isHasPermission ? "READY" : "ACTIVATE"));
        btnActivate.setTextColor(Color.WHITE);
        btnActivate.setTextSize(12f);
        btnActivate.setTypeface(null, android.graphics.Typeface.BOLD);
        btnActivate.setPadding(28, 14, 28, 14);
        styleBg(btnActivate, isHasPermission ? "#4ADE80" : "#7463E8");

        btnActivate.setOnClickListener(v -> {
            try {
                boolean binderOK = Shizuku.pingBinder();
                boolean permOK = binderOK && (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED);

                if (permOK) {
                    TouchSimulator.setShizukuEnabled(this, true);
                    checkRealActivationStatus();
                    Toast.makeText(this, "✅ " + Lang.tr("Activation Successful!"), Toast.LENGTH_LONG).show();
                    dialog.dismiss();
                } else if (binderOK) {
                    Shizuku.requestPermission(0);
                    Toast.makeText(this, "⚠️ " + Lang.tr("Tap 'Allow' in the Shizuku window"), Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this, "❌ " + Lang.tr("Start the Shizuku Service in step 1 first"), Toast.LENGTH_SHORT).show();
                }
            } catch (Exception e) {
                Toast.makeText(this, "❌ " + Lang.tr("An error occurred"), Toast.LENGTH_SHORT).show();
            }
        });
        row3.addView(btnActivate);
        container.addView(row3);

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.parseColor("#181C27")));
        }

        currentDialog = dialog;
        currentDialogType = "SHIZUKU";
        dialog.show();
    }

    private View createProStepRow(String titleText, boolean isDone, View.OnClickListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, 12, 0, 12);

        TextView tvText = new TextView(this);
        tvText.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
        tvText.setText(titleText);
        tvText.setTextColor(Color.WHITE);
        tvText.setTextSize(13f);
        row.addView(tvText);

        if (isDone) {
            TextView tvCheck = new TextView(this);
            tvCheck.setText("✓");
            tvCheck.setTextColor(Color.parseColor("#4ADE80"));
            tvCheck.setTextSize(18f);
            tvCheck.setTypeface(null, android.graphics.Typeface.BOLD);
            tvCheck.setPadding(16, 0, 16, 0);
            row.addView(tvCheck);
        } else {
            TextView btnAction = new TextView(this);
            btnAction.setText(Lang.tr("RUN / ALLOW"));
            btnAction.setTextColor(Color.WHITE);
            btnAction.setTextSize(11f);
            btnAction.setTypeface(null, android.graphics.Typeface.BOLD);
            btnAction.setPadding(20, 10, 20, 10);
            styleBg(btnAction, "#7463E8");
            btnAction.setOnClickListener(listener);
            row.addView(btnAction);
        }

        return row;
    }

    // ใช้ WirelessActivationDialog (wizard 6 ขั้นตอน: Developer options -> USB debugging
    // -> Wireless debugging -> PAIR -> รอพอร์ตอัตโนมัติ -> ACTIVATE)
    private void showWirelessActivationGuide() {
        wirelessDialog = WirelessActivationDialog.show(this, () -> {
            checkRealActivationStatus();
            refreshCurrentDialog();
        });
        currentDialog = wirelessDialog.getDialog();
        currentDialogType = "WIRELESS";
    }

    private void showPcActivationGuideDialog() {
        boolean hasPermission = isReallyActivated();
        String statusCheck = hasPermission ? Lang.tr(" [ ✅ Connected ]") : Lang.tr(" [ ❌ Not Connected ]");

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        TextView tvTitle = new TextView(this);
        tvTitle.setText(Lang.tr("Wired / Computer Activation"));
        tvTitle.setTextColor(Color.parseColor("#7DD3FC"));
        tvTitle.setTextSize(14f);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setPadding(32, 32, 32, 16);
        builder.setCustomTitle(tvTitle);

        builder.setMessage(Lang.tr("1. Connect device via USB\n2. Enable USB Debugging\n3. Run PC activation command\n\nStatus:") + statusCheck);

        builder.setPositiveButton(Lang.tr("ACTIVATE"), (dialog, which) -> {
            // หลังกด Deactivate แล้ว กด ACTIVATE เพื่อกลับมาใช้ทางเชื่อมที่คอมเปิดไว้
            TouchSimulator.setShizukuEnabled(this, true);
            checkRealActivationStatus();
            if (isReallyActivated()) {
                Toast.makeText(this, "✅ " + Lang.tr("Connection Successful!"), Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "❌ " + Lang.tr("Connection not found"), Toast.LENGTH_SHORT).show();
            }
        });
        builder.setNegativeButton(Lang.tr("Close"), null);

        AlertDialog dialog = builder.create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.parseColor("#181C27")));
        }

        currentDialog = dialog;
        currentDialogType = "PC";
        dialog.show();
    }

    private void showDeactivationDialog() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        TextView tvTitle = new TextView(this);
        tvTitle.setText(Lang.tr("Activation Status"));
        tvTitle.setTextColor(Color.parseColor("#7DD3FC"));
        tvTitle.setTextSize(14f);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setPadding(32, 32, 32, 16);
        builder.setCustomTitle(tvTitle);

        // บอกวิธีที่ใช้งานอยู่ (Command หรือ Shizuku)
        builder.setMessage(isShellServerActive()
                ? Lang.tr("Current Status: Activated & Ready (Command Active)")
                : Lang.tr("Current Status: Activated & Ready (Shizuku Active)"));

        builder.setPositiveButton(Lang.tr("Refresh Status"), (dialog, which) -> {
            checkRealActivationStatus();
            Toast.makeText(this, Lang.tr("Status Refreshed"), Toast.LENGTH_SHORT).show();
        });
        // ปุ่มปิดระบบแอคติเวท
        builder.setNeutralButton(Lang.tr("Deactivate"), (dialog, which) -> deactivateSystem());
        builder.setNegativeButton(Lang.tr("Close"), null);

        AlertDialog dialog = builder.create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.parseColor("#181C27")));
        }
        dialog.show();
    }

    // ปิดระบบแอคติเวท (ทั้ง Command และ Shizuku)
    private void deactivateSystem() {
        // ปล่อยนิ้วเสมือนที่อาจค้างอยู่ และหยุด overlay
        try { TouchSimulator.releaseAllKeys(); } catch (Exception ignored) {}
        try { stopService(new Intent(this, FloatingService.class)); } catch (Exception ignored) {}

        final boolean hadServer = isShellServerActive();

        // รอให้ CANCEL ที่ปล่อยนิ้วถูกส่งออกไปก่อน แล้วค่อยตัดทางส่ง event
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            // เลิกใช้ Shizuku (Shizuku ยังรันอยู่ แต่แอปจะไม่ใช้ จนกว่าจะกด Activate ใหม่)
            TouchSimulator.setShizukuEnabled(MainActivity.this, false);
            if (hadServer) {
                // Quick Activation (Command): สั่งปิด InputServer
                ShellServerClient.stopServerAsync(sent -> finishDeactivation(sent));
            } else {
                finishDeactivation(true);
            }
        }, 200);
    }

    private void finishDeactivation(boolean serverStopped) {
        checkRealActivationStatus();
        refreshCurrentDialog();
        if (!serverStopped) {
            Toast.makeText(this, "❌ " + Lang.tr("Failed to stop the server, try running the activate command again"), Toast.LENGTH_LONG).show();
        } else if (isReallyActivated()) {
            Toast.makeText(this, "⚠️ " + Lang.tr("A connection is still active"), Toast.LENGTH_LONG).show();
        } else {
            Toast.makeText(this, "✅ " + Lang.tr("Deactivated"), Toast.LENGTH_LONG).show();
        }
    }

    private void checkInputDevicesStatus() {
        if (layoutPeripheralsContainer == null) return;
        layoutPeripheralsContainer.removeAllViews();

        int[] deviceIds = InputDevice.getDeviceIds();
        List<String> connectedDevices = new ArrayList<>();

        for (int id : deviceIds) {
            InputDevice device = InputDevice.getDevice(id);
            if (device != null) {
                int sources = device.getSources();
                String name = device.getName();

                if (name != null) {
                    String lowerName = name.toLowerCase();
                    if (lowerName.contains("gpio") || lowerName.contains("pmic") ||
                            lowerName.contains("resin") || lowerName.contains("pwrkey") ||
                            lowerName.contains("touchscreen") || lowerName.contains("touchpad") ||
                            lowerName.contains("e-pen") || lowerName.contains("pen") ||
                            device.isVirtual()) {
                        continue;
                    }
                }

                boolean isKeyboard = (sources & InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD;
                boolean isMouse = (sources & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE ||
                        (sources & InputDevice.SOURCE_STYLUS) == InputDevice.SOURCE_STYLUS;

                if ((isKeyboard || isMouse) && !connectedDevices.contains(name)) {
                    connectedDevices.add(name);
                }
            }
        }

        if (connectedDevices.isEmpty()) {
            TextView tvEmpty = new TextView(this);
            tvEmpty.setText(Lang.tr("• No peripherals connected"));
            tvEmpty.setTextColor(Color.parseColor("#F87171"));
            tvEmpty.setTextSize(12f);
            layoutPeripheralsContainer.addView(tvEmpty);
        } else {
            for (String deviceName : connectedDevices) {
                TextView tvDevice = new TextView(this);
                tvDevice.setText("• " + deviceName);
                tvDevice.setTextColor(Color.parseColor("#FFFFFF"));
                tvDevice.setTextSize(13f);
                tvDevice.setPadding(0, 4, 0, 4);
                layoutPeripheralsContainer.addView(tvDevice);
            }
        }
    }

    private void loadSavedGames() {
        SharedPreferences prefs = getSharedPreferences(PREF_NAME, MODE_PRIVATE);
        String jsonStr = prefs.getString(KEY_SAVED_GAMES_JSON, "");

        savedGamesList.clear();

        try {
            if (!jsonStr.isEmpty()) {
                JSONArray jsonArray = new JSONArray(jsonStr);
                for (int i = 0; i < jsonArray.length(); i++) {
                    JSONObject obj = jsonArray.getJSONObject(i);
                    String name = obj.getString("name");
                    String packageName = obj.getString("packageName");
                    savedGamesList.add(new GameItem(name, packageName));
                }
            }
        } catch (Exception e) {
            try {
                Set<String> packageSet = prefs.getStringSet(KEY_SAVED_PACKAGES_SET, new HashSet<>());
                PackageManager pm = getPackageManager();
                for (String pkg : packageSet) {
                    try {
                        ApplicationInfo appInfo = pm.getApplicationInfo(pkg, 0);
                        String name = pm.getApplicationLabel(appInfo).toString();
                        savedGamesList.add(new GameItem(name, pkg));
                    } catch (Exception ignored) {}
                }
            } catch (Exception ignored) {}
        }

        renderSavedGamesUI();
    }

    private void saveGamesList() {
        try {
            JSONArray jsonArray = new JSONArray();
            Set<String> packageSet = new HashSet<>();

            for (GameItem item : savedGamesList) {
                JSONObject obj = new JSONObject();
                obj.put("name", item.name);
                obj.put("packageName", item.packageName);
                jsonArray.put(obj);
                packageSet.add(item.packageName);
            }

            SharedPreferences prefs = getSharedPreferences(PREF_NAME, MODE_PRIVATE);
            prefs.edit()
                    .putString(KEY_SAVED_GAMES_JSON, jsonArray.toString())
                    .putStringSet(KEY_SAVED_PACKAGES_SET, packageSet)
                    .commit();

        } catch (Exception ignored) {}
    }

    private void renderSavedGamesUI() {
        if (layoutGamesContainer == null) return;
        layoutGamesContainer.removeAllViews();
        PackageManager pm = getPackageManager();

        // เกมเป็นบล็อกสี่เหลี่ยมแนวตั้ง (ไอคอนบน ชื่อล่าง ✕ มุมขวาบน) เรียงแถวละ 5 บล็อก
        final int perRow = 5;
        LinearLayout row = null;
        for (int i = 0; i < savedGamesList.size(); i++) {
            GameItem item = savedGamesList.get(i);

            if (i % perRow == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                layoutGamesContainer.addView(row);
            }

            CardView gameCard = new CardView(this);
            LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            cardParams.setMargins(dp(4), 0, dp(4), dp(8));
            gameCard.setLayoutParams(cardParams);
            gameCard.setCardBackgroundColor(Color.parseColor("#181C27"));
            gameCard.setRadius(dp(16));
            gameCard.setCardElevation(3f);

            FrameLayout tile = new FrameLayout(this);
            tile.setMinimumHeight(dp(92)); // สูงพอให้เป็นบล็อกสี่เหลี่ยม ปรับได้

            LinearLayout contentLayout = new LinearLayout(this);
            contentLayout.setOrientation(LinearLayout.VERTICAL);
            contentLayout.setGravity(Gravity.CENTER);
            contentLayout.setPadding(dp(8), dp(8), dp(8), dp(8));
            contentLayout.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            ImageView ivIcon = new ImageView(this);
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(48), dp(48));
            iconParams.gravity = Gravity.CENTER_HORIZONTAL;
            ivIcon.setLayoutParams(iconParams);
            try {
                Drawable icon = pm.getApplicationIcon(item.packageName);
                ivIcon.setImageDrawable(icon);
            } catch (Exception e) {
                ivIcon.setImageResource(android.R.drawable.sym_def_app_icon);
            }
            contentLayout.addView(ivIcon);

            TextView tvName = new TextView(this);
            LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            textParams.setMargins(0, dp(4), 0, 0);
            tvName.setLayoutParams(textParams);
            tvName.setText(item.name);
            tvName.setTextColor(Color.WHITE);
            tvName.setTextSize(13f);
            tvName.setGravity(Gravity.CENTER);
            tvName.setMaxLines(1);
            tvName.setEllipsize(android.text.TextUtils.TruncateAt.END);
            contentLayout.addView(tvName);
            tile.addView(contentLayout);

            TextView tvDelete = new TextView(this);
            tvDelete.setText("✕");
            tvDelete.setTextColor(Color.parseColor("#8A93B2"));
            tvDelete.setTextSize(16f);
            tvDelete.setPadding(16, 10, 16, 10);
            tvDelete.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.END));
            final int index = i;
            tvDelete.setOnClickListener(v -> {
                savedGamesList.remove(index);
                saveGamesList();
                renderSavedGamesUI();
                Toast.makeText(this, Lang.tr("Game removed"), Toast.LENGTH_SHORT).show();
            });
            tile.addView(tvDelete);

            gameCard.addView(tile);

            gameCard.setOnClickListener(v -> {
                if (isReallyActivated()) {
                    launchGame(item.packageName);
                } else {
                    Toast.makeText(this, "❌ " + Lang.tr("Please activate the Shizuku system before entering the game!"), Toast.LENGTH_LONG).show();
                    showActivationMethodSelector();
                }
            });

            row.addView(gameCard);
        }

        // เติมช่องว่างท้ายแถวสุดท้าย ให้บล็อกกว้างเท่ากันทุกใบ
        if (row != null) {
            int rest = perRow - row.getChildCount();
            for (int k = 0; k < rest; k++) {
                View spacer = new View(this);
                LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, 1, 1f);
                sp.setMargins(6, 0, 6, 0);
                spacer.setLayoutParams(sp);
                row.addView(spacer);
            }
        }
    }

    private void loadInstalledApps() {
        allInstalledApps.clear();
        PackageManager pm = getPackageManager();
        List<ApplicationInfo> packages = pm.getInstalledApplications(PackageManager.GET_META_DATA);

        for (ApplicationInfo appInfo : packages) {
            try {
                if (appInfo.packageName.equals(getPackageName())) continue;
                if (pm.getLaunchIntentForPackage(appInfo.packageName) == null) continue;

                String pkg = appInfo.packageName.toLowerCase();

                if (pkg.contains("android") ||
                        pkg.contains("samsung") ||
                        pkg.contains("google") ||
                        pkg.contains("sec.android") ||
                        pkg.contains("miui") ||
                        pkg.contains("oppo") ||
                        pkg.contains("vivo") ||
                        pkg.contains("huawei") ||
                        pkg.contains("ui.quicktool") ||
                        pkg.contains("providers") ||
                        pkg.contains("overlay")) {
                    continue;
                }

                String name = pm.getApplicationLabel(appInfo).toString();
                Drawable icon;
                try {
                    icon = pm.getApplicationIcon(appInfo);
                } catch (Exception e) {
                    icon = getResources().getDrawable(android.R.drawable.sym_def_app_icon, null);
                }

                if (!name.isEmpty()) {
                    allInstalledApps.add(new AppInfo(name, appInfo.packageName, icon));
                }
            } catch (Exception ignored) {}
        }

        Collections.sort(allInstalledApps, (a, b) -> a.name.compareToIgnoreCase(b.name));
    }

    public void showAppSelectionDialog() {
        try {
            loadInstalledApps();

            if (allInstalledApps.isEmpty()) {
                Toast.makeText(this, Lang.tr("No apps found"), Toast.LENGTH_SHORT).show();
                return;
            }

            filteredApps.clear();
            filteredApps.addAll(allInstalledApps);

            LinearLayout rootLayout = new LinearLayout(this);
            rootLayout.setOrientation(LinearLayout.VERTICAL);
            rootLayout.setPadding(24, 24, 24, 24);
            styleBg(rootLayout, "#161925");

            TextView tvTitle = new TextView(this);
            tvTitle.setText(Lang.tr("🎮 Select Game or App (Max 5)"));
            tvTitle.setTextColor(Color.WHITE);
            tvTitle.setTextSize(15f);
            tvTitle.setPadding(0, 0, 0, 16);
            rootLayout.addView(tvTitle);

            EditText etSearch = new EditText(this);
            etSearch.setHint(Lang.tr("🔍 Search app..."));
            etSearch.setHintTextColor(Color.parseColor("#7C86A8"));
            etSearch.setTextColor(Color.WHITE);
            etSearch.setTextSize(13f);
            etSearch.setPadding(20, 16, 20, 16);
            styleBg(etSearch, "#0D0F15");
            rootLayout.addView(etSearch);

            GridView gridView = new GridView(this);
            gridView.setNumColumns(3);
            gridView.setVerticalSpacing(20);
            gridView.setHorizontalSpacing(14);
            gridView.setPadding(0, 20, 0, 0);

            LinearLayout.LayoutParams gridParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 750);
            gridView.setLayoutParams(gridParams);
            rootLayout.addView(gridView);

            AppGridAdapter adapter = new AppGridAdapter();
            gridView.setAdapter(adapter);

            AlertDialog dialog = new AlertDialog.Builder(this)
                    .setView(rootLayout)
                    .create();

            if (dialog.getWindow() != null) {
                dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            }

            etSearch.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                    filteredApps.clear();
                    String query = s.toString().toLowerCase().trim();
                    if (query.isEmpty()) {
                        filteredApps.addAll(allInstalledApps);
                    } else {
                        for (AppInfo app : allInstalledApps) {
                            if (app.name.toLowerCase().contains(query)) {
                                filteredApps.add(app);
                            }
                        }
                    }
                    adapter.notifyDataSetChanged();
                }

                @Override
                public void afterTextChanged(Editable s) {}
            });

            gridView.setOnItemClickListener((parent, view, position, id) -> {
                if (position >= 0 && position < filteredApps.size()) {
                    AppInfo selectedApp = filteredApps.get(position);

                    for (GameItem item : savedGamesList) {
                        if (item.packageName.equals(selectedApp.packageName)) {
                            Toast.makeText(this, Lang.tr("Game already added"), Toast.LENGTH_SHORT).show();
                            return;
                        }
                    }

                    savedGamesList.add(new GameItem(selectedApp.name, selectedApp.packageName));
                    saveGamesList();
                    renderSavedGamesUI();

                    dialog.dismiss();
                    Toast.makeText(this, Lang.tr("Added: ") + selectedApp.name, Toast.LENGTH_SHORT).show();
                }
            });

            dialog.show();
        } catch (Exception e) {
            Toast.makeText(this, Lang.tr("Error loading apps: ") + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private boolean hasUsageStatsPermission() {
        AppOpsManager appOps = (AppOpsManager) getSystemService(Context.APP_OPS_SERVICE);
        int mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    // ===================== ระบบเปิดเกมบนจอ DeX =====================

    // จอที่ MainActivity อยู่ตอนนี้ (0 = มือถือ)
    @SuppressWarnings("deprecation")
    private int myDisplayId() {
        try {
            return getWindowManager().getDefaultDisplay().getDisplayId();
        } catch (Exception e) {
            return Display.DEFAULT_DISPLAY;
        }
    }

    // Samsung DeX เปิดอยู่หรือไม่ (อ่าน Configuration.semDesktopModeEnabled ผ่าน reflection)
    private boolean isDexModeActive() {
        try {
            Configuration c = getResources().getConfiguration();
            java.lang.reflect.Field f = Configuration.class.getField("semDesktopModeEnabled");
            if (f.getInt(c) == 1) return true;
        } catch (Throwable ignored) {}
        try {
            // อาจไม่ใช่ DeX แต่ไม่ใช่ Samsung: นับว่าเปิดเมื่อมี MainActivity อยู่บนจอนอก
            if (myDisplayId() != Display.DEFAULT_DISPLAY) return true;
        } catch (Throwable ignored) {}
        return false;
    }

    // รันคำสั่ง shell ผ่าน Shizuku (เรียกจากเธรดพื้นหลังเท่านั้น) คืน null ถ้าใช้ไม่ได้
    private String runShizukuShell(String cmd) {
        try {
            if (!Shizuku.pingBinder()
                    || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return null;
            java.lang.reflect.Method m = Shizuku.class.getDeclaredMethod(
                    "newProcess", String[].class, String[].class, String.class);
            m.setAccessible(true);
            Process p = (Process) m.invoke(null, new Object[]{
                    new String[]{"sh", "-c", cmd + " 2>&1"}, null, null});
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String l;
            while ((l = r.readLine()) != null) sb.append(l).append('\n');
            try { r.close(); } catch (Exception ignored) {}
            try { p.waitFor(); } catch (Exception ignored) {}
            try { p.destroy(); } catch (Exception ignored) {}
            return sb.toString();
        } catch (Throwable t) {
            Log.w("DEX", "runShizukuShell failed: " + t);
            return null;
        }
    }

    // หา displayId ของจอ DeX/จอนอก คืน -1 ถ้าไม่เจอ (เรียกจากเธรดพื้นหลัง)
    private int detectExternalDisplayId() {
        // 1) MainActivity เปิดอยู่บนจอนอกอยู่แล้ว ใช้จอนั้นเลย
        int mine = myDisplayId();
        if (mine != Display.DEFAULT_DISPLAY) return mine;

        // 2) จอนอกที่แอปมองเห็น (ไม่นับจอ private)
        try {
            DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
            if (dm != null) {
                for (Display d : dm.getDisplays()) {
                    if (d.getDisplayId() == Display.DEFAULT_DISPLAY) continue;
                    if ((d.getFlags() & Display.FLAG_PRIVATE) != 0) continue;
                    if (d.getState() == Display.STATE_OFF) continue;
                    return d.getDisplayId();
                }
            }
        } catch (Throwable ignored) {}

        // 3) จอ DeX แบบ private แอปมองไม่เห็น ถาม Shizuku จาก dumpsys
        String out = runShizukuShell("dumpsys activity activities | grep 'Display #'");
        if (out != null) {
            Matcher m = Pattern.compile("Display #(\\d+)").matcher(out);
            while (m.find()) {
                int id = Integer.parseInt(m.group(1));
                if (id > 0) return id;
            }
        }
        return -1;
    }

    // เกมนี้มี ActivityRecord อยู่บนจออื่นที่ไม่ใช่จอเป้าหมายหรือไม่
    private boolean hasTaskOnOtherDisplay(String dump, String pkg, int targetDisplay) {
        Pattern dispPat = Pattern.compile("Display #(\\d+)");
        int cur = -1;
        for (String line : dump.split("\n")) {
            Matcher dm = dispPat.matcher(line);
            if (dm.find()) { cur = Integer.parseInt(dm.group(1)); continue; }
            if (cur >= 0 && cur != targetDisplay && line.contains(" " + pkg + "/")) return true;
        }
        return false;
    }

    // สั่งเปิดเกมบนจอ displayId ที่กำหนด คืน true ถ้าสำเร็จ (เรียกจากเธรดพื้นหลัง)
    private boolean startGameOnDisplayViaShell(Intent intent, String pkg, int displayId) {
        // ถ้าเกมมี task ค้างอยู่คนละจอ (เช่นบนมือถือ) ต้องปิดก่อน ไม่งั้น am start จะแค่ดึง task เดิม
        String dump = runShizukuShell("dumpsys activity activities | grep -E 'Display #|ActivityRecord'");
        if (dump != null && hasTaskOnOtherDisplay(dump, pkg, displayId)) {
            Log.w("DEX", "game has old task on another display -> force-stop before launch");
            runShizukuShell("am force-stop " + pkg);
            try { Thread.sleep(500); } catch (InterruptedException ignored) {}
        }
        String cmd;
        ComponentName cn = intent.getComponent();
        if (cn != null) {
            cmd = "am start --display " + displayId + " --activity-no-animation -n "
                    + cn.getPackageName() + "/" + cn.getClassName();
        } else {
            cmd = "am start --display " + displayId
                    + " --activity-no-animation -a android.intent.action.MAIN"
                    + " -c android.intent.category.LAUNCHER -p " + pkg;
        }
        String out = runShizukuShell(cmd);
        Log.w("DEX", "launch game display=" + displayId + " -> " + out);
        if (out == null) return false;
        return !out.contains("Error") && !out.contains("Exception");
    }

    // [เพิ่มใหม่] สั่งสตาร์ท FloatingService (ไอคอนลอย + เมาส์) ต้องเรียกก่อนเกมเปิด
    // ตอนที่แอปเรายังอยู่หน้าจอ เพราะ Android 12+ ห้าม startForegroundService จากเบื้องหลัง
    // displayId: 0 = จอมือถือ, >0 = จอ DeX
    private void startOverlayService(String pkg, int displayId) {
        Intent s = new Intent(this, FloatingService.class);
        s.putExtra("GAME_PACKAGE", pkg);
        s.putExtra("GAME_DISPLAY", displayId);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(s);
            else startService(s);
        } catch (Exception e) {
            Log.e("DEX", "start FloatingService failed: " + e);
        }
    }

    // ถ้า DeX เปิดอยู่ จะสั่งเปิดเกมบนจอ DeX ตรงๆ ไม่เปิดบนมือถือ
    private void launchGame(String packageName) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                Intent permissionIntent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(permissionIntent);
                Toast.makeText(this, "⚠️ " + Lang.tr("Please enable the 'Display over other apps' permission before entering the game"), Toast.LENGTH_LONG).show();
                return;
            }

            if (!hasUsageStatsPermission()) {
                startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
                Toast.makeText(this, "⚠️ " + Lang.tr("Please enable 'Usage access' permission for the Blue Mouse Pro app"), Toast.LENGTH_LONG).show();
                return;
            }

            PackageManager pm = getPackageManager();
            final Intent intent = pm.getLaunchIntentForPackage(packageName);
            if (intent == null) {
                Toast.makeText(this, Lang.tr("Cannot launch this app"), Toast.LENGTH_SHORT).show();
                return;
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Toast.makeText(this, Lang.tr("Welcome to Blue Mouse Pro"), Toast.LENGTH_SHORT).show();

            final boolean dex = isDexModeActive();
            final int minePre = myDisplayId();

            new Thread(() -> {
                int displayId = -1;
                if (dex) displayId = detectExternalDisplayId();

                // [เพิ่มใหม่] สั่งสตาร์ท overlay ก่อนเกมเปิด (ตอนที่แอปเรายังอยู่หน้าจอ)
                // ส่ง display ที่เกมจะไปเปิด: DeX = id ของจอ DeX, ไม่ใช่ DeX = จอที่แอปอยู่ (0 = มือถือ)
                final int ovDisplay = displayId > 0 ? displayId : minePre;
                runOnUiThread(() -> startOverlayService(packageName, ovDisplay));
                try { Thread.sleep(150); } catch (InterruptedException ignored) {}

                boolean launched = false;
                if (displayId > 0) {
                    // วิธีที่ 1: สั่งผ่าน Shizuku ได้ทุกจอ รวมจอ DeX แบบ private
                    launched = startGameOnDisplayViaShell(intent, packageName, displayId);

                    // วิธีที่ 2: ถ้า Shizuku ใช้ไม่ได้ และเรามองเห็นจอนั้นอยู่ ให้ใช้ ActivityOptions
                    if (!launched && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        try {
                            DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
                            Display target = (dm != null) ? dm.getDisplay(displayId) : null;
                            if (target != null) {
                                ActivityOptions opts = ActivityOptions.makeBasic();
                                opts.setLaunchDisplayId(displayId);
                                startActivity(intent, opts.toBundle());
                                launched = true;
                            }
                        } catch (Throwable t) {
                            Log.w("DEX", "ActivityOptions launch failed: " + t);
                        }
                    }
                }

                final boolean ok = launched;
                runOnUiThread(() -> {
                    if (!ok) {
                        // ไม่ใช่ DeX หรือสั่งบนจอนอกไม่สำเร็จ: เปิดบนจอปัจจุบันตามปกติ
                        try {
                            startActivity(intent);
                        } catch (Exception e) {
                            Toast.makeText(MainActivity.this, Lang.tr("Cannot launch this app"), Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }).start();
        } catch (Exception e) {
            Toast.makeText(this, Lang.tr("Cannot launch this app"), Toast.LENGTH_SHORT).show();
        }
    }

    // ===================== คลาสช่วย (ถ้ามีไฟล์แยกอยู่แล้ว ให้ลบส่วนนี้ออก) =====================

    private static class AppInfo {
        final String name;
        final String packageName;
        final Drawable icon;

        AppInfo(String name, String packageName, Drawable icon) {
            this.name = name;
            this.packageName = packageName;
            this.icon = icon;
        }
    }

    private static class GameItem {
        final String name;
        final String packageName;

        GameItem(String name, String packageName) {
            this.name = name;
            this.packageName = packageName;
        }
    }

    private class AppGridAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return filteredApps.size();
        }

        @Override
        public Object getItem(int position) {
            return filteredApps.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout cell;
            ImageView iv;
            TextView tv;

            if (convertView instanceof LinearLayout) {
                cell = (LinearLayout) convertView;
                iv = (ImageView) cell.getChildAt(0);
                tv = (TextView) cell.getChildAt(1);
            } else {
                cell = new LinearLayout(MainActivity.this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setPadding(8, 8, 8, 8);

                iv = new ImageView(MainActivity.this);
                iv.setLayoutParams(new LinearLayout.LayoutParams(110, 110));
                cell.addView(iv);

                tv = new TextView(MainActivity.this);
                tv.setTextColor(Color.WHITE);
                tv.setTextSize(11f);
                tv.setGravity(Gravity.CENTER_HORIZONTAL);
                tv.setMaxLines(2);
                tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                tv.setPadding(0, 6, 0, 0);
                cell.addView(tv);
            }

            AppInfo app = filteredApps.get(position);
            iv.setImageDrawable(app.icon);
            tv.setText(app.name);
            return cell;
        }
    }
}