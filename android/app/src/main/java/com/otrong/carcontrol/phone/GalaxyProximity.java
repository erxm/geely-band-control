package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.ArrayList;
import java.util.List;

/** Owner-selected card and paired device for the single-car trial, with no automatic restarts. */
final class GalaxyProximity {
    private static final String CARD = "galaxyProximity.card";
    private static final String SIGNATURE = "galaxyProximity.signature";
    private static final String DEVICE = "galaxyProximity.device";
    private static final String UNLOCK = "galaxyProximity.unlock";
    private static final String LOCK = "galaxyProximity.lock";
    private static long nextSession;

    record Binding(int cardId, String cardSignature, String address) {}
    record PairedKey(String address, String label) {}

    private final GarageApp app;
    private final SharedPreferences prefs;
    private GalaxyUnlockProfiles unlockProfiles;
    private Binding binding;
    private long session;
    private long revision;
    private String status = "监测未启动";

    GalaxyProximity(GarageApp app, SharedPreferences prefs) {
        this.app = app;
        this.prefs = prefs;
        int cardId = prefs.getInt(CARD, -1);
        String signature = prefs.getString(SIGNATURE, "");
        String address = prefs.getString(DEVICE, "");
        if (cardId >= 0 && !signature.isEmpty() && BluetoothAdapter.checkBluetoothAddress(address)) {
            binding = new Binding(cardId, signature, address);
        }
    }

    static boolean supported() { return Build.VERSION.SDK_INT >= 31; }

    Binding binding() { return binding; }
    boolean running() { return session != 0; }
    boolean current(long id) { return id != 0 && session == id; }
    long revision() { return revision; }
    String status() { return status; }

    GalaxyUnlockProfiles unlockProfiles() {
        if (unlockProfiles == null) unlockProfiles = new GalaxyUnlockProfiles(prefs);
        return unlockProfiles;
    }

    boolean enabled(ControlDirection direction) {
        return binding != null && switch (direction) {
            case UNLOCK -> prefs.getBoolean(UNLOCK, false);
            case LOCK -> prefs.getBoolean(LOCK, false);
            default -> false;
        };
    }

    boolean hasEnabledAction() { return enabled(ControlDirection.UNLOCK) || enabled(ControlDirection.LOCK); }

    void setEnabled(ControlDirection direction, boolean value) {
        if (binding == null || (direction != ControlDirection.LOCK && direction != ControlDirection.UNLOCK)
                || enabled(direction) == value) return;
        prefs.edit().putBoolean(direction == ControlDirection.LOCK ? LOCK : UNLOCK, value).apply();
        revision++;
        if (!hasEnabledAction()) stop();
        app.changed();
    }

    void onOtherLockAction() { revision++; }

    String bind(PairedKey key, int reviewedCardId, String reviewedSignature) {
        if (!app.phoneVisible() || app.brand != BrandConfig.GALAXY || !app.isArmed()) {
            return "请在手机确认目标车辆并开启允许车控";
        }
        GalaxyWidgets.Card card = app.widgets.primary();
        String signature = app.widgets.galaxyKeyCardSignature();
        if (card == null || signature.isEmpty()) return "请刷新能显示车辆图的银河官方卡片";
        if (card.id != reviewedCardId || !signature.equals(reviewedSignature)) return "车辆卡片已变化，请重新核对绑定";
        if (!hasConnectedKey(key.address())) return "系统已配对钥匙已断开，请在银河 App 重新核对";
        stop();
        binding = new Binding(card.id, signature, key.address());
        prefs.edit().putInt(CARD, card.id).putString(SIGNATURE, signature).putString(DEVICE, key.address())
                .putBoolean(UNLOCK, false).putBoolean(LOCK, false).apply();
        revision++;
        app.note("银河自动车锁已绑定", "本地单车小组件与系统已配对钥匙已关联", false);
        return "绑定完成，选择要试用的自动动作";
    }

    boolean matchesAuthorizedCard(Binding selected) {
        return selected != null && selected.equals(binding) && app.brand == BrandConfig.GALAXY && app.isArmed()
                && app.widgets.primary().id == selected.cardId();
    }

    boolean matchesCardSignature(Binding selected) {
        return matchesAuthorizedCard(selected) && selected.cardSignature().equals(app.widgets.galaxyKeyCardSignature());
    }

    String start(Activity activity) {
        if (!supported()) return "后台自动试用需要 Android 12 或更新版本";
        if (running()) return "监测已启动";
        if (!hasEnabledAction()) return "请先开启要试用的自动动作";
        if (!matchesCardSignature(binding)) return "请核对当前银河卡片、允许车控与车辆绑定";
        if (GalaxyKeyScan.missingPermissions(activity).length != 0) return "请先授予附近设备权限";
        session = ++nextSession;
        try {
            activity.startForegroundService(new Intent(activity, GalaxyProximityService.class)
                    .putExtra(GalaxyProximityService.SESSION, session));
            status = "正在启动监测";
            app.galaxyProximityChanged();
            return status;
        } catch (RuntimeException unavailable) {
            ended(session, "系统未能启动银河蓝牙监测");
            return status;
        }
    }

    void stop() {
        if (!running()) return;
        ended(session, "监测已停止");
        app.stopService(new Intent(app, GalaxyProximityService.class));
    }

    void revoke() {
        stop();
        if (binding == null) return;
        binding = null;
        revision++;
        revokeSavedBinding(prefs);
    }

    static void revokeSavedBinding(SharedPreferences prefs) {
        if (!prefs.contains(CARD)) return;
        prefs.edit().remove(CARD).remove(SIGNATURE).remove(DEVICE).remove(UNLOCK).remove(LOCK).apply();
    }

    void ended(long id, String reason) {
        if (!current(id)) return;
        session = 0;
        status = reason;
        app.galaxyProximityChanged();
    }

    void showStatus(long id, String value) {
        if (current(id) && !status.equals(value)) {
            status = value;
            app.changed();
        }
    }

    @SuppressLint("MissingPermission")
    List<PairedKey> connectedKeys() {
        List<PairedKey> result = new ArrayList<>();
        if (!supported() || GalaxyKeyScan.missingPermissions(app).length != 0) return result;
        BluetoothManager manager = app.getSystemService(BluetoothManager.class);
        if (manager == null) return result;
        try {
            for (BluetoothDevice device : manager.getConnectedDevices(BluetoothProfile.GATT)) {
                if (device.getBondState() != BluetoothDevice.BOND_BONDED) continue;
                String address = device.getAddress();
                if (!BluetoothAdapter.checkBluetoothAddress(address)) continue;
                String name = device.getName();
                String label = name == null || name.trim().isEmpty() ? "未命名的已配对设备" : name;
                result.add(new PairedKey(address, label + " · 尾号 " + address.substring(address.length() - 5)));
            }
        } catch (SecurityException | IllegalStateException unavailable) {
            result.clear();
        }
        return result;
    }

    boolean hasConnectedKey(String address) {
        return connectedKeys().stream().anyMatch(key -> key.address().equals(address));
    }
}
