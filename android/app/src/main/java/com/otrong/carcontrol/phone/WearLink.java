package com.otrong.carcontrol.phone;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

final class WearLink {
    private static final String PREF_PREFER_BLUETOOTH_WATCH = "prefer_bluetooth_watch";

    private record Device(ModuleRegistry.Wear transport, String node) {}

    private final Context context;
    private final Handler main;
    private final SharedPreferences prefs;
    private final BiConsumer<WearTransport.Session, byte[]> receiver;
    private final Consumer<WearTransport.Session> onDisconnect;
    private final Runnable onChange;
    private final WearTransport.DiagnosticSink diagnostics;
    private final Map<ModuleRegistry.Wear, WearTransport> active = new EnumMap<>(ModuleRegistry.Wear.class);
    private final Map<ModuleRegistry.Wear, Long> generations = new EnumMap<>(ModuleRegistry.Wear.class);
    private final Map<Device, WearTransport.Session> sessions = new HashMap<>();
    private long connectionGeneration;
    private long sessionGeneration;
    private boolean preferBluetoothWatch;
    private String lastStatus = "通信服务未启动";
    private String lastVelaEnvironment = "未检查";
    private List<String> connectedDevices = List.of();
    private boolean lastCanAuthorize;
    private boolean lastAuthorizing;

    WearLink(Context context, SharedPreferences prefs, Handler main, BiConsumer<WearTransport.Session, byte[]> receiver,
             Consumer<WearTransport.Session> onDisconnect, Runnable onChange, WearTransport.DiagnosticSink diagnostics) {
        this.context = context;
        this.main = main;
        this.prefs = prefs;
        this.receiver = receiver;
        this.onDisconnect = onDisconnect;
        this.preferBluetoothWatch = prefs.getBoolean(PREF_PREFER_BLUETOOTH_WATCH, false);
        this.onChange = onChange;
        this.diagnostics = diagnostics;
    }

    String status() {
        return lastStatus;
    }

    List<String> connectedDevices() {
        return connectedDevices;
    }

    String diagnosticSummary() {
        XiaomiLink xiaomi = vela();
        return xiaomi == null ? lastVelaEnvironment : xiaomi.environmentSummary();
    }

    boolean isAuthorizing() {
        XiaomiLink xiaomi = vela();
        return xiaomi != null && xiaomi.isAuthorizing();
    }

    boolean canAuthorize() {
        XiaomiLink xiaomi = vela();
        return xiaomi != null && xiaomi.canAuthorize();
    }

    void authorize() {
        XiaomiLink xiaomi = vela();
        if (xiaomi != null) xiaomi.authorize();
    }

    void start(ModuleSettings.WearMode mode) {
        for (ModuleRegistry.Wear entry : List.copyOf(active.keySet())) {
            if (!mode.transports.contains(entry)) close(entry);
        }
        for (ModuleRegistry.Wear entry : mode.transports) {
            if (!active.containsKey(entry)) open(entry);
        }
        refreshStatus();
    }

    private void open(ModuleRegistry.Wear entry) {
        long generation = ++connectionGeneration;
        generations.put(entry, generation);
        WearTransport transport = entry.open(context, main, (node, data) -> {
            if (generations.getOrDefault(entry, 0L) != generation) return;
            Device device = new Device(entry, node);
            WearTransport.Session session = sessions.computeIfAbsent(device,
                    ignored -> new WearTransport.Session(entry, node, ++sessionGeneration));
            receiver.accept(session, data);
        }, node -> {
            if (generations.getOrDefault(entry, 0L) != generation) return;
            WearTransport.Session session = sessions.remove(new Device(entry, node));
            if (session != null) onDisconnect.accept(session);
        }, () -> {
            if (generations.getOrDefault(entry, 0L) == generation) refreshStatus();
        }, diagnostics);
        active.put(entry, transport);
        if (transport instanceof XiaomiLink xiaomi) xiaomi.setPreferBluetoothWatch(preferBluetoothWatch);
        transport.connect();
    }

