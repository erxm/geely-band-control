package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothManager;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

/** Observes Android BLE and the owner's active official key while the phone screen is off. */
public final class LynkKeyService extends Service implements CarTransport.Listener {
    private static final String CHANNEL = "lynk_key_monitor";
    private static final String STOP = "com.otrong.carcontrol.phone.LYNK_KEY_STOP";
    private static final int NOTICE_ID = 6108;
    private static final long RANGE_WAKE_MS = 30_000L;
    private static final GalaxyProximityPolicy.Tuning TUNING = new GalaxyProximityPolicy.Tuning(
            4_000L, 3_000L, 1_000L, 2_500L, 6_000L, 3_500L, 6_000L, 3, -85);

    private final Handler main = new Handler(Looper.getMainLooper());
    private final BleCarTransport transport = new BleCarTransport();
    private final Runnable tick = this::tick;
    private GarageApp app;
    private LynkKeyAutomation.Run run;
    private LynkKeyLink link;
    private GalaxyConnectedRssi connectedRssi;
    private GalaxyProximityPolicy distance;
    private PowerManager.WakeLock rangingWake;
    private String sampleSource = "";
    private String lastAction = "";
    private long connectionSampleAt = -1;
    private boolean sameVehicle;
    private boolean manualOverride;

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
        endRanging();
        run = selected;
        try {
            startForeground(NOTICE_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } catch (SecurityException | IllegalStateException unavailable) {
            stop("系统未能启动领克钥匙监测");
            return START_NOT_STICKY;
        }
        link = new LynkKeyLink(run.address());
        distance = new GalaxyProximityPolicy(TUNING);
        connectionSampleAt = -1;
        sameVehicle = false;
        manualOverride = false;
        sampleSource = "";
        lastAction = "";
        connectedRssi = new GalaxyConnectedRssi(this, main, run.address(), (rssi, at) -> {
            if (sameVehicle) {
                connectionSampleAt = at;
                record(rssi, at, "connection");
            }
        });
        PowerManager power = getSystemService(PowerManager.class);
        if (power != null) {
            rangingWake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketCar:LynkKeyRanging");
            rangingWake.setReferenceCounted(false);
        }
        app.lynkKey.attach(run, this);
        transport.start(this, run.address(), this);
        if (app.lynkKey.current(run)) tick();
        return START_NOT_STICKY;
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
        if (GalaxyKeyScan.missingPermissions(this).length != 0 || !MiHomeNotificationListener.hasAccess(this)) {
            stop("监测已停止，请检查附近设备权限和通知使用权");
            return;
        }
        advance();
        main.postDelayed(tick, 800L);
    }

    void noticeChanged() { if (app.lynkKey.current(run)) advance(); }

    @Override public void onAclStateChanged(String address, boolean connected) {
        if (!app.lynkKey.current(run)) return;
        if (!connected) {
            sameVehicle = false;
            connectionSampleAt = -1;
            distance.changeSampleSource();
            distance.consume();
            connectedRssi.stop();
            releaseWake();
            return;
        }
        advance();
    }

    @Override public void onSample(CarTransport.Sample sample) {
        if (!app.lynkKey.current(run) || !run.address().equals(sample.address())) return;
        if (sample.nowElapsedMs() - connectionSampleAt <= TUNING.sampleAgeMs() && connectionSampleAt >= 0) return;
        record(sample.rssi(), sample.atElapsedMs(), sample.source());
    }

    @Override public void onError(String reason) { stop("领克钥匙监测已停止：" + reason); }

    void manualAction() {
        manualOverride = true;
        distance.consume();
    }

    private void record(int rssi, long at, String source) {
        if (!sampleSource.equals(source)) {
            distance.changeSampleSource();
            sampleSource = source;
        }
        long now = SystemClock.elapsedRealtime();
        distance.receive(rssi, at, now);
        evaluate(now);
    }

    private boolean verify(long now) {
        var notices = app.lynkKeyNotifications;
        var ready = app.voiceListenerConnected() ? notices.readyRevision() : null;
        return link.observe(BleCarTransport.connectedAddresses(this), ready == null ? null : ready.key(),
                ready == null ? "" : notices.readyDeviceAddress(), now);
    }

    @SuppressLint("MissingPermission")
    private void advance() {
        long now = SystemClock.elapsedRealtime();
        boolean verified = verify(now);
        if (!sameVehicle && verified) keepAwakeForRanging();
        if (sameVehicle && !verified) {
            connectionSampleAt = -1;
            distance.consume();
            releaseWake();
        }
        sameVehicle = verified;
        BluetoothManager bluetooth = getSystemService(BluetoothManager.class);
        connectedRssi.update(bluetooth == null ? null : bluetooth.getAdapter(), now, verified,
                () -> transport.isConnected(this, run.address()));
        evaluate(now);
    }

    private void evaluate(long now) {
        var proposal = distance.pending(now);
        if (manualOverride && distance.visit() == GalaxyProximityPolicy.Visit.AWAY) manualOverride = false;
        if (proposal != null && (!run.enabled(proposal.direction()) || manualOverride)) {
            distance.consume();
        } else if (proposal != null && sameVehicle && "connection".equals(sampleSource)) {
            dispatch(proposal);
        }
        String status;
        if (!app.lynkKeyNotifications.ready()) status = "息屏监测中，等待领克 App 自动连接";
        else if (!sameVehicle) status = "领克钥匙已连接，等待核对已绑定车辆";
        else if (distance.signalBand() == null || !"connection".equals(sampleSource)) {
            status = "已核对本车，等待连接态距离信号";
        }
        else status = "已核对本车 · " + distance.signalBand().label;
        app.lynkKey.report(run, lastAction.isEmpty() ? status : status + "\n" + lastAction);
    }

    private void dispatch(GalaxyProximityPolicy.Proposal proposal) {
        distance.consume();
        ControlDirection direction = proposal.direction();
        String action = direction == ControlDirection.UNLOCK ? "靠近解锁" : "离开闭锁";
        var readings = app.widgets == null ? null : app.widgets.read();
        boolean driving = readings != null && readings.updatedAt() > 0
                && System.currentTimeMillis() - readings.updatedAt() <= 45_000L && readings.motion().contains("行驶");
        String result = driving ? "车辆显示行驶中，已跳过"
                : app.actions.executeLynkAutoLock(run, direction, () -> verify(SystemClock.elapsedRealtime()));
        lastAction = action + " · " + result;
        app.appendEvent(action, result, !result.startsWith("已交给") && !result.startsWith("官方通知显示"));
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
