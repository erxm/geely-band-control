package com.otrong.carcontrol.phone;

/** A compensated unlock can precede raw near. Confirm the later departure from raw, same-source samples. */
final class PocketDeparture {
    private static final int DEPARTURE_DROP_DB = 6;

    final long dispatchedAt;
    final long dispatchedWall;
    private final GalaxyUnlockProfiles.Choice lockProfile;
    private int peak = Integer.MIN_VALUE;
    private long lastAt = -1;
    private long farSince = -1;
    private int farCount;
    private GalaxyProximityPolicy.Proposal proposal;

    PocketDeparture(long dispatchedAt, long dispatchedWall, GalaxyUnlockProfiles.Choice lockProfile) {
        this.dispatchedAt = dispatchedAt;
        this.dispatchedWall = dispatchedWall;
        this.lockProfile = lockProfile;
    }

    boolean forProfile(GalaxyUnlockProfiles.Choice current) {
        return lockProfile.equals(current);
    }

    int departureDbm() {
        return peak == Integer.MIN_VALUE ? peak : Math.min(lockProfile.dbm(), peak - DEPARTURE_DROP_DB);
    }

    void record(GalaxyProximityPolicy signal, int raw, long at, GalaxyProximityPolicy.Tuning tuning) {
        if (at <= dispatchedAt) return;
        if (lastAt >= 0 && at - lastAt > GalaxyProximityPolicy.SAMPLE_AGE_MS) resetSamples();
        lastAt = at;
        int smooth = signal.smoothedRssi();
        if (raw > lockProfile.dbm() && smooth > lockProfile.dbm()) {
            peak = Math.max(peak, smooth);
        }
        if (peak == Integer.MIN_VALUE || smooth > departureDbm()
                || signal.signalBand() != GalaxyProximityPolicy.Band.FAR) {
            clearDwell();
            return;
        }
        if (farSince < 0) farSince = at;
        if (farCount < tuning.minSamples()) farCount++;
    }

    GalaxyProximityPolicy.Proposal pending(long now, long lastNearAt, boolean confirmedUnlocked,
                                          GalaxyProximityPolicy.Tuning tuning) {
        if (lastAt < 0 || now < lastAt || now - lastAt > GalaxyProximityPolicy.SAMPLE_AGE_MS) {
            resetSamples();
            return null;
        }
        if (!confirmedUnlocked) {
            proposal = null;
            return null;
        }
        if (farCount < tuning.minSamples() || lastAt - farSince < tuning.farDwellMs()
                || lastAt - Math.max(dispatchedAt, lastNearAt) < tuning.leaveGuardMs()) return null;
        if (proposal != null && now - proposal.at() > tuning.requestAgeMs()) {
            clearDwell();
            return null;
        }
        if (proposal == null) {
            proposal = new GalaxyProximityPolicy.Proposal(ControlDirection.LOCK, lastAt,
                    GalaxyProximityPolicy.ProposalSource.POCKET_DEPARTURE);
        }
        return proposal;
    }

    void resetSamples() {
        peak = Integer.MIN_VALUE;
        lastAt = -1;
        clearDwell();
    }

    private void clearDwell() {
        farSince = -1;
        farCount = 0;
        proposal = null;
    }
}
