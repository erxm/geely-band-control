package com.otrong.carcontrol.phone;

import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;

/** Collects distance evidence before a scheduled unlock window, without producing actions. */
final class GalaxyUnlockPreScan {
    private static final Duration LEAD = Duration.ofSeconds(30);
    private Instant windowStart;
    private GalaxyProximityPolicy distance;

    static Instant scanStart(Instant windowStart) { return windowStart.minus(LEAD); }

    static boolean active(Instant now, Instant windowStart) {
        return windowStart != null && !now.isBefore(scanStart(windowStart)) && now.isBefore(windowStart);
    }

    boolean start(Instant window) {
        if (window.equals(windowStart)) return false;
        windowStart = window;
        distance = new GalaxyProximityPolicy();
        return true;
    }

    boolean collecting(Instant now) { return active(now, windowStart); }

    void record(Instant now, CarTransport.Sample sample) {
        if (collecting(now) && !sampleTime(now, sample).isBefore(scanStart(windowStart))) {
            distance.receive(sample.rssi(), sample.atElapsedMs(), sample.nowElapsedMs());
        }
    }

    boolean hasFreshFarSignal(long now) {
        return distance != null && distance.signalBand() == GalaxyProximityPolicy.Band.FAR
                && distance.hasFreshSample(now);
    }

    boolean samplePrecedesWindow(Instant now, CarTransport.Sample sample) {
        return windowStart != null && sampleTime(now, sample).isBefore(windowStart);
    }

    GalaxyUnlockProfiles.Choice takeFarEvidence(Instant now, long elapsedNow,
                                                 Supplier<GalaxyUnlockProfiles.Choice> chooseProfile) {
        GalaxyProximityPolicy measured = distance;
        boolean eligible = windowStart != null && !now.isBefore(windowStart)
                && Duration.between(windowStart, now).toMillis() <= GalaxyProximityPolicy.SAMPLE_AGE_MS
                && measured.confirmedFarAt(elapsedNow);
        clear();
        if (!eligible) return null;
        GalaxyUnlockProfiles.Choice choice = chooseProfile.get();
        return choice != null && measured.confirmedFarFor(elapsedNow, choice) ? choice : null;
    }

    void clear() {
        windowStart = null;
        distance = null;
    }

    private static Instant sampleTime(Instant now, CarTransport.Sample sample) {
        return now.minusMillis(sample.nowElapsedMs() - sample.atElapsedMs());
    }
}