    private void close(ModuleRegistry.Wear entry) {
        if (entry == ModuleRegistry.Wear.VELA) lastVelaEnvironment = diagnosticSummary();
        generations.remove(entry);
        WearTransport transport = active.remove(entry);
        for (Device device : List.copyOf(sessions.keySet())) {
            if (device.transport() == entry) onDisconnect.accept(sessions.remove(device));
        }
        transport.close();
    }

    void stop() {
        for (ModuleRegistry.Wear entry : List.copyOf(active.keySet())) close(entry);
        refreshStatus();
    }

    void send(WearTransport.Session session, String text, Consumer<String> onFailure) {
        WearTransport transport = active.get(session.transport());
        if (transport == null || !isCurrent(session)) {
            onFailure.accept("not_connected");
            return;
        }
        transport.send(session.node(), text, reason -> {
            if (isCurrent(session)) onFailure.accept(reason);
        });
    }

    boolean isCurrent(WearTransport.Session session) {
        return session.equals(sessions.get(new Device(session.transport(), session.node())));
    }

    private XiaomiLink vela() { return (XiaomiLink) active.get(ModuleRegistry.Wear.VELA); }

    private void refreshStatus() {
        XiaomiLink xiaomi = vela();
        BluetoothWatchLink watch = (BluetoothWatchLink) active.get(ModuleRegistry.Wear.SPP);
        String x = xiaomi == null ? "通信服务未启动" : xiaomi.status();
        boolean btConnected = watch != null && watch.isConnected();
        boolean nextPrefer = preferBluetoothWatch;
        if (btConnected) {
            nextPrefer = true;
        } else if (x.equals("已收到手环消息") || x.startsWith("手环已连接，等待打开")) {
            nextPrefer = false;
        }
        if (nextPrefer != preferBluetoothWatch) {
            preferBluetoothWatch = nextPrefer;
            prefs.edit().putBoolean(PREF_PREFER_BLUETOOTH_WATCH, nextPrefer).apply();
        }
        if (xiaomi != null) xiaomi.setPreferBluetoothWatch(preferBluetoothWatch);
        String bluetooth = watch == null ? "" : watch.status();
        String combined = xiaomi == null && watch != null
                ? (bluetooth.isEmpty() ? "等待手表重连（蓝牙直连）" : bluetooth)
                : combineStatus(x, bluetooth, btConnected, watch != null && preferBluetoothWatch);
        List<String> devices = new ArrayList<>();
        for (WearTransport transport : active.values()) devices.addAll(transport.connectedDevices());
        boolean canAuthorize = canAuthorize();
        boolean authorizing = isAuthorizing();
        if (combined.equals(lastStatus) && devices.equals(connectedDevices)
                && canAuthorize == lastCanAuthorize && authorizing == lastAuthorizing) return;
        lastStatus = combined;
        connectedDevices = List.copyOf(devices);
        lastCanAuthorize = canAuthorize;
        lastAuthorizing = authorizing;
        onChange.run();
    }

    static String combineStatus(String xiaomiStatus, String bluetoothStatus, boolean bluetoothConnected) {
        return combineStatus(xiaomiStatus, bluetoothStatus, bluetoothConnected, false);
    }

    static String combineStatus(String xiaomiStatus, String bluetoothStatus,
                                boolean bluetoothConnected, boolean preferBluetoothWatch) {
        String x = xiaomiStatus == null ? "" : xiaomiStatus;
        String b = bluetoothStatus == null ? "" : bluetoothStatus;
        if (bluetoothConnected && !b.isEmpty()) {
            if (x.equals("已收到手环消息")) return "已收到穿戴设备消息";
            if (!x.startsWith("手环已连接，等待打开")) return b;
        }
        if (preferBluetoothWatch && !x.equals("已收到手环消息") && !x.startsWith("手环已连接，等待打开")) {
            return x.equals("通信服务未启动") ? x : "等待手表重连（蓝牙直连）";
        }
        if (!b.isEmpty() && (x.equals("通信服务未启动") || x.equals("正在连接小米运动健康")
                || x.equals("等待小米运动健康连接") || x.equals("等待手环连接") || x.equals("无法启动小米通信 SDK"))) {
            return b;
        }
        return x;
    }
}
