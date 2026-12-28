package com.mynovo.mynovo1;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

import java.io.FileInputStream;
import java.io.InputStream;
import java.security.MessageDigest;

public class SignatureVerifier {

    // SHA-256 ของคีย์ release (mynovo-keys/release.jks, alias "mynovo")
    private static final String EXPECTED_SHA256 =
            "3AF9B3C504C8EBBA6CB6DD0BA22D1D79C1B5AC2ACF0D4F62623182F210A73BDF";

    // ===== [เพิ่ม] checksum ของ classes.dex ตัวเอง ตั้งไว้เป็น "" ก่อน ยังไม่ได้ใส่ค่าจริง =====
    // วิธีหาเลขจริงหลัง build release: ดู Log ที่ขึ้น "DEX_SHA256=..." ตอนเปิดแอป build debug
    // ของ release APK แล้วก๊อปมาใส่ตรงนี้ จากนั้น build release อีกครั้งเพื่อให้ค่านี้ฝังไปด้วย
    private static final String EXPECTED_DEX_SHA256 = "";

    public static boolean isSignatureValid(Context ctx) {
        try {
            PackageInfo info = ctx.getPackageManager().getPackageInfo(
                    ctx.getPackageName(), PackageManager.GET_SIGNATURES);
            for (Signature sig : info.signatures) {
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                byte[] digest = md.digest(sig.toByteArray());
                StringBuilder sb = new StringBuilder();
                for (byte b : digest) sb.append(String.format("%02X", b));
                if (sb.toString().equals(EXPECTED_SHA256)) {
                    return true;
                }
            }
        } catch (Exception e) {
            // ตรวจไม่ได้ ถือว่าไม่ผ่าน
        }
        return false;
    }

    // ===== [เพิ่ม] เช็ก checksum ของ classes.dex ใน APK ตัวเอง =====
    // ถ้ามีคนลบ/แก้โค้ดเช็กลายเซ็นใน .dex ค่า hash จะเปลี่ยน จึงจับได้แม้ลายเซ็น APK จะยังผ่านอยู่
    // (กรณี resign ใหม่ด้วยคีย์ตัวเอง) ถ้า EXPECTED_DEX_SHA256 ยังว่าง จะข้ามการเช็กนี้ (ยังไม่ได้ตั้งค่า)
    public static boolean isDexValid(Context ctx) {
        if (EXPECTED_DEX_SHA256.isEmpty()) return true; // ยังไม่ได้ตั้งค่า เลยยังไม่บังคับ
        try {
            ApplicationInfo ai = ctx.getApplicationInfo();
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(ai.sourceDir)) {
                java.util.zip.ZipEntry entry = zf.getEntry("classes.dex");
                if (entry == null) return false; // ไม่พบ dex หลัก ถือว่าผิดปกติ
                try (InputStream in = zf.getInputStream(entry)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
                }
            }
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02X", b));
            String actual = sb.toString();
            android.util.Log.d("DEX_CHECK", "DEX_SHA256=" + actual); // ไว้ก๊อปค่ามาใส่ EXPECTED_DEX_SHA256
            return actual.equals(EXPECTED_DEX_SHA256);
        } catch (Exception e) {
            return false;
        }
    }

    // ===== [เพิ่ม] รวมสองเช็กไว้เรียกจุดเดียว ใช้เรียกซ้ำได้หลายจุดในแอป =====
    public static boolean isAppIntact(Context ctx) {
        return isSignatureValid(ctx) && isDexValid(ctx);
    }
}
