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
import java.util.Objects;
import java.util.function.Supplier;

/** Owner-confirmed card and vehicle address for the single-car trial, with no automatic restarts. */
final class GalaxyProximity {
    static final long NAME_RECHECK_MS = 1_000L;
    private static final long NAME_OBSERVATION_MAX_AGE_MS = 12_000L;
    private static final String CARD = "galaxyProximity.card";
    private static final String SIGNATURE = "galaxyProximity.signature";
    private static final String DEVICE = "galaxyProximity.device";
    private static final String DEVICE_NAME = "galaxyProximity.deviceName";
    private static final String CONFIRMED_ADDRESSES = "galaxyProximity.confirmedAddresses";
    private static final String UNLOCK = "galaxyProximity.unlock";
    private static final String LOCK = "galaxyProximity.lock";
    private static final String PREFER_NOTIFICATION = "galaxyProximity.preferNotification";
    private static final String WAKE_OFFICIAL = "galaxyProximity.wakeOfficial";
    private static long nextSession;

    record Binding(int cardId, String cardSignature, String address) {}

    record Signal(boolean connected, int dbm, GalaxyProximityPolicy.Band band) {
        String label() {
            return (connected ? "连接态信号" : "广播信号") + " · " + dbm + " dBm"
                    + (band == null ? "" : " · " + band.label);
        }
    }

    enum ScanState {
        STOPPED("未扫描"), STARTING("扫描启动中"), PAUSED("扫描已暂停"),
        RECOVERING("扫描恢复中"), BALANCED("平衡扫描"), FAST("快速扫描");

        final String label;

        ScanState(String label) { this.label = label; }
        boolean scanning() { return this == BALANCED || this == FAST; }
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

    record KeyConnections(KeyConnectionState state, List<GalaxyKeyPeer> peers) {
        KeyConnections(KeyConnectionState state) { this(state, List.of()); }

        boolean includes(String address) { return peers.stream().anyMatch(peer -> peer.address().equals(address)); }
    }

    private final GarageApp app;
    private final SharedPreferences prefs;
    private final Supplier<KeyConnections> connections;
    private final CarTransport transport = new BleCarTransport();
    private GalaxyUnlockProfiles unlockProfiles;
    private Binding binding;
    private GalaxyKeyAddresses addresses;
    private record NameObservation(String address, long elapsedMs) {}
    private NameObservation nameObservation;
    private long session;
    private long revision;
    private String status = "";
    private ScanState scanState = ScanState.STOPPED;
    private Signal signal;
    private String matchingProfile = "";
    private Runnable monitoringObserver;
    private String monitoringDetails = "";
    private List<CarProximityEngine.TransitionEntry> recentTransitions = List.of();

    GalaxyProximity(GarageApp app, SharedPreferences prefs) {
        this(app, prefs, () -> readKeyConnections(app));
    }

