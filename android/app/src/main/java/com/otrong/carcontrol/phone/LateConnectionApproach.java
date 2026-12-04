package com.otrong.carcontrol.phone;

/** Keeps a short, same-vehicle broadcast approach until verified connection ranging takes over. */
final class LateConnectionApproach {
    private String address;
    private GalaxyUnlockProfiles.Choice plan;
    private long farAt = -1;
    private int farDbm;
    private long lastBroadcastAt;
    private long strongerSince = -1;
    private int strongerSamples;

    void record(CarTransport.Sample sample, GalaxyUnlockProfiles.Choice choice, boolean confirmedFar, int medianDbm,
                GalaxyProximityPolicy.Tuning tuning) {
        long at = sample.atElapsedMs();
        if (plan != null && at <= lastBroadcastAt) return;
        if (plan != null && (!matches(sample, choice) || at - lastBroadcastAt > tuning.sampleAgeMs()
                || at - farAt > tuning.requestAgeMs())) clear();
        if (choice == null) return;
        if (confirmedFar) {
            address = sample.address();
            plan = choice;
            farAt = at;
            farDbm = Math.max(sample.rssi(), medianDbm);
            strongerSince = -1;
            strongerSamples = 0;
        } else if (plan != null) {
            int strongerDbm = farDbm + GalaxyUnlockProfiles.MIN_DISTANCE_GAP_DBM;
            if (sample.rssi() >= strongerDbm && medianDbm >= strongerDbm) {
                if (strongerSince < 0) strongerSince = at;
                if (strongerSamples < tuning.minSamples()) strongerSamples++;
            } else {
                strongerSince = -1;
                strongerSamples = 0;
            }
        }
        if (plan != null) lastBroadcastAt = at;
    }

    boolean take(CarTransport.Sample sample, GalaxyUnlockProfiles.Choice choice, GalaxyProximityPolicy.Tuning tuning) {
        if (plan == null) return false;
        if (!matches(sample, choice) || sample.nowElapsedMs() - farAt > tuning.requestAgeMs()) {
            clear();
            return false;
        }
        if (sample.atElapsedMs() <= lastBroadcastAt || strongerSamples < tuning.minSamples()
                || lastBroadcastAt - strongerSince < tuning.nearDwellMs()) return false;
        clear();
        return true;
    }

    void selectPlan(GalaxyUnlockProfiles.Choice choice) {
        if (plan != null && !plan.equals(choice)) clear();
    }

    private boolean matches(CarTransport.Sample sample, GalaxyUnlockProfiles.Choice choice) {
        return plan.equals(choice) && address.equals(sample.address());
    }

    void clear() {
        address = null;
        plan = null;
        farAt = -1;
        strongerSince = -1;
        strongerSamples = 0;
    }
}
