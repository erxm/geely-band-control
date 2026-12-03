package com.otrong.carcontrol.phone;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import java.time.LocalDateTime;
import java.util.Objects;

/** Observes the enrolled BLE device and uses the reviewed top widget for automatic actions. */
public final class LynkKeyService extends Service {
    private static final String CHANNEL = "lynk_key_monitor";
    private static final String STOP = "com.otrong.carcontrol.phone.LYNK_KEY_STOP";
    private static final int NOTICE_ID = 6108;
    private static final long RANGE_WAKE_MS = 30_000L;
    private static final String CONNECTION = "connection";
    private static final GalaxyProximityPolicy.Tuning TUNING = new GalaxyProximityPolicy.Tuning(
            4_000L, 3_000L, 1_000L, 2_500L, 6_000L, 3_500L, 6_000L, 3, -85);

    private final Handler main = new Handler(Looper.getMainLooper());
    private final BleCarTransport transport = new BleCarTransport();
    private final Runnable tick = this::tick;
    private GarageApp app;
    private LynkKeyAutomation.Run run;
    private GalaxyConnectedRssi connectedRssi;
    private CarProximityEngine engine;
    private GalaxyUnlockProfiles profiles;
    private GalaxyUnlockLocation location;
    private boolean locationForeground;
    private boolean triedLocationForeground;
    private PowerManager.WakeLock rangingWake;
    private String lastAction = "";
    private boolean sameVehicle;
    private String waitingReason = "";
    private boolean manualOverride;
    private long manualDispatchSeq;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        app = (GarageApp) getApplication();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        var selected = app.lynkKey.run();
        long request = intent == null ? -1 : intent.getLongExtra(LynkKeyAutomation.RUN_ID, -1);
        if (selected == null || request != selected.id() || !app.lynkKey.current(selected)) {
            if (run == null) stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (STOP.equals(intent.getAction())) {
            stop("领克钥匙监测已停止");
            return START_NOT_STICKY;
        }
        if (run == selected) return START_NOT_STICKY;
        if (startMonitoring(selected)) tick();
        return START_NOT_STICKY;
    }

