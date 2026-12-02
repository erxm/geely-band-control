package com.otrong.carcontrol.phone;

import android.bluetooth.BluetoothAdapter;
import android.content.Intent;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.HashSet;
import java.util.Set;

/** Stores the selected vehicle and controls today's user-started monitoring session. */
final class LynkKeyAutomation {
    private static final String ADDRESS = "lynkKeyAddress";
    private static final String UNLOCK = "lynkKeyAutoUnlock";
    private static final String LOCK = "lynkKeyAutoLock";
    private static final String WAKE = "lynkKeyWakeOfficial";
    private static final String WIDGET_ID = "lynkKeyWidgetId";
    private static final String WIDGET_SIGNATURE = "lynkKeyWidgetSignature";
    private static final String CONFIRMED_ADDRESSES = "lynkKeyConfirmedAddresses";
    private static final String DEVICE_NAME = "lynkKeyDeviceName";
    static final String RUN_ID = "lynkKeyRunId";

    record Run(long id, String address, boolean unlock, boolean lock) {
        boolean enabled(ControlDirection direction) {
            return direction == ControlDirection.UNLOCK ? unlock : direction == ControlDirection.LOCK && lock;
        }
    }

    record ReviewedWidget(int id, String signature) {}

    private final GarageApp app;
    private final SharedPreferences prefs;
    private GalaxyUnlockProfiles unlockProfiles;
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
    String savedDeviceName() { return prefs.getString(DEVICE_NAME, ""); }
    boolean unlock() { return prefs.getBoolean(UNLOCK, false); }
    boolean lock() { return prefs.getBoolean(LOCK, false); }
    boolean allowsOfficialWake() { return prefs.getBoolean(WAKE, false); }
    boolean hasWidget() { return prefs.contains(WIDGET_ID); }
    String status() { return status; }

    GalaxyUnlockProfiles unlockProfiles() {
        if (unlockProfiles == null) {
            unlockProfiles = new GalaxyUnlockProfiles(app.getSharedPreferences("lynkUnlockProfiles", Context.MODE_PRIVATE));
        }
        return unlockProfiles;
    }

    void setAllowsOfficialWake(boolean allowed) {
        if (address().isEmpty() || allowsOfficialWake() == allowed) return;
        prefs.edit().putBoolean(WAKE, allowed).apply();
        app.changed();
    }

    void profilesChanged() {
        if (service != null) service.noticeChanged();
        app.changed();
    }

    boolean bindWidget(ReviewedWidget reviewed) {
        if (run != null || address().isEmpty() || !widgetStillMatches(reviewed)) return false;
        saveWidget(prefs.edit(), reviewed).apply();
        app.changed();
        return true;
    }

    ReviewedWidget reviewWidget() {
        if (app.brand != BrandConfig.LYNKCO || !app.isArmed()) return null;
        var card = app.widgets.primary();
        String signature = app.widgets.keyCardSignature(app.widgets.providerIdentity());
        return signature.isEmpty() ? null : new ReviewedWidget(card.id, signature);
    }

    private boolean widgetStillMatches(ReviewedWidget reviewed) { return reviewed != null && reviewed.equals(reviewWidget()); }

    private SharedPreferences.Editor saveWidget(SharedPreferences.Editor editor, ReviewedWidget reviewed) {
        return reviewed == null ? editor.remove(WIDGET_ID).remove(WIDGET_SIGNATURE)
                : editor.putInt(WIDGET_ID, reviewed.id()).putString(WIDGET_SIGNATURE, reviewed.signature());
    }

    boolean matchesWidget() {
        if (app.brand != BrandConfig.LYNKCO || !hasWidget() || !app.isArmed()) return false;
        var card = app.widgets.primary();
        String signature = prefs.getString(WIDGET_SIGNATURE, "");
        return card.id == prefs.getInt(WIDGET_ID, -1) && !signature.isEmpty()
                && signature.equals(app.widgets.keyCardSignature(app.widgets.providerIdentity()));
    }

    void clearWidget() {
        prefs.edit().remove(WIDGET_ID).remove(WIDGET_SIGNATURE).apply();
    }

    boolean bind(String previous, String candidate, ReviewedWidget reviewed, boolean keepSettings, Set<String> connected) {
        if (!BluetoothAdapter.checkBluetoothAddress(candidate) || app.brand != BrandConfig.LYNKCO || run != null
                || !app.phoneVisible() || !previous.equals(address()) || !connected.contains(candidate)
                || (reviewed != null && !widgetStillMatches(reviewed))) return false;
        boolean sameAddress = previous.equals(candidate);
        if (keepSettings && !sameAddress && (!matchesWidget() || reviewed == null || connected.contains(previous))) return false;
        SharedPreferences.Editor editor = prefs.edit().putString(ADDRESS, candidate);
        String deviceName = BleCarTransport.bondedLeName(app, candidate);
        if (!sameAddress || savedDeviceName().isEmpty()) editor.putString(DEVICE_NAME, deviceName);
        if (keepSettings) {
            var confirmed = new HashSet<>(confirmedAddresses(previous));
            confirmed.add(candidate);
            editor.putStringSet(CONFIRMED_ADDRESSES, confirmed);
            if (reviewed != null) saveWidget(editor, reviewed);
        } else {
            saveWidget(editor.remove(UNLOCK).remove(LOCK).remove(WAKE)
                    .putStringSet(CONFIRMED_ADDRESSES, Set.of(candidate)), reviewed);
        }
        editor.apply();
        status = keepSettings ? "已核对本车，保留原有自动动作与解锁方案" : "已绑定本车，请选择自动动作";
        if (reviewed != null) status += " · 已关联备用小组件";
        app.changed();
        return true;
    }

    Set<String> confirmedAddresses(String active) {
        return prefs.getStringSet(CONFIRMED_ADDRESSES, Set.of(active));
    }

    void rememberBoundName(Run selected) {
        if (!current(selected) || !savedDeviceName().isEmpty()) return;
        String name = BleCarTransport.bondedLeName(app, selected.address());
        if (!name.isEmpty()) prefs.edit().putString(DEVICE_NAME, name).apply();
    }

    Run restoreAddress(Run selected, String candidate) {
        if (!current(selected) || !confirmedAddresses(selected.address()).contains(candidate) || !matchesWidget()) return null;
        return activateAddress(selected, candidate, prefs.edit());
    }

    Run recoverNamedAddress(Run selected, String candidate) {
        if (!current(selected) || !BluetoothAdapter.checkBluetoothAddress(candidate) || !matchesWidget()
                || !app.lynkKeyNotifications.identifies(candidate, System.currentTimeMillis())) return null;
        var confirmed = new HashSet<>(confirmedAddresses(selected.address()));
        confirmed.add(candidate);
        return activateAddress(selected, candidate, prefs.edit().putStringSet(CONFIRMED_ADDRESSES, confirmed));
    }

    private Run activateAddress(Run selected, String candidate, SharedPreferences.Editor editor) {
        editor.putString(ADDRESS, candidate).apply();
        run = new Run(selected.id(), candidate, selected.unlock(), selected.lock());
        return run;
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
        if (!MiHomeNotificationListener.hasAccess(app) && !matchesWidget()) {
            return "请先授予通知使用权或关联本车的备用小组件";
        }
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