    GalaxyProximity(GarageApp app, SharedPreferences prefs, Supplier<KeyConnections> connections) {
        this.app = app;
        this.prefs = prefs;
        this.connections = connections;
        int cardId = prefs.getInt(CARD, -1);
        String signature = prefs.getString(SIGNATURE, "");
        String address = prefs.getString(DEVICE, "");
        if (cardId >= 0 && !signature.isEmpty() && BluetoothAdapter.checkBluetoothAddress(address)) {
            binding = new Binding(cardId, signature, address);
            addresses = new GalaxyKeyAddresses(address, prefs.getString(CONFIRMED_ADDRESSES, ""));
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
    Signal signal() { return signal; }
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

    boolean allowsOfficialWake() {
        return binding != null && enabled(ControlDirection.UNLOCK) && prefs.getBoolean(WAKE_OFFICIAL, false);
    }

    void setAllowsOfficialWake(boolean allowed) {
        if (binding == null || prefs.getBoolean(WAKE_OFFICIAL, false) == allowed) return;
        prefs.edit().putBoolean(WAKE_OFFICIAL, allowed).apply();
        revision++;
        recheckMonitoring();
        app.galaxyProximityChanged();
    }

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
        return peer != null && selected.address().equals(peer.address()) && !conflictsWithBoundName(peer.name());
    }

    private String savedDeviceName() { return prefs.getString(DEVICE_NAME, ""); }

    boolean conflictsWithBoundName(String name) { return name != null && GalaxyKeyPeer.namesConflict(savedDeviceName(), name); }

    boolean hasConflictingVehicle(Binding selected, boolean rangingOnOriginalBond) {
        KeyCandidate live = findKeyCandidate();
        return switch (live.state()) {
            case READY -> conflictsWithBoundName(live.peer().name())
                    || !rangingOnOriginalBond && !selected.address().equals(live.peer().address());
            case MULTIPLE_VEHICLES, PERMISSION_REQUIRED, BLUETOOTH_OFF, UNAVAILABLE -> true;
            default -> false;
        };
    }

    boolean canUpdateAddress(Binding previous, GalaxyKeyPeer peer) {
        return matchesCardSignature(previous) && !conflictsWithBoundName(peer.name());
    }

    boolean isSameNamedNewAddress(Binding previous, GalaxyKeyPeer peer) {
        return previous != null && !previous.address().equals(peer.address()) && peer.matchesFullVehicleName(savedDeviceName());
    }

    /** A new GATT address is only a candidate until the owner confirms the current vehicle on screen. */
    String confirmAddress(Binding reviewed, GalaxyKeyPeer reviewedPeer) {
        if (!app.phoneVisible() || !canUpdateAddress(reviewed, reviewedPeer)) return "车辆档案已变化，请重新核对";
        KeyConnections snapshot = connections.get();
        KeyCandidate live = candidate(snapshot);
        if (live.peer() == null) return live.state().detail;
        if (!reviewedPeer.equals(live.peer())) return "车机连接已变化，请重新核对";
        if (!reviewed.address().equals(live.peer().address()) && (snapshot.includes(reviewed.address()) || hasConnectedKey(reviewed.address()))) {
            return "原车机仍在线，请只连接要核对的车辆";
        }
        if (reviewed.address().equals(live.peer().address())) return "当前连接与已绑定的车机地址一致";
        activateAddress(live.peer());
        recheckMonitoring();
        return "已更新同车地址，继续使用原有自动动作和方案";
    }

    record AddressCheck(String detail, GalaxyKeyAcl.GattState boundLink, String candidateForBondCheck, boolean checkingName) {
        AddressCheck(String detail) { this(detail, GalaxyKeyAcl.GattState.UNKNOWN); }
        AddressCheck(String detail, GalaxyKeyAcl.GattState boundLink) { this(detail, boundLink, "", false); }
    }

    void clearAddressObservation() { nameObservation = null; }

    /** A foreground review or an eligible monitoring tick can check actual system connections. */
    AddressCheck checkConnectedAddress(Binding selected, long now) {
        NameObservation previousName = nameObservation;
        clearAddressObservation();
        if (!matchesAuthorizedCard(selected)) return new AddressCheck("车辆授权已变化，请重新核对绑定");
        KeyConnections snapshot = connections.get();
        if (snapshot.state() == KeyConnectionState.NO_GATT_CONNECTION) {
            return new AddressCheck("等待绑定车机重新连接", GalaxyKeyAcl.GattState.ABSENT);
        }
        if (snapshot.state() != KeyConnectionState.READY) return new AddressCheck(snapshot.state().detail);
        KeyCandidate live = candidate(snapshot);
        if (live.state() == KeyConnectionState.MULTIPLE_VEHICLES) return new AddressCheck("检测到多个车机连接，等待唯一的本车连接");
        GalaxyKeyPeer peer = live.peer();
        if (snapshot.includes(selected.address())) {
            if (peer != null && (!selected.address().equals(peer.address()) || conflictsWithBoundName(peer.name()))) {
                return new AddressCheck("连接信息与档案不符，请核对车辆");
            }
            return new AddressCheck("绑定地址在线", GalaxyKeyAcl.GattState.PRESENT);
        }
        if (peer == null) return new AddressCheck("等待绑定车机连接", GalaxyKeyAcl.GattState.ABSENT);
        if (conflictsWithBoundName(peer.name())) return new AddressCheck("检测到不同车机，等待已绑定车辆", GalaxyKeyAcl.GattState.ABSENT);
        boolean officialConfirmsAddress = prefersNotification() && app.voiceListenerConnected()
                && app.galaxyKeyNotifications.identifies(peer.address(), System.currentTimeMillis());
        boolean knownAddress = addresses.canRestore(peer, savedDeviceName(), officialConfirmsAddress);
        boolean sameName = peer.matchesFullVehicleName(savedDeviceName());
        if (!knownAddress && !sameName) {
            if (hasSystemBond(selected.address())) {
                return new AddressCheck("发现唯一吉利车机，正在核对原配对连接", GalaxyKeyAcl.GattState.ABSENT, peer.address(), false);
            }
            return new AddressCheck("发现新连接「" + peer.label() + "」，请在钥匙设置中核对车机", GalaxyKeyAcl.GattState.ABSENT);
        }
        if (!matchesCardSignature(selected)) return new AddressCheck("车辆卡片已变化，请重新核对绑定");
        if (hasConnectedKey(selected.address())) return new AddressCheck("原车机仍在线，等待唯一的本车连接");
        if (!knownAddress && !hasStableNamedConnection(previousName, peer.address(), now)) {
            return new AddressCheck("正在复核同名车机的连接", GalaxyKeyAcl.GattState.ABSENT, "", true);
        }
        activateAddress(peer);
        return new AddressCheck(knownAddress ? "已切换到核实的同车地址" : "已按同名车机更新地址", GalaxyKeyAcl.GattState.PRESENT);
    }

    private boolean hasStableNamedConnection(NameObservation previous, String address, long now) {
        if (previous == null || !previous.address().equals(address) || now < previous.elapsedMs()
                || now - previous.elapsedMs() > NAME_OBSERVATION_MAX_AGE_MS) {
            nameObservation = new NameObservation(address, now);
            return false;
        }
        if (now - previous.elapsedMs() >= NAME_RECHECK_MS) return true;
        nameObservation = previous;
        return false;
    }

    @SuppressLint("MissingPermission")
    private boolean hasSystemBond(String address) {
        // Android 16 exposes a protected, peer-specific encryption change event for verifying the original bond.
        if (Build.VERSION.SDK_INT < 36) return false;
        BluetoothManager manager = app.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null) return false;
        try {
            return adapter.getRemoteDevice(address).getBondState() == BluetoothDevice.BOND_BONDED;
        } catch (SecurityException | IllegalStateException | IllegalArgumentException unavailable) {
            return false;
        }
    }

