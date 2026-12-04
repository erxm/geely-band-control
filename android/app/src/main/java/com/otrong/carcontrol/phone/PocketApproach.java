package com.otrong.carcontrol.phone;

import java.util.Objects;

/** Uses the original filter outputs. The pocket threshold never feeds back into the raw state machine. */
final class PocketApproach {
    static final long COVER_DWELL_MS = 800L;
    private static final int MAX_COMPENSATION_DB = 8;
    private static final int FAR_MARGIN_DB = 2;
    private static final long CONFIRMATION_MS = 5_000L;

    private GalaxyUnlockProfiles.Choice profile;
    private long coveredSince = -1;
    private int threshold;
    private boolean seenBelow;
    private long nearSince = -1;
    private int nearCount;
    private long lastAt = -1;
    private GalaxyProximityPolicy.Proposal proposal;
    private long confirmationUntil = -1;

    static int threshold(int nearDbm, int farDbm) {
        return Math.max(GalaxyUnlockProfiles.MIN_DBM,
                Math.max(nearDbm - MAX_COMPENSATION_DB, farDbm + FAR_MARGIN_DB));
    }

    void record(GalaxyUnlockProfiles.Choice choice, long coveredAt, int nearDbm, int raw, int median, int smooth,
                long at, GalaxyProximityPolicy.Tuning tuning) {
        if (coveredAt < 0 || choice == null || nearDbm >= choice.dbm()) {
            clear();
            return;
        }
        if (at < coveredAt) return;
        if (!Objects.equals(profile, choice) || coveredSince != coveredAt || threshold != nearDbm
                || lastAt >= 0 && at - lastAt > GalaxyProximityPolicy.SAMPLE_AGE_MS) {
            if (confirmationUntil >= 0) {
                clear();
                return;
            }
            clear();
            profile = choice;
            coveredSince = coveredAt;
            threshold = nearDbm;
        }
        lastAt = at;
        if (raw < threshold || median < threshold || smooth < threshold) {
            if (confirmationUntil >= 0 || proposal != null) {
                clear();
                return;
            }
            seenBelow |= raw < threshold;
            nearSince = -1;
            nearCount = 0;
            return;
        }
        if (!seenBelow || proposal != null) return;
        if (nearSince < 0) nearSince = at;
        if (nearCount < tuning.minSamples()) nearCount++;
        if (nearCount >= tuning.minSamples() && at - nearSince >= tuning.nearDwellMs()
                && at - coveredSince >= COVER_DWELL_MS) {
            proposal = new GalaxyProximityPolicy.Proposal(ControlDirection.UNLOCK, at,
                    GalaxyProximityPolicy.ProposalSource.POCKET_UNLOCK);
        }
    }

    GalaxyProximityPolicy.Proposal pending(long now, long requestAgeMs) {
        if (confirmationUntil >= 0 || proposal == null) return null;
        if (!fresh(now) || now - proposal.at() > requestAgeMs) clear();
        return proposal;
    }

    boolean canConfirm(GalaxyProximityPolicy.Proposal expected, GalaxyUnlockProfiles.Choice choice,
                       long coveredAt, long now) {
        return confirmationPending(now) && proposal == expected && matches(choice, coveredAt);
    }

    boolean matches(GalaxyUnlockProfiles.Choice choice, long coveredAt) {
        return coveredSince >= 0 && coveredSince == coveredAt && Objects.equals(profile, choice);
    }

    boolean confirmationPending(long now) {
        return confirmationUntil >= now && fresh(now);
    }

    boolean delivered(GalaxyProximityPolicy.Proposal sent, long now, boolean awaitConfirmation) {
        if (proposal != sent || !fresh(now)) return false;
        if (awaitConfirmation) confirmationUntil = now + CONFIRMATION_MS;
        else clear();
        return true;
    }

    private boolean fresh(long now) {
        return lastAt >= 0 && now >= lastAt && now - lastAt <= GalaxyProximityPolicy.SAMPLE_AGE_MS;
    }

    void clear() {
        profile = null;
        coveredSince = -1;
        seenBelow = false;
        nearSince = -1;
        nearCount = 0;
        lastAt = -1;
        proposal = null;
        confirmationUntil = -1;
    }
}
