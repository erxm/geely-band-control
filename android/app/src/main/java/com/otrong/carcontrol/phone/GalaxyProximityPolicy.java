package com.otrong.carcontrol.phone;

import java.util.ArrayDeque;
import java.util.Arrays;

/** Consumes only samples for the selected vehicle, using the phone's monotonic clock. */
final class GalaxyProximityPolicy {
    record Tuning(
            long sampleAgeMs,
            long filterWindowMs,
            long nearDwellMs,
            long farDwellMs,
            long leaveGuardMs,
            long returnDwellMs,
            long requestAgeMs,
            int minSamples,
            int farDbm
    ) {
        static final Tuning DEFAULT = new Tuning(
                3_000, 2_500, 1_000, 2_000, 6_000, 8_000, 12_000, 3, -85
        );
        /** Tuned for real-vehicle multipath fluctuations (e.g., Galaxy Starship 8). */
        static final Tuning VEHICLE_TUNED = new Tuning(
                3_000, 3_000, 1_000, 2_500, 6_000, 8_000, 12_000, 3, -85
        );
    }

    static final int NEAR_DBM = GalaxyUnlockProfiles.DEFAULT_DBM;
    static final int FAR_DBM = Tuning.DEFAULT.farDbm();
    static final long SAMPLE_AGE_MS = Tuning.DEFAULT.sampleAgeMs();

    enum Visit { WAITING, AWAY, NEAR, LEFT }
    enum Band {
        NEAR("近场"), MIDDLE("过渡区"), FAR("远场");

        final String label;

        Band(String label) { this.label = label; }
    }
    private record Sample(long at, int rssi) {}
    record Proposal(ControlDirection direction, long at) {}

    private final Tuning tuning;
    private final ArrayDeque<Sample> samples;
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

    GalaxyProximityPolicy() {
        this(Tuning.DEFAULT);
    }

    GalaxyProximityPolicy(Tuning tuning) {
        this.tuning = tuning == null ? Tuning.DEFAULT : tuning;
        this.samples = new ArrayDeque<>(this.tuning.minSamples());
    }

    Visit visit() { return visit; }

    Band signalBand() { return lastSampleAt < 0 ? null : band; }

    GalaxyUnlockProfiles.Choice sensitivity() { return sensitivity; }

    void receive(int rssi, long at, long now) {
        receive(rssi, at, now, STANDARD);
    }

    void receive(int rssi, long at, long now, GalaxyUnlockProfiles.Choice nextSensitivity) {
        if (at <= lastSampleAt || at > now || now - at > tuning.sampleAgeMs() || rssi <= -127 || rssi >= 0) return;
        if (lastSampleAt >= 0 && at - lastSampleAt > tuning.sampleAgeMs()) resetEvidence();
        lastSampleAt = at;
        while (!samples.isEmpty() && at - samples.getFirst().at() > tuning.filterWindowMs()) samples.removeFirst();
        if (samples.size() == tuning.minSamples()) samples.removeFirst();
        samples.addLast(new Sample(at, rssi));
        int[] values = samples.stream().mapToInt(Sample::rssi).toArray();
        Arrays.sort(values);
        int median = values[values.length / 2];
        boolean far = rssi <= tuning.farDbm() && median <= tuning.farDbm();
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
        if (bandCount < tuning.minSamples()) bandCount++;
        if (bandCount < tuning.minSamples()) return;

        if (band == Band.NEAR && visit != Visit.NEAR && at - bandSince >= tuning.nearDwellMs()) {
            if (visit == Visit.AWAY) pending = new Proposal(ControlDirection.UNLOCK, at);
            visit = Visit.NEAR;
        } else if (band == Band.FAR && at - bandSince >= tuning.farDwellMs()) {
            if (visit == Visit.NEAR && lastNearAt >= 0 && at - lastNearAt >= tuning.leaveGuardMs()) {
                pending = new Proposal(ControlDirection.LOCK, at);
                rearmAfter = at + tuning.returnDwellMs();
                visit = Visit.LEFT;
            } else if ((visit == Visit.WAITING || visit == Visit.LEFT)
                    && at >= rearmAfter && at - bandSince >= tuning.returnDwellMs()) {
                visit = Visit.AWAY;
            }
        }
    }

    Proposal pending(long now) {
        if (lastSampleAt >= 0 && now - lastSampleAt > tuning.sampleAgeMs()) resetEvidence();
        if (pending != null && now - pending.at() > tuning.requestAgeMs()) pending = null;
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
