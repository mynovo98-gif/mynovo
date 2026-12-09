// วิธีใส่: ลบ loadVipView() เดิมทั้งก้อน แล้ววางไฟล์นี้แทนตรงที่เดิม
// + ใน onDestroy() เพิ่มบรรทัด  stopVipCountdown();

    // ---------- ตัวช่วย (เพิ่มใหม่) ----------
    private final Handler vipHandler = new Handler(Looper.getMainLooper());
    private Runnable vipTicker;

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // กล่องเปล่า สีโทนเดียวกับแอป
    private View makeVipBox(float weight, int heightDp) {
        View box = new View(this);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(Color.parseColor("#1E2230"));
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
                    tv.setTextColor(Color.parseColor("#FF5555"));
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
        tvTitle.setText("👑 VIP");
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
        tvCountdown.setTextColor(Color.parseColor("#8BE9FD"));
        tvCountdown.setGravity(Gravity.CENTER);
        tvCountdown.setPadding(0, 0, 0, 16);
        tvCountdown.setVisibility(View.GONE);
        layout.addView(tvCountdown);

        FirebaseUser user = null;
        try { user = FirebaseAuth.getInstance().getCurrentUser(); } catch (Exception ignored) {}

        if (user == null) {
            tvStatus.setText("กรุณาเข้าสู่ระบบก่อนใช้งาน VIP");
            tvStatus.setTextColor(Color.parseColor("#FF5555"));
            layout.addView(makeAccountButton("ไปหน้าเข้าสู่ระบบ", "#BD93F9", v -> loadAccountView()));
        } else {
            final FirebaseUser fUser = user;
            tvStatus.setText("กำลังตรวจสอบสถานะ...");
            tvStatus.setTextColor(Color.WHITE);

            try {
                com.google.firebase.firestore.FirebaseFirestore.getInstance()
                        .collection("vip").document(user.getUid()).get()
                        .addOnCompleteListener(task -> {
                            if (isFinishing()) return;
                            boolean vip = false;
                            java.util.Date exp = null;
                            if (task.isSuccessful() && task.getResult() != null
                                    && task.getResult().getTimestamp("expiresAt") != null) {
                                exp = task.getResult().getTimestamp("expiresAt").toDate();
                                vip = exp.after(new java.util.Date());
                            }
                            if (vip) {
                                tvStatus.setText("✅ VIP ใช้งานได้ถึง " + exp);
                                tvStatus.setTextColor(Color.parseColor("#50FA7B"));
                                tvCountdown.setVisibility(View.VISIBLE);
                                startVipCountdown(tvCountdown, exp);
                            } else {
                                tvStatus.setText("ยังไม่ได้เป็น VIP หรือหมดอายุแล้ว");
                                tvStatus.setTextColor(Color.parseColor("#FF5555"));
                            }
                        });
            } catch (Exception e) {
                tvStatus.setText("ตรวจสอบสถานะไม่สำเร็จ");
                tvStatus.setTextColor(Color.parseColor("#FF5555"));
            }

            // ===== ช่องกรอกโค้ด VIP (เดิม) =====
            TextView tvCodeLabel = new TextView(this);
            tvCodeLabel.setText("กรอกโค้ด VIP");
            tvCodeLabel.setTextColor(Color.parseColor("#8BE9FD"));
            tvCodeLabel.setTextSize(14f);
            tvCodeLabel.setTypeface(null, android.graphics.Typeface.BOLD);
            tvCodeLabel.setGravity(Gravity.CENTER);
            layout.addView(tvCodeLabel);

            final EditText etCode = makeAccountInput("เช่น VIP-ABC123", false);
            etCode.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            layout.addView(etCode);

            final View btnRedeem = makeAccountButton("ใช้โค้ด", "#50FA7B", null);
            ((TextView) btnRedeem).setTextColor(Color.parseColor("#0F111A"));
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
