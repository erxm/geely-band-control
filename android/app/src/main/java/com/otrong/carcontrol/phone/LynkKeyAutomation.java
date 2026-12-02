package com.otrong.carcontrol.phone;

import android.bluetooth.BluetoothAdapter;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

/** Stores the selected vehicle and controls today's user-started monitoring session. */
final class LynkKeyAutomation {
    private static final String ADDRESS = "lynkKeyAddress";
    private static final String UNLOCK = "lynkKeyAutoUnlock";
    private static final String LOCK = "lynkKeyAutoLock";
    static final String RUN_ID = "lynkKeyRunId";

    record Run(long id, String address, boolean unlock, boolean lock) {
        boolean enabled(ControlDirection direction) {
            return direction == ControlDirection.UNLOCK ? unlock : direction == ControlDirection.LOCK && lock;
        }
    }

    private final GarageApp app;
    private final SharedPreferences prefs;
    private Run run;
    private long nextId;
    private String status = "";
    private LynkKeyService service;

    LynkKeyAutomation(GarageApp app, SharedPreferences prefs) {
        this.app = app;
        this.prefs = prefs;
    }

    boolean supported() { return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && GalaxyKeyScan.supported(app); }
    Run run() { return run; }
    String address() { return prefs.getString(ADDRESS, ""); }
    boolean unlock() { return prefs.getBoolean(UNLOCK, false); }
    boolean lock() { return prefs.getBoolean(LOCK, false); }
    String status() { return status; }

    void bind(String address) {
        if (!BluetoothAdapter.checkBluetoothAddress(address) || app.brand != BrandConfig.LYNKCO || run != null) return;
        prefs.edit().putString(ADDRESS, address).remove(UNLOCK).remove(LOCK).apply();
        status = "已绑定本车，请选择自动动作";
        app.changed();
    }

    void configure(boolean unlock, boolean lock) {
        if (run != null || address().isEmpty()) return;
        prefs.edit().putBoolean(UNLOCK, unlock).putBoolean(LOCK, lock).apply();
        app.changed();
    }

    String start() {
        if (!supported() || !app.phoneVisible() || app.brand != BrandConfig.LYNKCO) return "请在领克蓝牙钥匙页开启监测";
        if (!BluetoothAdapter.checkBluetoothAddress(address())) return "请先完成本车识别";
        if (!unlock() && !lock()) return "请先开启至少一项自动动作";
        if (!MiHomeNotificationListener.hasAccess(app)) return "请先授予通知使用权";
        if (run != null) return "";
        Run selected = new Run(++nextId, address(), unlock(), lock());
        run = selected;
        status = "正在启动息屏监测";
        try {
            app.startForegroundService(new Intent(app, LynkKeyService.class).putExtra(RUN_ID, selected.id()));
            app.syncNotificationListener();
            app.changed();
            return "";
        } catch (IllegalStateException | SecurityException unavailable) {
            finished(selected, "系统未能启动领克钥匙监测");
            return status;
        }
    }

    void stop() {
        if (run == null) return;
        finished(run, "领克钥匙监测已停止");
        app.stopService(new Intent(app, LynkKeyService.class));
    }

    boolean current(Run selected) { return selected != null && selected == run && app.brand == BrandConfig.LYNKCO; }

    void attach(Run selected, LynkKeyService service) {
        if (current(selected)) this.service = service;
    }

    void noticeChanged() { if (service != null) service.noticeChanged(); }
    void manualAction() { if (service != null) service.manualAction(); }

    void report(Run selected, String message) {
        if (!current(selected) || status.equals(message)) return;
        status = message;
        app.changed();
    }

    void finished(Run selected, String message) {
        if (selected == null || run != selected) return;
        run = null;
        service = null;
        status = message;
        app.syncNotificationListener();
        app.changed();
    }
}
