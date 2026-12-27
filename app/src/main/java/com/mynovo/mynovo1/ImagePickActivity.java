package com.mynovo.mynovo1;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** เปิดตัวเลือกรูปของระบบ แล้วก๊อปรูปมาเก็บในแอป เพื่อแสดงบนจอ */
public class ImagePickActivity extends Activity {

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) return; // ตัวเลือกรูปเปิดอยู่แล้ว
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            startActivityForResult(i, 1);
        } catch (Exception e) {
            Toast.makeText(this, "เปิดตัวเลือกรูปไม่ได้", Toast.LENGTH_LONG).show();
            finish();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result == RESULT_OK && data != null && data.getData() != null) save(data.getData());
        finish();
    }

    private void save(Uri uri) {
        File file = new File(getFilesDir(), "screen_image");
        try (InputStream in = getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(file)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } catch (Exception e) {
            Toast.makeText(this, "อ่านรูปไม่ได้", Toast.LENGTH_LONG).show();
            return;
        }
        getSharedPreferences("MynovoCore", MODE_PRIVATE).edit()
                .putString("screen_image", file.getAbsolutePath()).apply();
    }

    @Override
    protected void onDestroy() {
        if (isFinishing()) {
            FloatingService.pickerOpen = false;
            FloatingService service = FloatingService.instance;
            if (service != null) service.onImagePicked();
        }
        super.onDestroy();
    }
}