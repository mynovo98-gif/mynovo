package com.mynovo.mynovo1;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import java.security.MessageDigest;

public class SignatureVerifier {

    // SHA-256 ของคีย์ release (mynovo-keys/release.jks, alias "mynovo")
    private static final String EXPECTED_SHA256 =
            "3AF9B3C504C8EBBA6CB6DD0BA22D1D79C1B5AC2ACF0D4F62623182F210A73BDF";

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
}