    @android.annotation.TargetApi(Build.VERSION_CODES.S)
    private boolean startMonitoring(LynkKeyAutomation.Run selected) {
        endRanging();
        run = selected;
        try {
            startForeground(NOTICE_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } catch (SecurityException | IllegalStateException unavailable) {
            stop("系统未能启动领克钥匙监测");
            return false;
        }
        engine = new CarProximityEngine(TUNING);
        engine.syncSettings(run.id(), SystemClock.elapsedRealtime());
        profiles = app.lynkKey.unlockProfiles();
        location = new GalaxyUnlockLocation(this);
        sameVehicle = false;
        manualOverride = false;
        manualDispatchSeq = app.actions.nonProximityDispatchSeq();
        lastAction = "";
        updateLocation();
        connectedRssi = new GalaxyConnectedRssi(this, main, selected.address(), (rssi, at) -> {
            if (app.lynkKey.current(selected) && run == selected) record(rssi, at);
        });
        PowerManager power = getSystemService(PowerManager.class);
        if (power != null) {
            rangingWake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketCar:LynkKeyRanging");
            rangingWake.setReferenceCounted(false);
        }
        try {
            transport.observeConnection(this, run.address(), connected -> {
                if (!app.lynkKey.current(selected)) return;
                if (connected) advance();
                else loseConnection(SystemClock.elapsedRealtime());
            });
        } catch (SecurityException | IllegalStateException unavailable) {
            stop("请检查附近设备权限后重新启动监测");
            return false;
        }
        return app.lynkKey.current(run);
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private Notification notification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "领克钥匙息屏监测", NotificationManager.IMPORTANCE_LOW));
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent stop = PendingIntent.getService(this, NOTICE_ID, new Intent(this, LynkKeyService.class)
                .setAction(STOP).putExtra(LynkKeyAutomation.RUN_ID, run.id()), flags);
        PendingIntent open = PendingIntent.getActivity(this, NOTICE_ID, new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP), flags);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_garage)
                .setContentTitle("领克钥匙息屏监测").setContentText("监测已核对的本车，通过首页顶部小组件控锁")
                .setContentIntent(open).setOngoing(true).setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_garage), "停止监测", stop).build())
                .build();
    }

    private void tick() {
        if (!app.lynkKey.current(run)) return;
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            stop("附近设备权限已关闭，监测已停止");
            return;
        }
        var card = app.lynkKey.cardState();
        if (card == LynkKeyAutomation.CardState.NEEDS_REVIEW || card == LynkKeyAutomation.CardState.UNAUTHORIZED) {
            app.lynkKey.revokeWidget();
            return;
        }
        advance();
        main.removeCallbacks(tick);
        if (!app.lynkKey.current(run)) return;
        main.postDelayed(tick, 800L);
    }

    private void record(int rssi, long at) {
        if (!app.lynkKey.current(run) || !sameVehicle) return;
        long now = SystemClock.elapsedRealtime();
        engine.syncUnlockSelection(profiles.selectionRevision());
        var choice = run.unlock() ? profiles.choose(location.current(), LocalDateTime.now()) : null;
        if (choice == null && engine.upcoming() != null) engine.selectUnlockProfile(() -> null);
        var sample = new CarTransport.Sample(run.address(), rssi, at, now, CONNECTION);
        if (engine.recordSample(sample, run.lock(), choice != null, () -> choice)) evaluate(now);
    }

    @SuppressLint("MissingPermission")
    private void updateLocation() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !run.unlock()
                || !profiles.hasEnabledPlaces() || !GalaxyUnlockLocation.allowed(this)) {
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
        if (sameVehicle && profiles.hasActivePlaces(LocalDateTime.now())) location.startIfAvailable();
        else location.stop();
    }

    @SuppressLint("MissingPermission")
    private void advance() {
        long now = SystemClock.elapsedRealtime();
        var snapshot = CarKeyConnections.read(this);
        var match = app.lynkKey.checkAddress(snapshot, now);
        waitingReason = match == LynkKeyLink.Match.CHECKING_NAME ? "正在复核同名车机的连接"
                : app.lynkKey.candidate(snapshot).state().lynkHint();
        if (match == LynkKeyLink.Match.RESTORED) {
            // Discard pending proposals, callbacks and distance samples from the previous address.
            if (startMonitoring(app.lynkKey.run())) main.post(tick);
            return;
        }
        boolean verified = match == LynkKeyLink.Match.BOUND;
        if (sameVehicle && !verified) loseConnection(now);
        if (!sameVehicle && verified) {
            app.lynkKey.verifyCurrentOfficialPeer();
            keepAwakeForRanging();
        }
        sameVehicle = verified;
        engine.observeBoundLink(verified ? GalaxyKeyAcl.GattState.PRESENT : GalaxyKeyAcl.GattState.ABSENT, now);
        updateLocation();
        engine.syncUnlockSelection(profiles.selectionRevision());
        BluetoothManager bluetooth = getSystemService(BluetoothManager.class);
        connectedRssi.update(bluetooth == null ? null : bluetooth.getAdapter(), now, verified,
                this::boundPeerConnected);
        evaluate(now);
    }

    private boolean boundPeerConnected() {
        return transport.isConnected(this, run.address());
    }

    private void loseConnection(long now) {
        sameVehicle = false;
        engine.setAclConnected(false, now);
        engine.resetRanging(now);
        connectedRssi.stop();
        releaseWake();
    }

    private void evaluate(long now) {
        if (manualDispatchSeq != app.actions.nonProximityDispatchSeq()) {
            manualDispatchSeq = app.actions.nonProximityDispatchSeq();
            manualOverride = true;
            engine.consumeProposal(ControlDirection.UNLOCK);
            engine.consumeProposal(ControlDirection.LOCK);
        }
        var displayPolicy = engine.activePolicy(run.lock() ? ControlDirection.LOCK : ControlDirection.UNLOCK);
        if (manualOverride && displayPolicy.visit() == GalaxyProximityPolicy.Visit.AWAY) manualOverride = false;
        var proposal = engine.nextProposal(now);
        engine.observeProposal(proposal);
        if (proposal != null) evaluateProposal(proposal, now);
        String status;
        if (sameVehicle && !app.lynkKey.verifiedAddress(run.address())) {
            status = "同名车机已恢复测距。要在新地址自动控锁，请停止监测后点「核对本车」";
        } else if (sameVehicle && engine.sampleFresh(now) && displayPolicy.signalBand() != null) {
            status = "已核对本车 · " + displayPolicy.signalBand().label;
        } else if (sameVehicle) {
            status = "已核对本车，等待连接态距离信号";
        } else {
            status = app.lynkKey.cardState() == LynkKeyAutomation.CardState.LOADING
                    ? "等待顶部小组件加载车辆信息" : (waitingReason.isEmpty() ? "息屏监测中，等待本车钥匙连接" : waitingReason);
        }
        if (run.unlock()) {
            var choice = profiles.choose(location.current(), LocalDateTime.now());
            status += "\n" + (choice == null ? "当前地点或时段未命中解锁方案" : "解锁方案 · " + choice.name() + " · " + choice.dbm() + " dBm");
        }
        app.lynkKey.report(run, lastAction.isEmpty() ? status : status + "\n" + lastAction);
    }

    private void evaluateProposal(GalaxyProximityPolicy.Proposal proposal, long now) {
        ControlDirection direction = proposal.direction();
        if (manualOverride || direction == ControlDirection.UNLOCK
                && (engine.unlockPathChosenThisApproach() || !unlockChoiceStillMatches())) {
            engine.consumeProposal(direction);
            return;
        }
        if (!sameVehicle || !app.lynkKey.verifiedAddress(run.address())) return;
        String action = direction == ControlDirection.UNLOCK ? "靠近解锁" : "离开闭锁";
        if (vehicleDriving()) {
            engine.consumeProposal(direction);
            reportAction(action, new ActionRouter.DispatchResult("blocked", "车辆显示行驶中，已跳过"));
            return;
        }
        var result = app.actions.executeLynkAutoLock(run, direction,
                () -> eligible(direction) && engine.isProposalValid(direction, run.id(), SystemClock.elapsedRealtime(),
                        proposal, LocalDateTime.now()));
        if ("waiting".equals(result.state())) return;
        if ("refresh".equals(result.state()) && !engine.isRefreshTimedOut(now, CarProximityEngine.DEFAULT_REFRESH_TIMEOUT_MS)) {
            if (engine.beginRefreshIfNeeded(now)) app.actions.refresh((state, note) -> {});
            return;
        }
        engine.consumeProposal(direction);
        if ("dispatched".equals(result.state()) && direction == ControlDirection.UNLOCK) engine.markUnlocked();
        reportAction(action, result);
    }

    private boolean unlockChoiceStillMatches() {
        var now = LocalDateTime.now();
        var choice = engine.activePolicy(ControlDirection.UNLOCK).sensitivity();
        return engine.unlockSelectionRevision() == profiles.selectionRevision()
                && choice.activeAt(now) && Objects.equals(choice, profiles.choose(location.current(), now));
    }

    private boolean eligible(ControlDirection direction) {
        long now = SystemClock.elapsedRealtime();
        return app.lynkKey.current(run) && run.enabled(direction) && !manualOverride
                && sameVehicle && engine.sampleFresh(now) && !vehicleDriving()
                && (direction == ControlDirection.LOCK || unlockChoiceStillMatches())
                && app.lynkKey.connectedForControl(run);
    }

    private boolean vehicleDriving() {
        var readings = app.widgets == null ? null : app.widgets.read();
        long now = System.currentTimeMillis();
        return readings != null && readings.updatedAt() > 0 && now >= readings.updatedAt()
                && now - readings.updatedAt() <= 45_000L && readings.motion().contains("行驶");
    }

    private void reportAction(String action, ActionRouter.DispatchResult result) {
        lastAction = action + " · " + result.note();
        app.appendEvent(action, result.note(), !("dispatched".equals(result.state()) || "satisfied".equals(result.state())));
    }

    private void keepAwakeForRanging() {
        if (rangingWake != null && !rangingWake.isHeld()) rangingWake.acquire(RANGE_WAKE_MS);
    }

    private void releaseWake() {
        if (rangingWake != null && rangingWake.isHeld()) rangingWake.release();
    }

    private void stop(String status) {
        endRanging();
        app.lynkKey.finished(run, status);
        stopSelf();
    }

    private void endRanging() {
        main.removeCallbacks(tick);
        if (location != null) location.stop();
        locationForeground = false;
        triedLocationForeground = false;
        transport.stop(this);
        if (connectedRssi != null) connectedRssi.stop();
        releaseWake();
    }

    @Override public void onDestroy() {
        endRanging();
        if (app != null) app.lynkKey.finished(run, "领克钥匙监测已停止");
        super.onDestroy();
    }
}
