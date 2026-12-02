package com.otrong.carcontrol.phone;

import android.bluetooth.le.ScanResult;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;

/** Passes the Android scan result to the official app's MiuiService. */
final class MiuiKeyService {
    private MiuiKeyService() {}

    static boolean start(Context context, ComponentName component, String action, ScanResult scanResult) {
        Intent intent = new Intent(action).setComponent(component)
                .putExtra("setCarId", "")
                .putExtra("ScanResult", scanResult);
        try {
            return context.startService(intent) != null;
        } catch (SecurityException | IllegalStateException | IllegalArgumentException unavailable) {
            return false;
        }
    }
}
