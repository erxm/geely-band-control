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

/** Owner-confirmed card and vehicle address for the single-car trial, with no automatic restarts. */
final class GalaxyProximity {
    private static final String CARD = "galaxyProximity.card";
    private static final String SIGNATURE = "galaxyProximity.signature";
    private static final String DEVICE = "galaxyProximity.device";
    private static final String DEVICE_NAME = "galaxyProximity.deviceName";
    private static final String UNLOCK = "galaxyProximity.unlock";
    private static final String LOCK = "galaxyProximity.lock";
    private static final String PREFER_NOTIFICATION = "galaxyProximity.preferNotification";
    private static long nextSession;

    record Binding(int cardId, String cardSignature, String address) {}

    enum ScanState {
        STOPPED("未扫描"), STARTING("扫描启动中"), PAUSED("扫描已暂停"),
        BALANCED("平衡扫描"), FAST("快速扫描");

        final String label;

        ScanState(String label) { this.label = label; }
    }

    enum KeyConnectionState {
        READY(""),
        PERMISSION_REQUIRED("请授予附近设备权限后重新检测。"),
        BLUETOOTH_OFF("手机蓝牙已关闭。开启后重新检测。"),
        UNAVAILABLE("暂时无法读取 Android 蓝牙连接。请重新检测。"),
        NO_GATT_CONNECTION("Android 暂未报告已连接的蓝牙设备。如果银河已显示钥匙连接，请重新检测。"),
        NO_RECOGNIZED_VEHICLE("Android 有蓝牙连接，但暂未识别到吉利车机。请核对目标车钥匙连接后重新检测。"),
        MULTIPLE_VEHICLES("检测到多台吉利车机，请仅连接目标车钥匙后重新检测。"),
        NO_USABLE_ADDRESS("Android 有蓝牙连接，但未提供可用的设备地址。请重新检测。");

        final String detail;

        KeyConnectionState(String detail) { this.detail = detail; }

        boolean canOpenGalaxy() {
            return this == NO_GATT_CONNECTION || this == NO_RECOGNIZED_VEHICLE || this == NO_USABLE_ADDRESS;
        }
    }

    record KeyCandidate(KeyConnectionState state, GalaxyKeyPeer peer) {
        KeyCandidate(KeyConnectionState state) { this(state, null); }
    }

    private record KeyConnections(KeyConnectionState state, List<GalaxyKeyPeer> peers) {
        KeyConnections(KeyConnectionState state) { this(state, List.of()); }
    }

    private final GarageApp app;
    private final SharedPreferences prefs;
    private final CarTransport transport = new BleCarTransport();
    private GalaxyUnlockProfiles unlockProfiles;
    private Binding binding;
    private long session;
    private long revision;
    private String status = "";
    private ScanState scanState = ScanState.STOPPED;
    private String matchingProfile = "";
    private Runnable monitoringObserver;
    private String monitoringDetails = "";
    private List<CarProximityEngine.TransitionEntry> recentTransitions = List.of();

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
    String savedKeyLabel() {
        String address = binding.address();
        String name = prefs.getString(DEVICE_NAME, "");
        return (name.isEmpty() ? "车机" : name + " ·") + " 尾号 " + address.substring(address.length() - 5);
    }

    boolean running() { return session != 0; }
    long sessionId() { return session; }
    boolean current(long id) { return id != 0 && session == id; }
    long revision() { return revision; }
    String status() { return status; }
    ScanState scanState() { return scanState; }
    String monitoringSummary() {
        String text = status;
        if (!matchingProfile.isEmpty()) text += "\n当前匹配方案 · " + matchingProfile;
        if (!monitoringDetails.isEmpty()) text += "\n" + monitoringDetails;
        return text;
    }
    List<CarProximityEngine.TransitionEntry> recentTransitions() { return recentTransitions; }

    void updateTransitions(long id, List<CarProximityEngine.TransitionEntry> transitions) {
        if (current(id)) recentTransitions = transitions;
    }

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

    boolean prefersNotification() { return prefs.getBoolean(PREFER_NOTIFICATION, false); }

    void setPrefersNotification(boolean preferred) {
        if (prefersNotification() == preferred) return;
        prefs.edit().putBoolean(PREFER_NOTIFICATION, preferred).apply();
        revision++;
        recheckMonitoring();
        app.galaxyProximityChanged();
    }

    boolean hasUniqueConnectedVehicle(Binding selected) {
        if (!matchesAuthorizedCard(selected)) return false;
        GalaxyKeyPeer peer = findKeyCandidate().peer();
        return peer != null && selected.address().equals(peer.address());
    }

    void setEnabled(ControlDirection direction, boolean value) {
        if (binding == null || (direction != ControlDirection.LOCK && direction != ControlDirection.UNLOCK)
                || enabled(direction) == value) return;
        prefs.edit().putBoolean(direction == ControlDirection.LOCK ? LOCK : UNLOCK, value).apply();
        revision++;
        if (!hasEnabledAction()) stop();
        else recheckMonitoring();
        app.changed();
    }

    void setMonitoringObserver(Runnable observer) { monitoringObserver = observer; }

    void recheckMonitoring() {
        if (running() && monitoringObserver != null) monitoringObserver.run();
    }

