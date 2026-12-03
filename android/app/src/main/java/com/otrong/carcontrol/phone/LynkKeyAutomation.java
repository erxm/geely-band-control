package com.otrong.carcontrol.phone;

import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.Objects;
import java.util.Set;

/** Owns the reviewed vehicle and the explicitly started monitoring session. */
final class LynkKeyAutomation {
    private static final String ADDRESS = "lynkKeyAddress";
    private static final String UNLOCK = "lynkKeyAutoUnlock";
    private static final String LOCK = "lynkKeyAutoLock";
    // Reuse the 0.5.29 top-card review so an upgrade does not require another widget binding.
    private static final String WIDGET_ID = "lynkKeyWidgetId";
    private static final String WIDGET_SIGNATURE = "lynkKeyWidgetSignature";
    private static final String CONFIRMED_ADDRESSES = "lynkKeyConfirmedAddresses";
    static final String RUN_ID = "lynkKeyRunId";

    record Run(long id, String address, boolean unlock, boolean lock) {
        boolean enabled(ControlDirection direction) {
            return direction == ControlDirection.UNLOCK ? unlock : direction == ControlDirection.LOCK && lock;
        }
    }

    record ReviewedWidget(int id, String signature) {}

    enum CardState {
        READY(""), UNAUTHORIZED("请在首页绑定顶部领克小组件并开启车控授权"),
        LOADING("等待顶部小组件加载车辆信息"), NEEDS_REVIEW("请核对本车与首页顶部小组件");
        final String hint;
        CardState(String hint) { this.hint = hint; }

        static CardState compare(ReviewedWidget top, int savedId, String savedSignature) {
            if (top.id() != savedId) return NEEDS_REVIEW;
            if (top.signature().isEmpty()) return LOADING;
            return top.signature().equals(savedSignature) ? READY : NEEDS_REVIEW;
        }
    }

    private final GarageApp app;
    private final SharedPreferences prefs;
    private GalaxyUnlockProfiles unlockProfiles;
    private Run run;
    private long nextId;
    private String status = "";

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

    boolean addressReviewed() {
        return LynkKeyLink.hasReviewedAddress(address(), prefs.getStringSet(CONFIRMED_ADDRESSES, Set.of()));
    }

    GalaxyUnlockProfiles unlockProfiles() {
        if (unlockProfiles == null) {
            unlockProfiles = new GalaxyUnlockProfiles(app.getSharedPreferences("lynkUnlockProfiles", Context.MODE_PRIVATE));
        }
        return unlockProfiles;
    }

    ReviewedWidget topCard() {
        if (app.brand != BrandConfig.LYNKCO || !app.isArmed()) return null;
        var card = app.widgets.primary();
        String signature = app.widgets.keyCardSignature(app.widgets.providerIdentity());
        return signature.isEmpty() ? null : new ReviewedWidget(card.id, signature);
    }

    CardState cardState() {
        if (app.brand != BrandConfig.LYNKCO || !app.isArmed()) return CardState.UNAUTHORIZED;
        var card = app.widgets.primary();
        var top = new ReviewedWidget(card.id, app.widgets.keyCardSignature(app.widgets.providerIdentity()));
        return CardState.compare(top, prefs.getInt(WIDGET_ID, -1), prefs.getString(WIDGET_SIGNATURE, ""));
    }

    boolean matchesWidget() { return cardState() == CardState.READY; }

    void revokeWidget() {
        prefs.edit().remove(WIDGET_ID).remove(WIDGET_SIGNATURE).apply();
        stop("顶部小组件或授权已变化，请重新核对本车");
    }

    boolean bind(String previous, String candidate, ReviewedWidget reviewed, boolean keepSettings) {
        if (app.brand != BrandConfig.LYNKCO || run != null || !app.phoneVisible()
                || !previous.equals(address()) || !BluetoothAdapter.checkBluetoothAddress(candidate)
                || !Objects.equals(reviewed, topCard())) return false;
        SharedPreferences.Editor editor = prefs.edit().putString(ADDRESS, candidate)
                .putStringSet(CONFIRMED_ADDRESSES, Set.of(candidate));
        if (reviewed == null) editor.remove(WIDGET_ID).remove(WIDGET_SIGNATURE);
        else editor.putInt(WIDGET_ID, reviewed.id()).putString(WIDGET_SIGNATURE, reviewed.signature());
        if (!keepSettings) editor.remove(UNLOCK).remove(LOCK);
        editor.apply();
        status = reviewed == null ? "已识别本车，请在首页授权顶部小组件后核对本车" : "已核对本车和顶部小组件";
        app.changed();
        return true;
    }

    void configure(boolean unlock, boolean lock) {
        if (run != null || address().isEmpty()) return;
        prefs.edit().putBoolean(UNLOCK, unlock).putBoolean(LOCK, lock).apply();
        app.changed();
    }

    String start() {
        if (!supported() || !app.phoneVisible() || app.brand != BrandConfig.LYNKCO) return "请在领克蓝牙钥匙页开启监测";
        if (!BluetoothAdapter.checkBluetoothAddress(address()) || !addressReviewed()) return "请先完成本车识别";
        if (!unlock() && !lock()) return "请先开启至少一项自动动作";
        CardState card = cardState();
        if (card != CardState.READY) return card.hint;
        if (!BleCarTransport.bondedLe(app, address())) return "请先核对附近设备权限和已配对的本车设备";
        if (run != null) return "";
        Run selected = new Run(++nextId, address(), unlock(), lock());
        run = selected;
        status = "正在启动息屏监测";
        try {
            app.startForegroundService(new Intent(app, LynkKeyService.class).putExtra(RUN_ID, selected.id()));
            app.updateWidgetListening();
            app.changed();
            return "";
        } catch (IllegalStateException | SecurityException unavailable) {
            finished(selected, "系统未能启动领克钥匙监测");
            return status;
        }
    }

    void stop() { stop("领克钥匙监测已停止"); }

    private void stop(String reason) {
        if (run == null) return;
        finished(run, reason);
        app.stopService(new Intent(app, LynkKeyService.class));
    }

    boolean current(Run selected) { return selected != null && selected == run && app.brand == BrandConfig.LYNKCO; }

    void report(Run selected, String message) {
        if (!current(selected) || status.equals(message)) return;
        status = message;
        app.changed();
    }

    void finished(Run selected, String message) {
        if (selected == null || run != selected) return;
        run = null;
        status = message;
        app.updateWidgetListening();
        app.changed();
    }
}
