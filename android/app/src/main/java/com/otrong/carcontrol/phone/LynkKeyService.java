package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothManager;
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
import android.os.PowerManager;
import android.os.SystemClock;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.Objects;

/** Observes the enrolled BLE device and uses the reviewed top widget for automatic actions. */
public final class LynkKeyService extends Service {
    private static final String CHANNEL = "lynk_key_monitor";
    private static final String WINDOW = "com.otrong.carcontrol.phone.LYNK_KEY_WINDOW";
    private static final String STOP = "com.otrong.carcontrol.phone.LYNK_KEY_STOP";
    private static final int NOTICE_ID = 6108;
    private static final long RANGE_WAKE_MS = 30_000L;
    private static final String CONNECTION = "connection";
    private static final GalaxyProximityPolicy.Tuning TUNING = new GalaxyProximityPolicy.Tuning(
            4_000L, 3_000L, 1_000L, 2_500L, 6_000L, 3_500L, 6_000L, 3, -85);

    private final Handler main = new Handler(Looper.getMainLooper());
    private final BleCarTransport transport = new BleCarTransport();
    private final Runnable tick = this::tick;
    private final GalaxyKeyScanHealthPolicy.StartBudget scanBudget = new GalaxyKeyScanHealthPolicy.StartBudget();
    private final KeyRangingWindow window = new KeyRangingWindow();
    private PendingIntent windowAlarm;
    private Instant scheduledWake;
    private LynkKeyBroadcast broadcast;
    private LynkOfficialWake officialWake;
    private final LynkWakeVisit wakeVisit = new LynkWakeVisit();
    private CarProximityEngine broadcastDistance;
    private long lastBroadcastUi = -1;
    private boolean observingClock;
    private final BroadcastReceiver clockChanged = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            window.invalidate();
            scheduleNow();
        }
    };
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
        if (run == selected) {
            if (WINDOW.equals(intent.getAction())) scheduleNow();
            return START_NOT_STICKY;
        }
        if (startMonitoring(selected)) tick();
        return START_NOT_STICKY;
    }

    @android.annotation.TargetApi(Build.VERSION_CODES.S)
    private boolean startMonitoring(LynkKeyAutomation.Run selected) {
        boolean preserveManualOverride = run != null && run.address().equals(selected.address())
                && (manualOverride || manualDispatchSeq != app.actions.nonProximityDispatchSeq());
        endRanging();
        run = selected;
        try {
            startForeground(NOTICE_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } catch (SecurityException | IllegalStateException unavailable) {
            stop("系统未能启动领克钥匙监测");
            return false;
        }
        engine = new CarProximityEngine(TUNING);
        broadcastDistance = new CarProximityEngine(TUNING);
        long now = SystemClock.elapsedRealtime();
        engine.syncSettings(run.id(), now);
        broadcastDistance.syncSettings(run.id(), now);
        broadcast = new LynkKeyBroadcast(this, transport, scanBudget, app.lynkKey, selected);
        lastBroadcastUi = -1;
        officialWake = new LynkOfficialWake(this, main, state -> {
            if (state == LynkOfficialWake.State.IDLE || !app.lynkKey.current(selected)) return;
            boolean problem = switch (state) {
                case UNAVAILABLE, BLOCKED, TIMEOUT, DISCONNECTED -> true;
                default -> false;
            };
            app.appendEvent("领克官方钥匙唤醒", state.label, problem);
            publishStatus(SystemClock.elapsedRealtime());
        });
        wakeVisit.reset();
        window.invalidate();
        windowAlarm = PendingIntent.getService(this, NOTICE_ID, new Intent(this, LynkKeyService.class)
                .setAction(WINDOW).putExtra(LynkKeyAutomation.RUN_ID, selected.id()),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        profiles = app.lynkKey.unlockProfiles();
        location = new GalaxyUnlockLocation(this);
        sameVehicle = false;
        manualOverride = preserveManualOverride;
        manualDispatchSeq = app.actions.nonProximityDispatchSeq();
        lastAction = "";
        connectedRssi = new GalaxyConnectedRssi(this, main, selected.address(), (rssi, at) -> {
            if (app.lynkKey.current(selected) && run == selected) record(rssi, at);
        });
        PowerManager power = getSystemService(PowerManager.class);
        if (power != null) {
            rangingWake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketCar:LynkKeyRanging");
            rangingWake.setReferenceCounted(false);
        }
        try {
            var clockFilter = new IntentFilter(Intent.ACTION_TIME_CHANGED);
            clockFilter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
            registerReceiver(clockChanged, clockFilter);
            observingClock = true;
            app.lynkKey.setMonitorObserver(this::scheduleNow);
            transport.observeConnection(this, run.address(), connected -> {
                if (!app.lynkKey.current(selected)) return;
                if (!connected) loseConnection(SystemClock.elapsedRealtime());
                scheduleNow();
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

    private void scheduleNow() {
        if (officialWake != null && !app.lynkKey.allowsOfficialWake()) {
            officialWake.cancel();
            wakeVisit.reset();
        }
        main.removeCallbacks(tick);
        main.post(tick);
    }

    private void tick() {
        if (!app.lynkKey.current(run)) return;
        if (GalaxyKeyScan.missingPermissions(this).length != 0) {
            stop("附近设备权限已关闭，监测已停止");
            return;
        }
        var card = app.lynkKey.cardState();
        if (card == LynkKeyAutomation.CardState.NEEDS_REVIEW || card == LynkKeyAutomation.CardState.UNAUTHORIZED) {
            app.lynkKey.revokeWidget();
            return;
        }
        ZonedDateTime time = ZonedDateTime.now();
        window.update(time, run.unlock(), run.lock(), profiles);
        if (!Objects.equals(scheduledWake, window.wake())) {
            scheduledWake = window.wake();
            var alarms = getSystemService(AlarmManager.class);
            if (scheduledWake == null) alarms.cancel(windowAlarm);
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, scheduledWake.toEpochMilli(), windowAlarm);
        }
        advance();
        main.removeCallbacks(tick);
        if (!app.lynkKey.current(run)) return;
        long delay = sameVehicle ? 800L : GalaxyKeyPowerSavePolicy.IDLE_TICK_INTERVAL_MS;
        main.postDelayed(tick, window.nextDelay(time.toInstant(), delay));
    }

    private void record(int rssi, long at) {
        if (!app.lynkKey.current(run) || !sameVehicle || !app.lynkKey.matchesWidget()
                || !run.lock() && !profiles.canUnlockAt(LocalDateTime.now())) return;
        long now = SystemClock.elapsedRealtime();
        engine.syncUnlockSelection(profiles.selectionRevision());
        var choice = run.unlock() ? profiles.choose(location.current(), LocalDateTime.now()) : null;
        if (choice == null && engine.upcoming() != null) engine.selectUnlockProfile(() -> null);
        var sample = new CarTransport.Sample(run.address(), rssi, at, now, CONNECTION);
        if (engine.recordSample(sample, run.lock(), choice != null, () -> choice)) {
            if (broadcast.state() != GalaxyProximity.ScanState.CONNECTED) {
                broadcast.pause(GalaxyProximity.ScanState.CONNECTED);
                broadcastDistance.resetRanging(now);
            }
            evaluate(now);
        }
    }

    private void recordBroadcast(CarTransport.Sample sample) {
        long now = SystemClock.elapsedRealtime();
        if (!app.lynkKey.current(run) || !app.lynkKey.matchesWidget() || sameVehicle && engine.sampleFresh(now)) return;
        ZonedDateTime time = ZonedDateTime.now();
        window.update(time, run.unlock(), run.lock(), profiles);
        if (window.phase() == KeyRangingWindow.Phase.PAUSED) return;
        var choice = run.unlock() ? profiles.choose(location.current(), time.toLocalDateTime()) : null;
        broadcastDistance.syncUnlockSelection(profiles.selectionRevision());
        if (choice == null && broadcastDistance.upcoming() != null) broadcastDistance.selectUnlockProfile(() -> null);
        // Keep passive observations separate from the engine that proposes vehicle actions.
        if (!broadcastDistance.recordSample(sample, run.lock(), choice != null, () -> choice)) return;
        broadcast.accepted(sample.atElapsedMs());
        boolean allowWake = window.phase() == KeyRangingWindow.Phase.ACTIVE && run.unlock() && choice != null
                && app.lynkKey.allowsOfficialWake() && !manualOverride
                && manualDispatchSeq == app.actions.nonProximityDispatchSeq()
                && choice.activeAt(time.minus(now - sample.atElapsedMs(), java.time.temporal.ChronoUnit.MILLIS).toLocalDateTime());
        if (wakeVisit.observe(allowWake, sameVehicle || transport.aclConnected(), sample.rssi(), sample.atElapsedMs(), now)
                && !boundPeerConnected() && !vehicleDriving()) {
            officialWake.request();
        }
        if (lastBroadcastUi < 0 || now - lastBroadcastUi >= GalaxyKeyPowerSavePolicy.NORMAL_CONNECTED_RSSI_INTERVAL_MS) {
            lastBroadcastUi = now;
            publishStatus(now);
        }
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
        if ((sameVehicle || broadcastDistance.sampleFresh(SystemClock.elapsedRealtime()))
                && profiles.hasActivePlaces(LocalDateTime.now())) location.startIfAvailable();
        else location.stop();
    }

    @SuppressLint("MissingPermission")
    private void advance() {
        long now = SystemClock.elapsedRealtime();
        boolean active = window.phase() == KeyRangingWindow.Phase.ACTIVE;
        if (!app.lynkKey.matchesWidget() || window.phase() == KeyRangingWindow.Phase.PAUSED) {
            app.lynkKey.clearObservation();
            officialWake.cancel();
            wakeVisit.reset();
            if (sameVehicle || connectedRssi.measuring()) loseConnection(now);
            broadcast.pause(GalaxyProximity.ScanState.PAUSED);
            broadcastDistance.resetRanging(now);
            location.stop();
            publishStatus(now);
            return;
        }
        if (!active) {
            if (sameVehicle || connectedRssi.measuring()) loseConnection(now);
            if (app.lynkKey.verifiedAddress(run.address())) broadcast.update(now, true, this::recordBroadcast);
            else broadcast.pause(GalaxyProximity.ScanState.PAUSED);
            location.stop();
            publishStatus(now);
            return;
        }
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
        if (verified && engine.sampleFresh(now)) broadcast.pause(GalaxyProximity.ScanState.CONNECTED);
        else if (snapshot.state() == CarKeyConnections.State.BLUETOOTH_OFF) broadcast.pause(GalaxyProximity.ScanState.PAUSED);
        else if (app.lynkKey.verifiedAddress(run.address())) broadcast.update(now, false, this::recordBroadcast);
        else broadcast.pause(GalaxyProximity.ScanState.PAUSED);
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
        publishStatus(now);
    }

    private void publishStatus(long now) {
        boolean connectedSample = sameVehicle && engine.sampleFresh(now);
        boolean fresh = connectedSample || broadcastDistance.sampleFresh(now);
        CarProximityEngine display = connectedSample ? engine : broadcastDistance;
        LocalDateTime time = LocalDateTime.now();
        boolean unlockInWindow = run.unlock() && profiles.canUnlockAt(time);
        var signal = fresh ? BluetoothKeyDisplay.signal(display, now, connectedSample, unlockInWindow, run.lock()) : null;
        var choice = run.unlock() ? profiles.choose(location.current(), time) : null;
        String status;
        if (window.phase() == KeyRangingWindow.Phase.PAUSED) {
            status = window.wake() == null ? "暂无启用的解锁时段" : "等待下一解锁时段";
        } else if (window.phase() == KeyRangingWindow.Phase.PREPARING) {
            status = "解锁时段即将开始 · 正在提前扫描";
        } else if (sameVehicle && !app.lynkKey.verifiedAddress(run.address())) {
            status = "同名车机已恢复测距，请在「钥匙设置 → 核对车机」核对新的地址";
        } else if (fresh) {
            status = BluetoothKeyDisplay.distanceStatus(display, now, run.lock(), unlockInWindow);
        } else if (sameVehicle) {
            status = "已核对本车，等待连接态距离信号";
        } else {
            status = app.lynkKey.cardState() == LynkKeyAutomation.CardState.LOADING
                    ? "等待顶部小组件加载车辆信息" : (waitingReason.isEmpty() ? "息屏监测中，等待本车钥匙连接" : waitingReason);
        }
        String profile = BluetoothKeyDisplay.unlockMatchStatus(run.unlock(), profiles, choice, location, this, time);
        StringBuilder details = new StringBuilder(status).append("\n解锁方案 · ").append(profile);
        if (app.lynkKey.allowsOfficialWake() && officialWake.state() != LynkOfficialWake.State.IDLE) {
            details.append("\n官方唤醒 · ").append(officialWake.state().label);
        }
        if (sameVehicle || fresh) details.append("\n蓝牙链路 · ")
                .append(sameVehicle ? "已检测到本车蓝牙连接" : "等待已核对的本车连接");
        if (!broadcast.error().isEmpty()) details.append('\n').append(broadcast.error());
        var effective = display.effectiveUnlockProfile();
        if (run.unlock() && effective != null && !effective.equals(choice)) {
            details.append("\n本轮使用 · ").append(BluetoothKeyDisplay.profileLabel(effective));
        }
        if (!lastAction.isEmpty()) details.append('\n').append(lastAction);
        app.lynkKey.report(run, details.toString(), broadcast.state(), signal,
                engine.recentTransitions(), broadcastDistance.recentTransitions());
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
        if (app != null) app.lynkKey.setMonitorObserver(null);
        if (windowAlarm != null) {
            getSystemService(AlarmManager.class).cancel(windowAlarm);
            windowAlarm = null;
        }
        scheduledWake = null;
        if (observingClock) {
            unregisterReceiver(clockChanged);
            observingClock = false;
        }
        if (officialWake != null) officialWake.cancel();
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
