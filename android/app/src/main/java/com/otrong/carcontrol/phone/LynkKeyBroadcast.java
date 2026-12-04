package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.SystemClock;

import java.util.function.Consumer;

/** Ranges the reviewed address and forwards other named advertisements for reconnection only. */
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
    private String reconnectName = "";
    private String scanAddress = "";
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
    void update(long now, boolean preparingWindow, boolean discoverByName, Consumer<CarTransport.Sample> samples,
                Consumer<CarTransport.Sample> reconnectSamples) {
        boolean wantFast = !preparingWindow && lastSeen >= 0 && now - lastSeen <= FAST_AFTER_SAMPLE_MS;
        String nameFilter = discoverByName ? key.savedName() : "";
        String reviewedAddress = key.reviewedScanAddress(run);
        if (transport.scanning() && wantFast == fast && nameFilter.equals(reconnectName)
                && scanAddress.equals(reviewedAddress)) return;
        if (now < Math.max(retryAt, budget.nextStartAt(now))) {
            if (!transport.scanning()) state = error.isEmpty() ? GalaxyProximity.ScanState.STARTING : GalaxyProximity.ScanState.RECOVERING;
            return;
        }
        fast = wantFast;
        reconnectName = nameFilter;
        scanAddress = reviewedAddress;
        budget.started(now);
        try {
            transport.startScanning(context, reviewedAddress, nameFilter,
                    fast ? ScanSettings.SCAN_MODE_LOW_LATENCY : ScanSettings.SCAN_MODE_BALANCED,
                    (ad, sample) -> {
                        if (!key.current(run)) return;
                        String advertised = BleCarTransport.advertisedName(ad);
                        String name = advertised;
                        if (reviewedAddress.equals(sample.address()) && (name == null || name.isEmpty())) {
                            try {
                                name = ad.getDevice().getName();
                            } catch (SecurityException denied) {
                                return;
                            }
                        }
                        if (key.matchesBroadcast(run, sample.address(), name)) samples.accept(sample);
                        else if (KeyReconnectDiscovery.matchesName(nameFilter, advertised)
                                || !nameFilter.isEmpty()
                                && LynkKeyLink.matchesAdvertisement(reviewedAddress, nameFilter, sample.address(), name)) {
                            reconnectSamples.accept(sample);
                        }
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
