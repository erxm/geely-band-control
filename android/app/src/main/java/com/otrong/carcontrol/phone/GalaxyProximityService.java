package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import java.time.LocalDateTime;
import java.util.List;

/** Keeps user-started distance monitoring active while the phone is locked. */
public final class GalaxyProximityService extends Service {
    static final String SESSION = "session";
    private static final String STOP = "com.otrong.carcontrol.phone.STOP_GALAXY_PROXIMITY";
    private static final String CHANNEL = "galaxy_proximity";
    private static final int NOTICE_ID = 5;
    private static final long TICK_MS = 500;
    private static final long IDLE_TICK_MS = 2_500;
    private static final long FAST_SCAN_IDLE_MS = 20_000;
    private static final long NOTICE_FALLBACK_MS = 30_000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::evaluate;
    private final BroadcastReceiver keyLinkReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { onKeyLinkChanged(intent); }
    };
    private GarageApp app;
    private GalaxyProximity proximity;
    private GalaxyProximity.Binding selected;
    private long session;
    private long revision = -1;
    private long unlockSelectionRevision = -1;
    private long acceptAfter;
    private long lastEvaluatedAt;
    private BluetoothAdapter adapter;
    private BluetoothLeScanner scanner;
    private ScanCallback callback;
    private ScanFilter keyFilter;
    private boolean fastScan;
    private boolean scanModePinned;
    private long fastScanUntil;
    private GalaxyConnectedRssi connectedRssi;
    private GalaxyKeyAcl keyAcl;
    private boolean keyLinkRegistered;
    private enum SampleSource { BROADCAST, CONNECTION }
    private SampleSource sampleSource;
    private GalaxyProximityPolicy lockPolicy = new GalaxyProximityPolicy();
    private GalaxyProximityPolicy unlockPolicy = new GalaxyProximityPolicy();
    private GalaxyUnlockLocation location;
    private boolean locationForeground;
    private boolean triedLocationForeground;
    private GalaxyUnlockProfiles.Choice upcoming;
    private int lastRssi;
    private long lastSampleAt = -1;
    private GalaxyProximityPolicy.Proposal observed;
    private boolean refreshRequested;
    private String waitingReason = "";
    private long nextWaitingLinkCheckAt;
    private long nextNoticeRefreshAt;
    private String waitingSamples = "等待已绑定钥匙的连续样本";

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        app = (GarageApp) getApplication();
        if (intent == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            stopSelf();
            return START_NOT_STICKY;
        }
        GalaxyProximity loaded = app.loadedCarKey();
        long requested = intent.getLongExtra(SESSION, 0);
        if (STOP.equals(intent.getAction())) {
            if (loaded != null && loaded.current(requested)) loaded.stop();
            else if (session == 0) stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        if (loaded == null || !loaded.current(requested)) {
            if (session == 0) stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        if (session == requested && callback != null) return START_NOT_STICKY;
        stopScan();
        proximity = loaded;
        session = requested;
        selected = proximity.binding();
        keyAcl = new GalaxyKeyAcl(selected.address());
        nextNoticeRefreshAt = 0;
        scanModePinned = false;
        fastScanUntil = 0;
        location = new GalaxyUnlockLocation(this);
        connectedRssi = new GalaxyConnectedRssi(this, main, selected.address(), (rssi, at) -> {
            if (proximity.current(session) && allowsConnectedRssi()) {
                recordSample(SampleSource.CONNECTION, rssi, at);
            }
        });
        locationForeground = false;
        triedLocationForeground = false;
        try {
            startForeground(NOTICE_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } catch (SecurityException | IllegalStateException unavailable) {
            stopWithReason("系统未能启动前台蓝牙监测");
            return START_NOT_STICKY;
        }
        if (!proximity.matchesAuthorizedCard(selected) || !proximity.hasEnabledAction()) {
            stopWithReason("车辆授权已变化");
        } else {
            registerKeyLinkReceiver();
            startScan();
        }
        return START_NOT_STICKY;
    }

    private void registerKeyLinkReceiver() {
        IntentFilter filter = new IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED);
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        try {
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(keyLinkReceiver, filter, Context.RECEIVER_EXPORTED);
            else registerReceiver(keyLinkReceiver, filter);
            keyLinkRegistered = true;
        } catch (SecurityException | IllegalArgumentException unavailable) {
            // The system GATT profile remains an independent source.
        }
    }

    @SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private void onKeyLinkChanged(Intent intent) {
        if (proximity == null || !proximity.current(session) || keyAcl == null) return;
        if (Build.VERSION.SDK_INT >= 33 && intent.getIntExtra(BluetoothDevice.EXTRA_TRANSPORT,
                BluetoothDevice.TRANSPORT_AUTO) == BluetoothDevice.TRANSPORT_BREDR) return;
        BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        if (device == null) return;
        boolean connected = BluetoothDevice.ACTION_ACL_CONNECTED.equals(intent.getAction());
        if (!connected && !BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(intent.getAction())) return;
        try {
            if (!keyAcl.observe(device.getAddress(), connected, SystemClock.elapsedRealtime())) return;
            if (!connected) {
                connectedRssi.stop();
                if (sampleSource == SampleSource.CONNECTION) resetDistanceEvidence();
            }
            nextWaitingLinkCheckAt = 0;
            main.removeCallbacks(tick);
            main.post(tick);
        } catch (SecurityException revoked) {
            // The normal monitoring tick handles revoked Bluetooth permission.
        }
    }

    private Notification notification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "银河自动车锁监测", NotificationManager.IMPORTANCE_LOW));
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent stop = PendingIntent.getService(this, NOTICE_ID,
                new Intent(this, GalaxyProximityService.class).setAction(STOP).putExtra(SESSION, session), flags);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_garage)
                .setContentTitle("银河自动车锁试用").setContentText("正在监测已绑定的蓝牙钥匙")
                .setVisibility(Notification.VISIBILITY_PRIVATE).setOngoing(true)
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_garage), "停止监测", stop).build())
                .build();
    }

    @SuppressLint("MissingPermission")
    private void startScan() {
        if (GalaxyKeyScan.missingPermissions(this).length != 0) {
            stopWithReason("缺少附近设备权限");
            return;
        }
        try {
            BluetoothManager manager = getSystemService(BluetoothManager.class);
            adapter = manager == null ? null : manager.getAdapter();
            scanner = adapter == null ? null : adapter.getBluetoothLeScanner();
            if (scanner == null) {
                stopWithReason("蓝牙未开启或扫描不可用");
                return;
            }
            revision = -1;
            syncSettings();
            keyFilter = new ScanFilter.Builder().setDeviceAddress(selected.address()).build();
            if (startScanMode(false, false)) {
                app.note("银河自动车锁监测已启动", "等待已绑定钥匙的蓝牙样本", false);
                evaluate();
            }
        } catch (SecurityException | IllegalStateException | IllegalArgumentException unavailable) {
            stopWithReason("蓝牙扫描不可用，请核对权限和蓝牙状态");
        }
    }

    @SuppressLint("MissingPermission")
    private boolean startScanMode(boolean fast, boolean switching) {
        ScanCallback old = callback;
        callback = null;
        try {
            if (old != null) scanner.stopScan(old);
            callback = new ScanCallback() {
                @Override public void onScanResult(int type, ScanResult result) {
                    if (callback == this && proximity.current(session)) record(result);
                }

                @Override public void onScanFailed(int errorCode) {
                    if (callback != this || !proximity.current(session)) return;
                    if (switching) restoreScanMode(!fast);
                    else stopWithReason("蓝牙扫描失败（系统错误 " + errorCode + "）");
                }
            };
            int mode = fast ? ScanSettings.SCAN_MODE_LOW_LATENCY : ScanSettings.SCAN_MODE_BALANCED;
            scanner.startScan(List.of(keyFilter), new ScanSettings.Builder().setScanMode(mode).build(), callback);
            fastScan = fast;
            return true;
        } catch (SecurityException | IllegalStateException | IllegalArgumentException unavailable) {
            if (switching) return restoreScanMode(!fast);
            stopWithReason("蓝牙扫描不可用，请核对权限和蓝牙状态");
            return false;
        }
    }

    private boolean restoreScanMode(boolean fast) {
        scanModePinned = true;
        return startScanMode(fast, false);
    }

    @SuppressLint("MissingPermission")
    private void record(ScanResult result) {
        try {
            if (result.getDevice() == null || !selected.address().equals(result.getDevice().getAddress())) return;
            recordSample(SampleSource.BROADCAST, result.getRssi(), result.getTimestampNanos() / 1_000_000L);
        } catch (SecurityException revoked) {
            stopWithReason("附近设备权限已撤销");
        }
    }

    private void recordSample(SampleSource source, int rssi, long at) {
        syncSettings();
        long now = SystemClock.elapsedRealtime();
        if (at < acceptAfter || at > now || at <= lastSampleAt || now - at > GalaxyProximityPolicy.SAMPLE_AGE_MS
                || rssi <= -127 || rssi >= 0) return;
        if (source == SampleSource.BROADCAST && sampleSource == SampleSource.CONNECTION && sampleFresh(now)
                && connectedRssi.connected() && allowsConnectedRssi()) return;
        boolean firstSample = !sampleFresh(now);
        if (source == SampleSource.BROADCAST) {
            fastScanUntil = now + FAST_SCAN_IDLE_MS;
            if (!fastScan && !scanModePinned && !startScanMode(true, true)) return;
        }
        if (sampleSource != source) {
            if (sampleFresh(now)) {
                lockPolicy.changeSampleSource();
                unlockPolicy.changeSampleSource();
            } else {
                resetDistanceEvidence();
            }
            sampleSource = source;
        }
        lastSampleAt = at;
        lastRssi = rssi;
        if (proximity.enabled(ControlDirection.LOCK)) lockPolicy.receive(rssi, at, now);
        if (proximity.enabled(ControlDirection.UNLOCK)) {
            if (firstSample) updateLocation(now);
            if (upcoming == null || rssi <= GalaxyProximityPolicy.FAR_DBM) selectUnlockProfile();
            unlockPolicy.receive(rssi, at, now, upcoming);
        }
        GalaxyProximityPolicy.Proposal proposal = nextProposal(now);
        if (firstSample || proposal != null && (proposal != observed || now - lastEvaluatedAt >= TICK_MS)) evaluate();
    }

    private boolean sampleFresh(long now) {
        return lastSampleAt >= 0 && now - lastSampleAt <= GalaxyProximityPolicy.SAMPLE_AGE_MS;
    }

    private void syncSettings() {
        if (revision != proximity.revision()) {
            revision = proximity.revision();
            acceptAfter = SystemClock.elapsedRealtime();
            resetDistanceEvidence();
            nextWaitingLinkCheckAt = 0;
        }
        if (!proximity.enabled(ControlDirection.UNLOCK)) return;
        long selectionRevision = proximity.unlockProfiles().selectionRevision();
        if (unlockSelectionRevision != selectionRevision) {
            unlockSelectionRevision = selectionRevision;
            unlockPolicy = new GalaxyProximityPolicy();
            upcoming = null;
        }
    }

    private void resetDistanceEvidence() {
        lockPolicy = new GalaxyProximityPolicy();
        unlockPolicy = new GalaxyProximityPolicy();
        sampleSource = null;
        lastSampleAt = -1;
    }

    private GalaxyProximityPolicy activePolicy(ControlDirection direction) {
        return direction == ControlDirection.LOCK ? lockPolicy : unlockPolicy;
    }

    private GalaxyProximityPolicy.Proposal nextProposal(long now) {
        GalaxyProximityPolicy.Proposal lock = lockPolicy.pending(now);
        GalaxyProximityPolicy.Proposal unlock = unlockPolicy.pending(now);
        if (lock != null && lock.direction() == ControlDirection.LOCK) return lock;
        return unlock != null && unlock.direction() == ControlDirection.UNLOCK ? unlock : null;
    }

    private void updateLocation(long now) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !proximity.enabled(ControlDirection.UNLOCK)
                || !proximity.unlockProfiles().hasEnabledPlaces()
                || !GalaxyUnlockLocation.allowed(this)) {
            location.stop();
            triedLocationForeground = false;
            return;
        }
        if (!locationForeground) {
            if (!app.phoneVisible()) {
                triedLocationForeground = false;
                return;
            }
            if (triedLocationForeground) return;
            triedLocationForeground = true;
            try {
                startForeground(NOTICE_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                        | ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
                locationForeground = true;
            } catch (SecurityException | IllegalStateException unavailable) {
                return;
            }
        }
        if (!proximity.unlockProfiles().hasActivePlaces(LocalDateTime.now())) {
            location.stop();
        } else if (sampleFresh(now) || keyAcl.recentlyConnected(now)) {
            location.startIfAvailable();
        }
    }

    private void selectUnlockProfile() {
        if (proximity.enabled(ControlDirection.UNLOCK)) {
            upcoming = proximity.unlockProfiles().choose(location.current(), LocalDateTime.now());
        }
    }

    @SuppressLint("MissingPermission")
    private void evaluate() {
        main.removeCallbacks(tick);
        lastEvaluatedAt = SystemClock.elapsedRealtime();
        if (!proximity.current(session) || !proximity.matchesAuthorizedCard(selected) || !proximity.hasEnabledAction()) {
            stopWithReason("车辆授权或自动动作设置已关闭");
            return;
        }
        if (GalaxyKeyScan.missingPermissions(this).length != 0) {
            stopWithReason("附近设备权限已撤销");
            return;
        }
        try {
            if (adapter == null || !adapter.isEnabled()) {
                stopWithReason("手机蓝牙已关闭");
                return;
            }
        } catch (SecurityException revoked) {
            stopWithReason("附近设备权限已撤销");
            return;
        }
        syncSettings();
        if (fastScan && !scanModePinned && lastEvaluatedAt >= fastScanUntil
                && !startScanMode(false, true)) return;
        if (app.usesGalaxyKeyNotifications() && app.voiceListenerConnected()
                && lastEvaluatedAt >= nextNoticeRefreshAt && !app.galaxyKeyNotifications.ready()
                && (sampleFresh(lastEvaluatedAt) || keyAcl.recentlyConnected(lastEvaluatedAt))) {
            nextNoticeRefreshAt = lastEvaluatedAt + NOTICE_FALLBACK_MS;
            MiHomeNotificationListener.refreshGalaxyKeyNotifications();
        }
        boolean maySampleConnection = allowsConnectedRssi();
        if (sampleSource == SampleSource.CONNECTION && (!maySampleConnection || !connectedRssi.connected())) {
            resetDistanceEvidence();
        }
        connectedRssi.update(adapter, lastEvaluatedAt, maySampleConnection,
                () -> keyAcl.recentlyConnected(lastEvaluatedAt) || proximity.hasConnectedKey(selected.address()));
        updateLocation(lastEvaluatedAt);
        selectUnlockProfile();
        GalaxyProximityPolicy.Proposal proposal = nextProposal(lastEvaluatedAt);
        if (observed != proposal) {
            if (observed != null && !waitingReason.isEmpty()) {
                app.note(actionLabel(observed.direction()) + "已取消", waitingReason + " · 距离证据已变化或已超时", true);
            }
            observed = proposal;
            refreshRequested = false;
            waitingReason = "";
        }
        if (proposal == null) {
            showStatus(distanceStatus(lastEvaluatedAt));
        } else if (!proximity.enabled(proposal.direction())) {
            activePolicy(proposal.direction()).consume();
        } else {
            evaluateProposal(proposal);
        }
        if (proximity.current(session)) {
            boolean activeRanging = sampleFresh(lastEvaluatedAt) || connectedRssi.measuring()
                    || keyAcl.recentlyConnected(lastEvaluatedAt);
            main.postDelayed(tick, activeRanging ? TICK_MS : IDLE_TICK_MS);
        }
    }

    private String distanceStatus(long now) {
        if (!sampleFresh(now)) return "等待车机测距信号";
        String unlock = "";
        if (proximity.enabled(ControlDirection.UNLOCK)) {
            unlock = "靠近解锁 · " + switch (unlockPolicy.visit()) {
                case WAITING, LEFT -> "等待连续远场";
                case AWAY -> "已确认远场，等待稳定靠近";
                case NEAR -> "已到近场，等待离开后重新判定";
            };
        }
        if (!proximity.enabled(ControlDirection.LOCK)) return unlock;
        String lock = "离开上锁 · " + switch (lockPolicy.visit()) {
            case WAITING, AWAY -> "等待确认近场";
            case NEAR -> "已确认近场，等待持续远场";
            case LEFT -> "已确认远场，等待再次靠近";
        };
        return unlock.isEmpty() ? lock : unlock + "\n" + lock;
    }

    private void evaluateProposal(GalaxyProximityPolicy.Proposal proposal) {
        ControlDirection direction = proposal.direction();
        GalaxyProximityPolicy policy = activePolicy(direction);
        if (direction == ControlDirection.UNLOCK && !policy.sensitivity().activeAt(LocalDateTime.now())) {
            policy.consume();
            observed = null;
            waitingReason = "";
            app.note("靠近自动解锁未点按", "本次档位已过启用时段，下一次靠近重新选档", false);
            return;
        }
        if (!hasLiveKeyLink()) {
            waitFor(direction, "等待系统复核已绑定车机的蓝牙连接");
            return;
        }
        ActionRouter.ProximityLockCheck check = app.actions.checkGalaxyProximityLock(selected, direction);
        if (check.needsRefresh()) {
            waitFor(direction, "等待官方卡片返回新鲜车况");
            if (!refreshRequested) {
                refreshRequested = true;
                app.actions.refresh((state, note) -> {
                    if (proximity.current(session) && observed == proposal) {
                        app.note(actionLabel(direction) + "请求刷新", note, !"refreshed".equals(state));
                        main.removeCallbacks(tick);
                        main.post(tick);
                    }
                });
            }
            return;
        }
        ActionRouter.DispatchResult result = !check.ready()
                ? new ActionRouter.DispatchResult("blocked", check.reason())
                : app.actions.executeGalaxyProximityLock(selected, direction, this::hasLiveKeyLink,
                        () -> revision == proximity.revision()
                        && policy.pending(SystemClock.elapsedRealtime()) == proposal
                        && (direction == ControlDirection.LOCK
                            || unlockSelectionRevision == proximity.unlockProfiles().selectionRevision()
                            && policy.sensitivity().activeAt(LocalDateTime.now())));
        policy.consume();
        observed = null;
        waitingReason = "";
        String note = switch (result.state()) {
            case "dispatched" -> result.note();
            case "blocked" -> "未点按 · " + result.note();
            default -> result.note();
        };
        app.note(actionLabel(direction), note, "blocked".equals(result.state()) || "unknown".equals(result.state()));
        showStatus(note);
        if ("unknown".equals(result.state())) stopWithReason("点按结果未知，请核对实车后重新开始监测");
    }

    private void waitFor(ControlDirection direction, String reason) {
        waitingReason = reason;
        showStatus(actionLabel(direction) + " · " + reason);
    }

    private boolean allowsConnectedRssi() {
        boolean notificationRoute = proximity.prefersNotification();
        return keyAcl.allowsConnectedRssi(notificationRoute,
                notificationRoute && app.galaxyKeyNotifications.ready());
    }

    private boolean hasLiveKeyLink() {
        if (keyAcl.disconnected()) return false;
        return proximity.hasConnectedKey(selected.address())
                || sampleSource == SampleSource.CONNECTION && connectedRssi.connected()
                && allowsConnectedRssi() && sampleFresh(SystemClock.elapsedRealtime());
    }

    private String waitingForSamples(long now) {
        if (now >= nextWaitingLinkCheckAt) {
            nextWaitingLinkCheckAt = now + 5_000L;
            String link;
            if (keyAcl.disconnected()) link = "绑定车机已断开，等待重新连接";
            else if (proximity.hasConnectedKey(selected.address())) link = "绑定地址在线";
            else if (keyAcl.recentlyConnected(now)) link = "已捕获绑定车机连接事件";
            else {
                GalaxyKeyPeer candidate = proximity.findKeyCandidate().peer();
                link = candidate != null && !selected.address().equals(candidate.address())
                        ? "系统看到另一车机地址，核对同车后可重新绑定" : "待捕获绑定车机的连接事件";
            }
            waitingSamples = "蓝牙链路 · " + link;
            if (proximity.prefersNotification()) {
                String notice = app.voiceListenerConnected() ? app.galaxyKeyNotifications.status()
                        : MiHomeNotificationListener.hasAccess(this) ? "口袋车控通知监听未连接" : "请开启口袋车控通知使用权";
                waitingSamples += "\n官方通知 · " + notice;
            }
        }
        return waitingSamples + "\n连接态 RSSI · " + connectedRssi.status();
    }

    private void showStatus(String status) {
        long now = SystemClock.elapsedRealtime();
        String details = sampleFresh(now)
                ? (sampleSource == SampleSource.CONNECTION ? "连接态 RSSI · " : "广播 RSSI · ") + lastRssi + " dBm"
                : waitingForSamples(now);
        if (proximity.enabled(ControlDirection.UNLOCK)) {
            GalaxyUnlockProfiles.Choice effective = unlockPolicy.visit() == GalaxyProximityPolicy.Visit.WAITING
                    ? upcoming : unlockPolicy.sensitivity();
            details += "\n解锁方案 · " + effective.name() + " · " + effective.dbm() + " dBm";
            if (!effective.equals(upcoming)) details += "\n下次方案 · " + upcoming.name() + " · " + upcoming.dbm() + " dBm";
        }
        proximity.showStatus(session, status, details);
    }

    private static String actionLabel(ControlDirection direction) {
        return direction == ControlDirection.UNLOCK ? "靠近自动解锁" : "离开自动上锁";
    }

    private void stopWithReason(String reason) {
        stopScan();
        if (proximity.current(session)) {
            proximity.ended(session, reason);
            app.note("银河自动车锁监测已停止", reason, true);
        }
        stopSelf();
    }

    @SuppressLint("MissingPermission")
    private void stopScan() {
        main.removeCallbacks(tick);
        if (keyLinkRegistered) {
            unregisterReceiver(keyLinkReceiver);
            keyLinkRegistered = false;
        }
        if (connectedRssi != null) connectedRssi.stop();
        if (location != null) location.stop();
        ScanCallback old = callback;
        callback = null;
        observed = null;
        waitingReason = "";
        if (scanner != null && old != null) {
            try {
                scanner.stopScan(old);
            } catch (SecurityException | IllegalStateException unavailable) {
                // Revocation and Bluetooth shutdown also end the scan in the system.
            }
        }
        scanner = null;
        adapter = null;
    }

    @Override public void onDestroy() {
        stopScan();
        if (proximity != null) proximity.ended(session, "监测已停止");
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