    private void activateAddress(GalaxyKeyPeer peer) {
        clearAddressObservation();
        signal = null;
        addresses = new GalaxyKeyAddresses(peer.address(), addresses.encode());
        binding = new Binding(binding.cardId(), binding.cardSignature(), peer.address());
        SharedPreferences.Editor edit = prefs.edit().putString(DEVICE, peer.address())
                .putString(CONFIRMED_ADDRESSES, addresses.encode());
        if (peer.hasVehicleSuffix() || savedDeviceName().isEmpty()) edit.putString(DEVICE_NAME, peer.name());
        edit.apply();
        revision++;
        app.note("银河车机地址已更新", "已切换同车地址，重新开始测距", false);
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

    String bind(GalaxyKeyPeer reviewedPeer, int reviewedCardId, String reviewedSignature) {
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
        if (!reviewedPeer.equals(candidate.peer())) return "车机连接已变化，请重新核对绑定";
        stop();
        clearAddressObservation();
        binding = new Binding(card.id, signature, address);
        addresses = new GalaxyKeyAddresses(address, "");
        status = "";
        prefs.edit().putInt(CARD, card.id).putString(SIGNATURE, signature).putString(DEVICE, address)
                .putString(DEVICE_NAME, candidate.peer().name()).putString(CONFIRMED_ADDRESSES, addresses.encode())
                .putBoolean(UNLOCK, false).putBoolean(LOCK, false).putBoolean(WAKE_OFFICIAL, false).apply();
        revision++;
        app.note("银河钥匙档案已保存", "已关联官方卡片与用户核对的车机蓝牙地址", false);
        return "钥匙档案已保存，选择要启用的自动动作";
    }

    boolean matchesAuthorizedCard(Binding selected) {
        if (selected == null || !selected.equals(binding) || app.brand != BrandConfig.GALAXY || !app.isArmed()
                || app.widgets == null) return false;
        GalaxyWidgets.Card card = app.widgets.primary();
        return card != null && card.id == selected.cardId();
    }

    enum SignatureState { MATCHED, LOADING, CHANGED }

    boolean matchesCardSignature(Binding selected) {
        return cardSignatureState(selected) == SignatureState.MATCHED;
    }

    SignatureState cardSignatureState(Binding selected) {
        return cardSignatureState(selected, app.widgets == null ? null : app.widgets.providerIdentity());
    }

    SignatureState cardSignatureState(Binding selected, String providerIdentity) {
        if (!matchesAuthorizedCard(selected)) return SignatureState.CHANGED;
        String saved = selected.cardSignature();
        if (providerIdentity == null || !saved.startsWith(providerIdentity + ":")) return SignatureState.CHANGED;
        String live = app.widgets.galaxyKeyCardSignature(providerIdentity);
        if (live.isEmpty()) return SignatureState.LOADING;
        if (saved.equals(live)) return SignatureState.MATCHED;
        // Tolerate legacy 4-segment signatures (version:updateTime:nightMask:hash) when night mask is omitted.
        String[] savedParts = saved.split(":");
        String[] liveParts = live.split(":");
        if (savedParts.length == 4 && liveParts.length == 3
                && savedParts[0].equals(liveParts[0])
                && savedParts[1].equals(liveParts[1])
                && savedParts[3].equals(liveParts[2])) {
            return SignatureState.MATCHED;
        }
        return SignatureState.CHANGED;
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
        clearAddressObservation();
        if (binding == null) return;
        binding = null;
        addresses = null;
        revision++;
        revokeSavedBinding(prefs);
    }

    static void revokeSavedBinding(SharedPreferences prefs) {
        if (!prefs.contains(CARD)) return;
        prefs.edit().remove(CARD).remove(SIGNATURE).remove(DEVICE).remove(DEVICE_NAME).remove(CONFIRMED_ADDRESSES)
                .remove(UNLOCK).remove(LOCK).remove(WAKE_OFFICIAL).apply();
    }

    void ended(long id, String reason) {
        if (!current(id)) return;
        session = 0;
        status = reason;
        scanState = ScanState.STOPPED;
        signal = null;
        clearAddressObservation();
        matchingProfile = "";
        monitoringDetails = "";
        app.galaxyProximityChanged();
    }

    void showStatus(long id, String value, String details, ScanState scan, String profile, Signal sample) {
        Signal visibleSignal = scan.scanning() ? sample : null;
        if (current(id) && (!status.equals(value) || !monitoringDetails.equals(details)
                || scanState != scan || !matchingProfile.equals(profile) || !Objects.equals(signal, visibleSignal))) {
            status = value;
            monitoringDetails = details;
            scanState = scan;
            signal = visibleSignal;
            matchingProfile = profile;
            app.changed();
        }
    }

    KeyCandidate findKeyCandidate() {
        return candidate(connections.get());
    }

    private static KeyCandidate candidate(KeyConnections connections) {
        if (connections.state() != KeyConnectionState.READY) return new KeyCandidate(connections.state());
        List<GalaxyKeyPeer> vehicles = GalaxyKeyPeer.vehicleCandidates(connections.peers());
        return switch (vehicles.size()) {
            case 0 -> new KeyCandidate(KeyConnectionState.NO_RECOGNIZED_VEHICLE);
            case 1 -> new KeyCandidate(KeyConnectionState.READY, vehicles.get(0));
            default -> new KeyCandidate(KeyConnectionState.MULTIPLE_VEHICLES);
        };
    }

    @SuppressLint("MissingPermission")
    private static KeyConnections readKeyConnections(GarageApp app) {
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
