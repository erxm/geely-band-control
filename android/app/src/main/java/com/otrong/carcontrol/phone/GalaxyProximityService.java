package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import java.time.LocalDateTime;

/** Keeps the user-started, filtered proximity engine active while the phone is locked. */
public final class GalaxyProximityService extends Service {
    static final String SESSION = "session";
    private static final String STOP = "com.otrong.carcontrol.phone.STOP_GALAXY_PROXIMITY";
    private static final String CHANNEL = "galaxy_proximity";
    private static final int NOTICE_ID = 5;
    private static final long TICK_MS = 500;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::evaluate;
    private final CarProximityEngine engine = new CarProximityEngine();
    private GarageApp app;
    private GalaxyProximity proximity;
    private GalaxyProximity.Binding selected;
    private CapabilityPack capabilityPack = GalaxyCapabilityPack.INSTANCE;
    private CarTransport transport;
    private long session;
    private long lastEvaluatedAt;
    private boolean scanning;
    private GalaxyUnlockLocation location;
    private boolean locationForeground;
    private boolean triedLocationForeground;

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
        if (session == requested && scanning) return START_NOT_STICKY;
        stopScan();
        proximity = loaded;
        ModuleRegistry.CarKey keyModule = ModuleRegistry.CarKey.forBrand(app.brand);
        capabilityPack = keyModule != null ? keyModule.capabilityPack() : GalaxyCapabilityPack.INSTANCE;
        transport = keyModule != null ? keyModule.openTransport() : new BleCarTransport();
        session = requested;
        selected = proximity.binding();
        location = new GalaxyUnlockLocation(this);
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
            startScan();
        }
        return START_NOT_STICKY;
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

    private void startScan() {
        engine.syncSettings(proximity.revision(), SystemClock.elapsedRealtime());
        scanning = true;
        transport.start(this, selected.address(), new CarTransport.Listener() {
            @Override public void onSample(CarTransport.Sample sample) {
                if (!scanning || !proximity.current(session)) return;
                boolean unlockEnabled = proximity.enabled(ControlDirection.UNLOCK);
                engine.recordSample(sample, proximity.revision(), unlockEnabled,
                        () -> proximity.unlockProfiles().choose(location.current(), LocalDateTime.now()));
                long now = sample.nowElapsedMs();
                GalaxyProximityPolicy.Proposal proposal = engine.nextProposal(now);
                // A scan callback can arrive while periodic Handler work is delayed by sleep.
                if (proposal != null && (proposal != engine.observed() || now - lastEvaluatedAt >= TICK_MS)) {
                    main.removeCallbacks(tick);
                    evaluate();
                }
            }

            @Override public void onAclStateChanged(String address, boolean connected) {
                if (!scanning || !proximity.current(session)) return;
                engine.setAclConnected(connected);
                if (connected && engine.observed() != null) {
                    main.removeCallbacks(tick);
                    main.post(tick);
                }
            }

            @Override public void onError(String reason) {
                if (scanning) stopWithReason(reason);
            }
        });
        if (scanning) {
            app.note("银河自动车锁监测已启动", "等待已绑定钥匙的蓝牙样本", false);
            evaluate();
        }
    }

    private void updateLocation() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !proximity.enabled(ControlDirection.UNLOCK)
                || !proximity.unlockProfiles().hasPlaces()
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
        location.startIfAvailable();
    }

    private void selectUnlockProfile() {
        if (proximity.enabled(ControlDirection.UNLOCK)) {
            engine.selectUnlockProfile(() -> proximity.unlockProfiles().choose(location.current(), LocalDateTime.now()));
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
        if (transport instanceof BleCarTransport ble && !ble.isBluetoothEnabled(this)) {
            stopWithReason("手机蓝牙已关闭");
            return;
        }
        engine.syncSettings(proximity.revision(), lastEvaluatedAt);
        updateLocation();
        selectUnlockProfile();
        GalaxyProximityPolicy.Proposal proposal = engine.nextProposal(lastEvaluatedAt);
        GalaxyProximityPolicy.Proposal previous = engine.observed();
        String cancelledReason = engine.observeProposal(proposal);
        if (!cancelledReason.isEmpty() && previous != null) {
            app.note(actionLabel(previous.direction()) + "已取消", cancelledReason + " · 距离证据已变化或已超时", true);
        }
        if (proposal == null) {
            GalaxyProximityPolicy displayed = engine.displayedPolicy(proximity.enabled(ControlDirection.LOCK));
            showStatus(switch (displayed.visit()) {
                case WAITING -> "等待已绑定钥匙的连续样本";
                case AWAY -> "已确认远场，等待靠近";
                case NEAR -> "已确认近场，观察离开";
                case LEFT -> "已确认离开，等待下一轮";
            });
        } else if (!proximity.enabled(proposal.direction())
                || !capabilityPack.supportsProximity(CarAction.LOCK, proposal.direction())) {
            engine.consumeProposal(proposal.direction());
        } else {
            evaluateProposal(proposal);
        }
        if (proximity.current(session)) main.postDelayed(tick, TICK_MS);
    }

    private void evaluateProposal(GalaxyProximityPolicy.Proposal proposal) {
        ControlDirection direction = proposal.direction();
        GalaxyProximityPolicy policy = engine.activePolicy(direction);
        if (direction == ControlDirection.UNLOCK && !policy.sensitivity().activeAt(LocalDateTime.now())) {
            engine.consumeProposal(direction);
            app.note("靠近自动解锁未点按", "本次档位已过启用时段，下一次靠近重新选档", false);
            return;
        }
        if (!transport.isConnected(this, selected.address()) && !engine.aclConnected()) {
            waitFor(direction, "等待系统复核同一已配对钥匙连接");
            return;
        }
        GalaxyWidgets.PhoneLockCheck check = app.actions.checkGalaxyProximityLock(selected, direction);
        if (check.needsRefresh()) {
            long timeoutMs = capabilityPack.policy().refreshFallbackTimeoutMs();
            if (engine.isRefreshTimedOut(lastEvaluatedAt, timeoutMs)) {
                engine.consumeProposal(direction);
                String note = "未点按 · 等待官方卡片刷新超时";
                app.note(actionLabel(direction), note, true);
                showStatus(note);
                return;
            }
            waitFor(direction, "等待官方卡片返回新鲜车况");
            if (engine.beginRefreshIfNeeded(lastEvaluatedAt)) {
                app.actions.refresh((state, note) -> {
                    if (proximity.current(session) && engine.observed() == proposal) {
                        app.note(actionLabel(direction) + "请求刷新", note, !"refreshed".equals(state));
                        main.removeCallbacks(tick);
                        main.post(tick);
                    }
                });
            }
            return;
        }
        ActionRouter.DispatchResult result = check.target() == null
                ? new ActionRouter.DispatchResult("blocked", check.reason())
                : app.actions.executeGalaxyProximityLock(selected, direction, () -> engine.isProposalValid(
                        direction, proximity.revision(), SystemClock.elapsedRealtime(), proposal, LocalDateTime.now()));
        engine.consumeProposal(direction);
        String note = switch (result.state()) {
            case "dispatched" -> "已点按官方小组件，等待锁态回读";
            case "blocked" -> "未点按 · " + result.note();
            default -> result.note();
        };
        app.note(actionLabel(direction), note, "blocked".equals(result.state()) || "unknown".equals(result.state()));
        showStatus(note);
        if ("unknown".equals(result.state())) stopWithReason("点按结果未知，请核对实车后重新开始监测");
    }

    private void waitFor(ControlDirection direction, String reason) {
        engine.setWaitingReason(reason);
        showStatus(actionLabel(direction) + " · " + reason);
    }

    private void showStatus(String status) {
        proximity.updateTransitions(session, engine.recentTransitions());
        proximity.showStatus(session, engine.formatStatus(status,
                proximity.enabled(ControlDirection.UNLOCK), SystemClock.elapsedRealtime()));
    }

    private static String actionLabel(ControlDirection direction) {
        return direction == ControlDirection.UNLOCK ? "靠近自动解锁" : "离开自动上锁";
    }

    private void stopWithReason(String reason) {
        stopScan();
        if (proximity != null && proximity.current(session)) {
            proximity.ended(session, reason);
            app.note("银河自动车锁监测已停止", reason, true);
        }
        stopSelf();
    }

    private void stopScan() {
        main.removeCallbacks(tick);
        if (proximity != null && session != 0) {
            proximity.updateTransitions(session, engine.recentTransitions());
        }
        scanning = false;
        if (location != null) location.stop();
        if (transport != null) transport.stop(this);
        engine.reset();
    }

    @Override public void onDestroy() {
        stopScan();
        if (proximity != null) proximity.ended(session, "监测已停止");
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
