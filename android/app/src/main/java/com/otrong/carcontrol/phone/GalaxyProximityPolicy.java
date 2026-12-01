package com.otrong.carcontrol.phone;

import java.util.ArrayDeque;
import java.util.Arrays;

/** Consumes only samples for the selected vehicle, using the phone's monotonic clock. */
final class GalaxyProximityPolicy {
    static final int NEAR_DBM = GalaxyUnlockProfiles.DEFAULT_DBM;
    static final int FAR_DBM = -85;
    static final long SAMPLE_AGE_MS = 3_000;
    private static final long FILTER_WINDOW_MS = 2_500;
    private static final long NEAR_DWELL_MS = 1_000;
    private static final long FAR_DWELL_MS = 2_000;
    private static final long LEAVE_GUARD_MS = 6_000;
    private static final long RETURN_DWELL_MS = 8_000;
    private static final long REQUEST_AGE_MS = 12_000;
    private static final int MIN_SAMPLES = 3;

    enum Visit { WAITING, AWAY, NEAR, LEFT }
    private enum Band { NEAR, MIDDLE, FAR }
    private record Sample(long at, int rssi) {}
    record Proposal(ControlDirection direction, long at) {}

    private final ArrayDeque<Sample> samples = new ArrayDeque<>(MIN_SAMPLES);
    private long lastSampleAt = -1;
    private long lastNearAt = -1;
    private long bandSince;
    private long rearmAfter;
    private int bandCount;
    private Band band = Band.MIDDLE;
    private Visit visit = Visit.WAITING;
    private Proposal pending;
    private static final GalaxyUnlockProfiles.Choice STANDARD = GalaxyUnlockProfiles.fallback(NEAR_DBM);
    private GalaxyUnlockProfiles.Choice sensitivity = STANDARD;

    Visit visit() { return visit; }

    GalaxyUnlockProfiles.Choice sensitivity() { return sensitivity; }

    void receive(int rssi, long at, long now) {
        receive(rssi, at, now, STANDARD);
    }

    void receive(int rssi, long at, long now, GalaxyUnlockProfiles.Choice nextSensitivity) {
        if (at <= lastSampleAt || at > now || now - at > SAMPLE_AGE_MS || rssi <= -127 || rssi >= 0) return;
        if (lastSampleAt >= 0 && at - lastSampleAt > SAMPLE_AGE_MS) resetEvidence();
        lastSampleAt = at;
        while (!samples.isEmpty() && at - samples.getFirst().at() > FILTER_WINDOW_MS) samples.removeFirst();
        if (samples.size() == MIN_SAMPLES) samples.removeFirst();
        samples.addLast(new Sample(at, rssi));
        int[] values = samples.stream().mapToInt(Sample::rssi).toArray();
        Arrays.sort(values);
        int median = values[values.length / 2];
        boolean far = rssi <= FAR_DBM && median <= FAR_DBM;
        if (far) sensitivity = nextSensitivity;
        int nearDbm = sensitivity.dbm();
        Band next = rssi >= nearDbm && median >= nearDbm ? Band.NEAR : far ? Band.FAR : Band.MIDDLE;

        if (rssi >= nearDbm) lastNearAt = at;
        if (next != band) {
            band = next;
            bandCount = 0;
            bandSince = at;
            pending = null;
        }
        if (bandCount < MIN_SAMPLES) bandCount++;
        if (bandCount < MIN_SAMPLES) return;

        if (band == Band.NEAR && visit != Visit.NEAR && at - bandSince >= NEAR_DWELL_MS) {
            if (visit == Visit.AWAY) pending = new Proposal(ControlDirection.UNLOCK, at);
            visit = Visit.NEAR;
        } else if (band == Band.FAR && at - bandSince >= FAR_DWELL_MS) {
            if (visit == Visit.NEAR && lastNearAt >= 0 && at - lastNearAt >= LEAVE_GUARD_MS) {
                pending = new Proposal(ControlDirection.LOCK, at);
                rearmAfter = at + RETURN_DWELL_MS;
                visit = Visit.LEFT;
            } else if ((visit == Visit.WAITING || visit == Visit.LEFT)
                    && at >= rearmAfter && at - bandSince >= RETURN_DWELL_MS) {
                visit = Visit.AWAY;
            }
        }
    }

    Proposal pending(long now) {
        if (lastSampleAt >= 0 && now - lastSampleAt > SAMPLE_AGE_MS) resetEvidence();
        if (pending != null && now - pending.at() > REQUEST_AGE_MS) pending = null;
        return pending;
    }

    void consume() { pending = null; }

    /** A new source must establish its own dwell. Keep the confirmed visit for the same vehicle. */
    void changeSampleSource() {
        if (pending != null) visit = pending.direction() == ControlDirection.UNLOCK ? Visit.AWAY : Visit.NEAR;
        clearSampleWindow();
    }

    private void resetEvidence() {
        lastNearAt = -1;
        visit = Visit.WAITING;
        clearSampleWindow();
    }

    private void clearSampleWindow() {
        samples.clear();
        lastSampleAt = -1;
        band = Band.MIDDLE;
        bandCount = 0;
        pending = null;
    }
}
