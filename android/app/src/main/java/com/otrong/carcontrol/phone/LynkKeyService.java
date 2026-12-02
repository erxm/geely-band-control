package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.ScanResult;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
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

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Set;

/** Observes Android BLE and the owner's active official key while the phone screen is off. */
public final class LynkKeyService extends Service implements CarTransport.Listener {
    private static final String CHANNEL = "lynk_key_monitor";
    private static final String STOP = "com.otrong.carcontrol.phone.LYNK_KEY_STOP";
    private static final String MIUI_SERVICE_CLASS = "com.ecarx.blekey.thirdadapter.service.MiuiService";
    private static final String MIUI_WAKE_ACTION = "com.geely.geometry.miuiservice.action";
    private static final int NOTICE_ID = 6108;
    private static final long RANGE_WAKE_MS = 30_000L;
    private static final String CONNECTION = "connection";
    private static final GalaxyProximityPolicy.Tuning TUNING = new GalaxyProximityPolicy.Tuning(
            4_000L, 3_000L, 1_000L, 2_500L, 6_000L, 3_500L, 6_000L, 3, -85);

    private final Handler main = new Handler(Looper.getMainLooper());
    private final BleCarTransport transport = new BleCarTransport();
    private final Runnable tick = this::tick;
    private final BroadcastReceiver screenOn = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) wakeOnScreenOn();
        }
    };
    private GarageApp app;
    private LynkKeyAutomation.Run run;
    private LynkKeyLink link;
    private GalaxyConnectedRssi connectedRssi;
    private CarProximityEngine engine;
    private GalaxyUnlockProfiles profiles;
    private GalaxyUnlockLocation location;
    private boolean locationForeground;
    private boolean triedLocationForeground;
    private PowerManager.WakeLock rangingWake;
    private String sampleSource = "";
    private String lastAction = "";
    private String wakeStatus = "";
    private long connectionSampleAt = -1;
    private ScanResult lastAdvertisement;
    private long lastAdvertisementAt;
    private long lastWakeAttemptAt;
    private boolean screenReceiverRegistered;
    private boolean sameVehicle;
    private boolean manualOverride;
    private LockRetry lockRetry;
    private long manualDispatchSeq;
    private boolean retryRefreshRequested;

    private record KeyConnection(boolean notification, boolean widget) {
        boolean verified() { return notification || widget; }
    }

    private record LockRetry(long sentElapsed, long sentWall, long manualSeq) {}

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
        if (startMonitoring(selected, false)) tick();
        return START_NOT_STICKY;
    }

    private boolean startMonitoring(LynkKeyAutomation.Run selected, boolean restoringAddress) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false;
        boolean keepLocationForeground = restoringAddress && locationForeground;
        boolean keepManualOverride = restoringAddress && manualOverride;
        endRanging();
        run = selected;
        if (!restoringAddress) {
            try {
                startForeground(NOTICE_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            } catch (SecurityException | IllegalStateException unavailable) {
                stop("系统未能启动领克钥匙监测");
                return false;
            }
        }
        link = new LynkKeyLink(run.address());
        engine = new CarProximityEngine(TUNING);
        engine.syncSettings(run.id(), SystemClock.elapsedRealtime());
        profiles = app.lynkKey.unlockProfiles();
        location = new GalaxyUnlockLocation(this);
        locationForeground = keepLocationForeground;
        connectionSampleAt = -1;
        sameVehicle = false;
        manualOverride = keepManualOverride;
        manualDispatchSeq = app.actions.nonProximityDispatchSeq();
        sampleSource = "";
        lastAction = restoringAddress ? "已恢复到核对过的同车地址" : "";
        updateLocation(SystemClock.elapsedRealtime());
        connectedRssi = new GalaxyConnectedRssi(this, main, run.address(), (rssi, at) -> {
            if (sameVehicle) {
                connectionSampleAt = at;
                record(rssi, at, CONNECTION);
            }
        });
        PowerManager power = getSystemService(PowerManager.class);
        if (power != null) {
            rangingWake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketCar:LynkKeyRanging");
            rangingWake.setReferenceCounted(false);
        }
        app.lynkKey.attach(run, this);
        if (run.unlock()) {
            registerReceiver(screenOn, new IntentFilter(Intent.ACTION_SCREEN_ON));
            screenReceiverRegistered = true;
        }
        transport.start(this, run.address(), this);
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
                .setContentTitle("领克钥匙息屏监测").setContentText("监测已绑定车辆，控车由领克 App 执行")
                .setContentIntent(open).setOngoing(true).setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_garage), "停止监测", stop).build())
                .build();
    }

    private void tick() {
        if (!app.lynkKey.current(run)) return;
        if (GalaxyKeyScan.missingPermissions(this).length != 0
                || !MiHomeNotificationListener.hasAccess(this) && !app.lynkKey.hasWidget()) {
            stop("监测已停止，请检查附近设备权限和通知使用权");
            return;
        }
        advance();
        main.removeCallbacks(tick);
        if (!app.lynkKey.current(run)) return;
        main.postDelayed(tick, 800L);
    }

    void noticeChanged() { if (app.lynkKey.current(run)) advance(); }

    @Override public void onAclStateChanged(String address, boolean connected) {
        if (!app.lynkKey.current(run)) return;
        long now = SystemClock.elapsedRealtime();
        engine.setAclConnected(connected, now);
        if (!connected) {
            loseConnection(now);
            return;
        }
        advance();
    }

    static boolean acceptsWakeAdvertisement(LynkKeyAutomation.Run run, CarTransport.Sample sample) {
        return run != null && run.unlock() && run.address().equals(sample.address())
                && sample.rssi() > -127 && sample.rssi() < 0
                && sample.atElapsedMs() > 0 && sample.atElapsedMs() <= sample.nowElapsedMs()
                && sample.nowElapsedMs() - sample.atElapsedMs() <= TUNING.sampleAgeMs();
    }

    static boolean permitsOfficialWake(LynkKeyAutomation.Run run, boolean allowed, GalaxyUnlockProfiles.Choice choice,
                                       LocalDateTime now) {
        return run != null && run.unlock() && allowed && choice != null && choice.activeAt(now);
    }

    @Override public void onAdvertisement(ScanResult result, CarTransport.Sample sample) {
        if (!app.lynkKey.current(run) || !acceptsWakeAdvertisement(run, sample)
                || sample.atElapsedMs() <= lastAdvertisementAt) return;
        long previousAdvertisementAt = lastAdvertisementAt;
        lastAdvertisement = result;
        lastAdvertisementAt = sample.atElapsedMs();
        long now = sample.nowElapsedMs();
        updateLocation(now);
        if (GalaxyKeyWakePolicy.shouldWakeOnBeacon(app.lynkKeyNotifications.ready(), transport.aclConnected(),
                sample.rssi(), previousAdvertisementAt, lastWakeAttemptAt, now)) {
            wakeOfficialKey(now);
        }
    }

    private void wakeOnScreenOn() {
        long now = SystemClock.elapsedRealtime();
        if (GalaxyKeyWakePolicy.shouldWakeOnScreenOn(app.lynkKey.current(run), app.lynkKeyNotifications.ready(),
                transport.aclConnected(), lastAdvertisementAt, lastWakeAttemptAt, now)) {
            wakeOfficialKey(now);
        }
    }

    private void wakeOfficialKey(long now) {
        if (!app.lynkKey.current(run) || lastAdvertisement == null || engine.unlockPathChosenThisApproach() || manualOverride
                || !app.voiceListenerConnected() || !MiHomeNotificationListener.hasAccess(this)
                || GalaxyKeyScan.missingPermissions(this).length != 0) return;
        var localNow = LocalDateTime.now();
        if (!permitsOfficialWake(run, app.lynkKey.allowsOfficialWake(), profiles.choose(location.current(), localNow), localNow)
                || transport.isConnected(this, run.address())) return;
        lastWakeAttemptAt = now;
        ComponentName service = new ComponentName(BrandConfig.LYNKCO.packageName, MIUI_SERVICE_CLASS);
        if (MiuiKeyService.start(this, service, MIUI_WAKE_ACTION, lastAdvertisement)) {
            engine.markOfficialWakeChosen(now);
            wakeStatus = "已请求唤醒领克 App，等待钥匙连接";
        } else {
            wakeStatus = "系统未能启动领克钥匙服务，等待领克 App 连接";
        }
    }

    @Override public void onSample(CarTransport.Sample sample) {
        if (!app.lynkKey.current(run) || !run.address().equals(sample.address())) return;
        if (sample.nowElapsedMs() - connectionSampleAt <= TUNING.sampleAgeMs() && connectionSampleAt >= 0) return;
        record(sample.rssi(), sample.atElapsedMs(), sample.source());
    }

    @Override public void onError(String reason) { stop("领克钥匙监测已停止：" + reason); }

    void manualAction() {
        if (!app.lynkKey.current(run) || engine == null) return;
        manualOverride = true;
        engine.consumeProposal(ControlDirection.UNLOCK);
        engine.consumeProposal(ControlDirection.LOCK);
        cancelRetry();
    }

    private void record(int rssi, long at, String source) {
        long now = SystemClock.elapsedRealtime();
        if (at <= 0 || at > now || now - at > TUNING.sampleAgeMs() || rssi <= -127 || rssi >= 0) return;
        if (!sampleSource.equals(source)) {
            engine.changeSampleSource();
            sampleSource = source;
        }
        updateLocation(now);
        engine.syncUnlockSelection(profiles.selectionRevision());
        var choice = run.unlock() ? profiles.choose(location.current(), LocalDateTime.now()) : null;
        if (choice == null && engine.upcoming() != null) engine.selectUnlockProfile(() -> null);
        var sample = new CarTransport.Sample(run.address(), rssi, at, now, source);
        engine.recordSample(sample, run.lock(), choice != null, () -> choice);
        evaluate(now);
    }

    private KeyConnection connection(long now) {
        var connected = BleCarTransport.connectedAddresses(this);
        var notices = app.lynkKeyNotifications;
        var ready = app.voiceListenerConnected() && MiHomeNotificationListener.hasAccess(this) ? notices.readyRevision() : null;
        String reportedAddress = ready == null ? "" : notices.readyDeviceAddress();
        boolean verifiedNotice = link.observe(connected, ready == null ? null : ready.key(), reportedAddress, now);
        boolean widgetLink = app.lynkKey.hasWidget() && LynkKeyLink.matchesWidgetConnection(
                run.address(), connected, transport.isBonded(run.address()), reportedAddress) && app.lynkKey.matchesWidget();
        return new KeyConnection(verifiedNotice, widgetLink);
    }

    @SuppressLint("MissingPermission")
    private void updateLocation(long now) {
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
        boolean nearby = engine.sampleFresh(now) || lastAdvertisementAt > 0 && now - lastAdvertisementAt <= TUNING.sampleAgeMs();
        if (profiles.hasActivePlaces(LocalDateTime.now()) && (nearby || sameVehicle)) location.startIfAvailable();
        else location.stop();
    }

    @SuppressLint("MissingPermission")
    private void advance() {
        long now = SystemClock.elapsedRealtime();
        if (restoreVehicleAddress(now)) return;
        boolean verified = connection(now).verified();
        if (sameVehicle && !verified) loseConnection(now);
        if (!sameVehicle && verified) {
            app.lynkKey.rememberBoundName(run);
            keepAwakeForRanging();
        }
        sameVehicle = verified;
        engine.observeBoundLink(verified ? GalaxyKeyAcl.GattState.PRESENT : GalaxyKeyAcl.GattState.ABSENT, now);
        updateLocation(now);
        engine.syncUnlockSelection(profiles.selectionRevision());
        BluetoothManager bluetooth = getSystemService(BluetoothManager.class);
        connectedRssi.update(bluetooth == null ? null : bluetooth.getAdapter(), now, verified,
                () -> transport.isConnected(this, run.address()));
        evaluate(now);
    }

    private boolean restoreVehicleAddress(long now) {
        if (!app.lynkKey.hasWidget() || GalaxyKeyScan.missingPermissions(this).length != 0) {
            link.clearNamedRecovery();
            return false;
        }
        var confirmed = app.lynkKey.confirmedAddresses(run.address());
        var notices = app.lynkKeyNotifications;
        boolean listening = app.voiceListenerConnected() && MiHomeNotificationListener.hasAccess(this);
        String reportedAddress = listening ? notices.readyDeviceAddress() : "";
        boolean reportedNewAddress = !reportedAddress.isEmpty() && !run.address().equalsIgnoreCase(reportedAddress);
        if (confirmed.size() < 2 && !reportedNewAddress) {
            link.clearNamedRecovery();
            return false;
        }
        Set<String> connected = BleCarTransport.connectedAddresses(this);
        String candidate = LynkKeyLink.restorableAddress(run.address(), confirmed, connected);
        if (candidate != null && LynkKeyLink.hasRecoveryProof(candidate, transport.isBonded(candidate), reportedAddress,
                listening && notices.identifies(candidate, System.currentTimeMillis()))) {
            return resumeAt(app.lynkKey.restoreAddress(run, candidate), false);
        }
        if (!reportedNewAddress || confirmed.stream().anyMatch(connected::contains)) {
            link.clearNamedRecovery();
            return false;
        }
        return recoverNamedAddress(reportedAddress, connected, now);
    }

    private boolean recoverNamedAddress(String candidate, Set<String> connected, long now) {
        if (!connected.contains(candidate) || !app.lynkKey.matchesWidget() || transport.isConnected(this, run.address())
                || !app.lynkKeyNotifications.identifies(candidate, System.currentTimeMillis())) {
            link.clearNamedRecovery();
            return false;
        }
        String saved = app.lynkKey.savedDeviceName();
        String original = BleCarTransport.bondedLeName(this, run.address());
        String observed = BleCarTransport.bondedLeName(this, candidate);
        if (saved.isEmpty() || !saved.equalsIgnoreCase(original) || !saved.equalsIgnoreCase(observed)) {
            link.clearNamedRecovery();
            return false;
        }
        boolean unique = connected.stream().noneMatch(peer -> !candidate.equals(peer)
                && saved.equalsIgnoreCase(BleCarTransport.bondedLeName(this, peer)));
        if (!link.observeNamedRecovery(candidate, connected, saved, observed, unique, true, now)) return false;
        return resumeAt(app.lynkKey.recoverNamedAddress(run, candidate), true);
    }

    private boolean resumeAt(LynkKeyAutomation.Run restored, boolean namedRecovery) {
        if (restored == null) return false;
        if (startMonitoring(restored, true)) {
            if (namedRecovery) lastAction = "已按领克钥匙和同名车机核对恢复连接";
            main.post(tick);
        }
        return true;
    }

    private void loseConnection(long now) {
        sameVehicle = false;
        connectionSampleAt = -1;
        wakeStatus = "";
        sampleSource = "";
        engine.resetRanging(now);
        cancelRetry();
        connectedRssi.stop();
        releaseWake();
    }

    private void evaluate(long now) {
        if (manualDispatchSeq != app.actions.nonProximityDispatchSeq()) {
            manualDispatchSeq = app.actions.nonProximityDispatchSeq();
            manualAction();
        }
        var displayPolicy = engine.activePolicy(run.lock() ? ControlDirection.LOCK : ControlDirection.UNLOCK);
        if (manualOverride && displayPolicy.visit() == GalaxyProximityPolicy.Visit.AWAY) manualOverride = false;
        var proposal = engine.nextProposal(now);
        engine.observeProposal(proposal);
        if (lockRetry != null) evaluateRetry(now);
        if (proposal != null) evaluateProposal(proposal, now);
        String status;
        if (sameVehicle && engine.sampleFresh(now) && CONNECTION.equals(sampleSource)
                && displayPolicy.signalBand() != null) {
            status = "已核对本车 · " + displayPolicy.signalBand().label;
        } else if (sameVehicle) {
            status = "已核对本车，等待连接态距离信号";
        } else if (!app.lynkKeyNotifications.ready()) {
            status = wakeStatus.isEmpty() ? "息屏监测中，等待领克 App 自动连接" : wakeStatus;
        } else {
            String reported = app.lynkKeyNotifications.readyDeviceAddress();
            status = reported.isEmpty() || run.address().equalsIgnoreCase(reported)
                    ? "领克钥匙已连接，等待核对已绑定车辆"
                    : "领克钥匙报告不同地址，请停止监测后重新核对本车";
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
        if (!sameVehicle || !CONNECTION.equals(sampleSource)) return;
        String action = direction == ControlDirection.UNLOCK ? "靠近解锁" : "离开闭锁";
        if (vehicleDriving()) {
            engine.consumeProposal(direction);
            reportAction(action, new ActionRouter.LynkAutoLockResult("blocked", "车辆显示行驶中，已跳过"));
            return;
        }
        long sentWall = System.currentTimeMillis();
        var result = app.actions.executeLynkAutoLock(run, direction, this::verifyNotice,
                () -> eligible(direction) && engine.isProposalValid(direction, run.id(), SystemClock.elapsedRealtime(),
                        proposal, LocalDateTime.now()), 0L);
        if ("waiting".equals(result.state())) return;
        if ("refresh".equals(result.state()) && !engine.isRefreshTimedOut(now, CarProximityEngine.DEFAULT_REFRESH_TIMEOUT_MS)) {
            if (engine.beginRefreshIfNeeded(now)) app.actions.refresh((state, note) -> {});
            return;
        }
        engine.consumeProposal(direction);
        if ("dispatched".equals(result.state())) {
            if (direction == ControlDirection.UNLOCK) {
                engine.markUnlocked();
                cancelRetry();
            } else if (result.noticePostedAt() >= 0 && GalaxyKeyLockDeliveryPolicy.shouldScheduleRetry(direction, true,
                    GalaxyKeyLockDeliveryPolicy.isStaleNotification(result.noticePostedAt(), sentWall), run.lock(), false)) {
                long sentElapsed = SystemClock.elapsedRealtime();
                lockRetry = new LockRetry(sentElapsed, sentWall, app.actions.nonProximityDispatchSeq());
                retryRefreshRequested = false;
                engine.beginDepartureFarRun();
            }
        }
        reportAction(action, result);
    }

    private boolean verifyNotice() { return connection(SystemClock.elapsedRealtime()).notification(); }

    private boolean unlockChoiceStillMatches() {
        var now = LocalDateTime.now();
        var choice = engine.activePolicy(ControlDirection.UNLOCK).sensitivity();
        return engine.unlockSelectionRevision() == profiles.selectionRevision()
                && choice.activeAt(now) && Objects.equals(choice, profiles.choose(location.current(), now));
    }

    private boolean eligible(ControlDirection direction) {
        long now = SystemClock.elapsedRealtime();
        return app.lynkKey.current(run) && run.enabled(direction) && !manualOverride
                && CONNECTION.equals(sampleSource) && engine.sampleFresh(now) && !vehicleDriving()
                && (direction == ControlDirection.LOCK || unlockChoiceStillMatches())
                && connection(now).verified();
    }

    private boolean vehicleDriving() {
        var readings = app.widgets == null ? null : app.widgets.read();
        long now = System.currentTimeMillis();
        return readings != null && readings.updatedAt() > 0 && now >= readings.updatedAt()
                && now - readings.updatedAt() <= 45_000L && readings.motion().contains("行驶");
    }

    private void evaluateRetry(long now) {
        LockRetry retry = lockRetry;
        long elapsed = now - retry.sentElapsed();
        boolean manual = manualOverride || app.actions.nonProximityDispatchSeq() != retry.manualSeq();
        boolean far = engine.activePolicy(ControlDirection.LOCK).signalBand() == GalaxyProximityPolicy.Band.FAR;
        boolean fresh = CONNECTION.equals(sampleSource) && engine.sampleFresh(now);
        if (!run.lock() || !sameVehicle || elapsed > GalaxyKeyLockDeliveryPolicy.MAX_RETRY_WINDOW_MS
                || !engine.inDepartureFarRun() || GalaxyKeyLockDeliveryPolicy.shouldCancelRetry(
                        fresh, engine.lastRssi(), engine.farDbm(), far, false, manual)) {
            cancelRetry();
            return;
        }
        var evidence = app.actions.lynkLockEvidence(verifyNotice(), System.currentTimeMillis());
        if (evidence.conflict() || evidence.known() && evidence.locked() && evidence.observedWallMs() > retry.sentWall()) {
            cancelRetry();
            return;
        }
        if (!GalaxyKeyLockDeliveryPolicy.canRetryNow(false, run.lock(), sameVehicle, fresh, engine.lastRssi(),
                engine.smoothedRssi(ControlDirection.LOCK), engine.farDbm(), far, engine.inDepartureFarRun(),
                false, manual, elapsed)) return;
        var result = app.actions.executeLynkAutoLock(run, ControlDirection.LOCK, this::verifyNotice,
                () -> lockRetry == retry && engine.inDepartureFarRun() && eligible(ControlDirection.LOCK)
                        && SystemClock.elapsedRealtime() - retry.sentElapsed() <= GalaxyKeyLockDeliveryPolicy.MAX_RETRY_WINDOW_MS,
                retry.sentWall());
        if ("waiting".equals(result.state())) return;
        if ("refresh".equals(result.state())) {
            if (!retryRefreshRequested && app.lynkKey.matchesWidget()) {
                retryRefreshRequested = true;
                app.actions.refresh((state, note) -> {});
            }
            return;
        }
        cancelRetry();
        reportAction("离开闭锁复核", result);
    }

    private void cancelRetry() {
        lockRetry = null;
        engine.clearDepartureFarRun();
    }

    private void reportAction(String action, ActionRouter.LynkAutoLockResult result) {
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
        if (screenReceiverRegistered) {
            unregisterReceiver(screenOn);
            screenReceiverRegistered = false;
        }
        lastAdvertisement = null;
        lastAdvertisementAt = 0;
        lastWakeAttemptAt = 0;
        wakeStatus = "";
        lockRetry = null;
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
