package com.mynovo.mynovo1;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;

/**
 * Transparent activity that shows the system "start recording / casting" dialog and hands the result
 * to FloatingService. Register it in the manifest with a translucent theme (see INTEGRATION.md).
 */
public class CaptureConsentActivity extends Activity {
    private static final int REQ = 7001;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        // [SOUND] recording sound needs RECORD_AUDIO: ask first if it is not granted yet
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, REQ);
        } else {
            askCapture();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        askCapture(); // allowed or not, continue (without permission the video has no sound)
    }

    private void askCapture() {
        try {
            MediaProjectionManager m = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            startActivityForResult(m.createScreenCaptureIntent(), REQ);
        } catch (Throwable t) {
            deliver(RESULT_CANCELED, null);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        deliver(resultCode, data);
    }

    private void deliver(int resultCode, Intent data) {
        FloatingService s = FloatingService.instance;
        if (s != null) s.onCaptureResult(resultCode, data);
        finish();
        overridePendingTransition(0, 0);
    }
}