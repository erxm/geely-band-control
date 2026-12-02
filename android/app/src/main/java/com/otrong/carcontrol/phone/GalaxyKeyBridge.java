package com.otrong.carcontrol.phone;

import android.bluetooth.le.ScanResult;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;

/**
 * Minimal bridge to exported Geely/Galaxy digital-key components.
 * Passes freshly scanned vehicle ScanResult to MiuiService to wake the official BLE key link.
 */
final class GalaxyKeyBridge {
    private static final String DK_BG_SERVICE_CLASS = "com.geely.digitalkey.service.DigitalKeyBgService";
    private static final String MIUI_SERVICE_CLASS = "com.geely.digitalkey.service.MiuiService";
    private static final String ACTION_DK_START = "com.geely.digitalkey.service.ACTION_START";
    private static final String ACTION_MIUI_GALAXY = "com.geely.digitalkey.service.MiuiService.GALAXY";
    private static final String ACTION_MIUI_CONSUMER = "com.geely.digitalkey.service.MiuiService.GEELY";

    private static boolean bindRegistered;
    private static boolean connected;
    private static Context boundContext;
    private static final ServiceConnection KEEP_ALIVE = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder service) {
            synchronized (GalaxyKeyBridge.class) { connected = true; }
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            // System keeps the binding alive after onServiceDisconnected; keep bindRegistered so unbindKeepAlive releases it.
            synchronized (GalaxyKeyBridge.class) { connected = false; }
        }

        @Override public void onBindingDied(ComponentName name) {
            unbindKeepAlive(boundContext);
        }
    };

    private GalaxyKeyBridge() {}

    static synchronized void bindKeepAlive(Context context) {
        if (context == null || bindRegistered) return;
        Context appContext = context.getApplicationContext();
        String pkg = BrandConfig.GALAXY.packageName;
        try {
            Intent intent = new Intent(ACTION_DK_START);
            intent.setComponent(new ComponentName(pkg, DK_BG_SERVICE_CLASS));
            bindRegistered = appContext.bindService(intent, KEEP_ALIVE, Context.BIND_AUTO_CREATE);
            if (bindRegistered) boundContext = appContext;
        } catch (SecurityException | IllegalStateException | IllegalArgumentException ignored) {
            bindRegistered = false;
            connected = false;
            boundContext = null;
        }
    }

    static synchronized void unbindKeepAlive(Context context) {
        Context target = boundContext != null ? boundContext : (context == null ? null : context.getApplicationContext());
        boolean wasRegistered = bindRegistered;
        bindRegistered = false;
        connected = false;
        boundContext = null;
        if (target == null || !wasRegistered) return;
        try {
            target.unbindService(KEEP_ALIVE);
        } catch (IllegalArgumentException | IllegalStateException ignored) {
            // Already unbound by the system.
        }
    }

    static boolean wakeOfficialService(Context context, ScanResult scanResult) {
        if (context == null || scanResult == null) return false;
        bindKeepAlive(context);
        String pkg = BrandConfig.GALAXY.packageName;
        boolean started = startMiuiService(context, pkg, ACTION_MIUI_GALAXY, scanResult);
        if (!started) {
            started = startMiuiService(context, pkg, ACTION_MIUI_CONSUMER, scanResult);
        }
        return started;
    }

    private static boolean startMiuiService(Context context, String pkg, String action, ScanResult scanResult) {
        try {
            Intent intent = new Intent(action);
            intent.setComponent(new ComponentName(pkg, MIUI_SERVICE_CLASS));
            intent.putExtra("setCarId", "");
            intent.putExtra("ScanResult", scanResult);
            return context.startService(intent) != null;
        } catch (SecurityException | IllegalStateException | IllegalArgumentException unavailable) {
            return false;
        }
    }
}