    void onOtherLockAction() { revision++; }

    String bind(String reviewedAddress, int reviewedCardId, String reviewedSignature) {
        if (!app.phoneVisible() || app.brand != BrandConfig.GALAXY || !app.isArmed()) {
            return "请在手机确认目标车辆并开启允许车控";
        }
        GalaxyWidgets.Card card = app.widgets.primary();
        String signature = app.widgets.galaxyKeyCardSignature();
        if (card == null || signature.isEmpty()) return "请刷新能显示车辆图的银河官方卡片";
        if (card.id != reviewedCardId || !signature.equals(reviewedSignature)) return "车辆卡片已变化，请重新核对绑定";
        KeyCandidate candidate = findKeyCandidate();
        if (candidate.peer() == null) return candidate.state().detail;
        String address = candidate.peer().address();
        if (!address.equals(reviewedAddress)) return "车机连接已变化，请重新核对绑定";
        stop();
        binding = new Binding(card.id, signature, address);
        status = "";
        prefs.edit().putInt(CARD, card.id).putString(SIGNATURE, signature).putString(DEVICE, address)
                .putString(DEVICE_NAME, candidate.peer().name())
                .putBoolean(UNLOCK, false).putBoolean(LOCK, false).apply();
        revision++;
        app.note("银河钥匙档案已保存", "已关联官方卡片与用户核对的车机蓝牙地址", false);
        return "钥匙档案已保存，选择要启用的自动动作";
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
            scanState = ScanState.STARTING;
            app.galaxyProximityChanged();
            return status;
        } catch (RuntimeException unavailable) {
            ended(session, "系统未能启动银河蓝牙监测");
            return status;
        }
    }

    void stop() {
        if (!running()) return;
        ended(session, "监测已暂停");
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
        prefs.edit().remove(CARD).remove(SIGNATURE).remove(DEVICE).remove(DEVICE_NAME)
                .remove(UNLOCK).remove(LOCK).apply();
    }

    void ended(long id, String reason) {
        if (!current(id)) return;
        session = 0;
        status = reason;
        scanState = ScanState.STOPPED;
        matchingProfile = "";
        monitoringDetails = "";
        app.galaxyProximityChanged();
    }

    void showStatus(long id, String value, String details, ScanState scan, String profile) {
        if (current(id) && (!status.equals(value) || !monitoringDetails.equals(details)
                || scanState != scan || !matchingProfile.equals(profile))) {
            status = value;
            monitoringDetails = details;
            scanState = scan;
            matchingProfile = profile;
            app.changed();
        }
    }

    KeyCandidate findKeyCandidate() {
        KeyConnections connections = readKeyConnections();
        if (connections.state() != KeyConnectionState.READY) return new KeyCandidate(connections.state());
        List<GalaxyKeyPeer> vehicles = GalaxyKeyPeer.vehicleCandidates(connections.peers());
        return switch (vehicles.size()) {
            case 0 -> new KeyCandidate(KeyConnectionState.NO_RECOGNIZED_VEHICLE);
            case 1 -> new KeyCandidate(KeyConnectionState.READY, vehicles.get(0));
            default -> new KeyCandidate(KeyConnectionState.MULTIPLE_VEHICLES);
        };
    }

    @SuppressLint("MissingPermission")
    private KeyConnections readKeyConnections() {
        if (!supported()) return new KeyConnections(KeyConnectionState.UNAVAILABLE);
        if (GalaxyKeyScan.missingPermissions(app).length != 0) {
            return new KeyConnections(KeyConnectionState.PERMISSION_REQUIRED);
        }
        BluetoothManager manager = app.getSystemService(BluetoothManager.class);
        if (manager == null) return new KeyConnections(KeyConnectionState.UNAVAILABLE);
        try {
            BluetoothAdapter adapter = manager.getAdapter();
            if (adapter == null) return new KeyConnections(KeyConnectionState.UNAVAILABLE);
            if (!adapter.isEnabled()) return new KeyConnections(KeyConnectionState.BLUETOOTH_OFF);
            List<BluetoothDevice> connected = new ArrayList<>(manager.getConnectedDevices(BluetoothProfile.GATT));
            connected.addAll(manager.getConnectedDevices(BluetoothProfile.GATT_SERVER));
            if (connected.isEmpty()) return new KeyConnections(KeyConnectionState.NO_GATT_CONNECTION);
            List<GalaxyKeyPeer> peers = new ArrayList<>();
            for (BluetoothDevice device : connected) {
                String address = device.getAddress();
                if (!BluetoothAdapter.checkBluetoothAddress(address)) continue;
                peers.add(new GalaxyKeyPeer(address, device.getName(), device.getType() == BluetoothDevice.DEVICE_TYPE_LE));
            }
            return peers.isEmpty() ? new KeyConnections(KeyConnectionState.NO_USABLE_ADDRESS)
                    : new KeyConnections(KeyConnectionState.READY, peers);
        } catch (SecurityException denied) {
            return new KeyConnections(KeyConnectionState.PERMISSION_REQUIRED);
        } catch (IllegalStateException unavailable) {
            return new KeyConnections(KeyConnectionState.UNAVAILABLE);
        }
    }

    boolean hasConnectedKey(String address) {
        return transport.isConnected(app, address);
    }
}
