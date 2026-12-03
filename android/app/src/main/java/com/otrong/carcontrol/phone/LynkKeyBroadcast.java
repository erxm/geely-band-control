package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.SystemClock;

import java.util.function.Consumer;

/** Screen-off, single-address ranging. Advertisements never enroll a key or dispatch a control. */
final class LynkKeyBroadcast {
    private static final long FAST_AFTER_SAMPLE_MS = 20_000L;
    private final Context context;
    private final BleCarTransport transport;
    private final GalaxyKeyScanHealthPolicy.StartBudget budget;
    private final LynkKeyAutomation key;
    private final LynkKeyAutomation.Run run;
    private long retryAt;
    private long lastSeen = -1;
    private boolean fast;
    private String error = "";
    private GalaxyProximity.ScanState state = GalaxyProximity.ScanState.STOPPED;

    LynkKeyBroadcast(Context context, BleCarTransport transport, GalaxyKeyScanHealthPolicy.StartBudget budget,
                     LynkKeyAutomation key, LynkKeyAutomation.Run run) {
        this.context = context;
        this.transport = transport;
        this.budget = budget;
        this.key = key;
        this.run = run;
    }

    GalaxyProximity.ScanState state() { return state; }
    String error() { return error; }

    @SuppressLint("MissingPermission")
    void update(long now, boolean preparingWindow, Consumer<CarTransport.Sample> samples) {
        boolean wantFast = !preparingWindow && lastSeen >= 0 && now - lastSeen <= FAST_AFTER_SAMPLE_MS;
        if (transport.scanning() && wantFast == fast) return;
        if (now < Math.max(retryAt, budget.nextStartAt(now))) {
            if (!transport.scanning()) state = error.isEmpty() ? GalaxyProximity.ScanState.STARTING : GalaxyProximity.ScanState.RECOVERING;
            return;
        }
        fast = wantFast;
        budget.started(now);
        try {
            transport.startScanning(context, run.address(), fast ? ScanSettings.SCAN_MODE_LOW_LATENCY : ScanSettings.SCAN_MODE_BALANCED,
                    (ad, sample) -> {
                        if (!key.current(run)) return;
                        String name = ad.getScanRecord() == null ? null : ad.getScanRecord().getDeviceName();
                        try {
                            if (name == null || name.isEmpty()) name = ad.getDevice().getName();
                        } catch (SecurityException denied) {
                            return;
                        }
                        if (key.matchesBroadcast(run, sample.address(), name)) samples.accept(sample);
                    }, code -> failed(SystemClock.elapsedRealtime(), code));
            error = "";
            state = fast ? GalaxyProximity.ScanState.FAST : GalaxyProximity.ScanState.BALANCED;
        } catch (IllegalStateException | SecurityException | IllegalArgumentException unavailable) {
            failed(now, 0);
        }
    }

    void accepted(long at) { lastSeen = at; }

    private void failed(long now, int code) {
        retryAt = now + GalaxyKeyScanHealthPolicy.retryDelayMs(code);
        error = code == 0 ? "扫描暂不可用，等待蓝牙恢复" : "扫描失败（系统错误 " + code + "），等待重试";
        state = GalaxyProximity.ScanState.RECOVERING;
    }

    void pause(GalaxyProximity.ScanState reason) {
        transport.stopScanning();
        state = reason;
        lastSeen = -1;
        error = "";
    }
}
