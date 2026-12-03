package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.phone.GalaxyKeyAcl.GattState;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Brand-agnostic proximity engine encapsulating dual-policy RSSI smoothing, dwell/cooldown
 * arbitration, refresh fallback timing, and geofenced profile selection.
 */
final class CarProximityEngine {
    static final long DEFAULT_REFRESH_TIMEOUT_MS = CapabilityPack.Policy.GALAXY_DEFAULT.refreshFallbackTimeoutMs();
    private static final long ABANDONED_WAKE_SILENCE_MS = 30_000L;

    record TransitionEntry(long timeMs, String fromState, String toState, String detail) {}
    private record FarEvidence(long atMs, GalaxyUnlockProfiles.Choice profile, boolean awaitingNewAddressSample) {
        boolean freshAt(long now, long maxAgeMs) { return now >= atMs && now - atMs <= maxAgeMs; }
    }

    private final GalaxyProximityPolicy.Tuning tuning;
    private final List<TransitionEntry> transitions = new ArrayList<>();
    private GalaxyProximityPolicy lockPolicy;
    private GalaxyProximityPolicy unlockPolicy;
    private long revision = -1;
    private long unlockSelectionRevision = -1;
    private long acceptAfterElapsedMs;
    private int lastRssi;
    private long lastSampleAtMs = -1;
    private GalaxyUnlockProfiles.Choice upcoming;
    private GalaxyUnlockProfiles.Choice lockProfile;
    private GalaxyProximityPolicy.Proposal observed;
    private boolean refreshRequested;
    private long refreshRequestedAtMs = -1;
    private enum UnlockPath { NONE, OFFICIAL_WAKE, REGULAR_UNLOCK }

    private String waitingReason = "";
    private GattState boundLink = GattState.UNKNOWN;
    private UnlockPath unlockPath = UnlockPath.NONE;
    private boolean unlockPathReachedNear;
    private long wakeRearmAfterMs = -1L;
    // Starts at wake acceptance and advances on range samples or loss of the bound link.
    private long lastWakeActivityAtMs = -1L;
    private boolean departureFarRun;
    private FarEvidence addressChangeFar;

    CarProximityEngine() {
        this(GalaxyProximityPolicy.Tuning.DEFAULT);
    }

    CarProximityEngine(GalaxyProximityPolicy.Tuning tuning) {
        this.tuning = tuning == null ? GalaxyProximityPolicy.Tuning.DEFAULT : tuning;
        this.lockPolicy = new GalaxyProximityPolicy(this.tuning);
        this.unlockPolicy = new GalaxyProximityPolicy(this.tuning);
    }

    void syncSettings(long nextRevision, long nowElapsedMs) {
        if (revision == nextRevision) return;
        revision = nextRevision;
        acceptAfterElapsedMs = nowElapsedMs;
        addressChangeFar = null;
        resetDistanceEvidence();
        recordTransition("ANY", "WAITING", "sync_revision=" + nextRevision);
    }

    void syncUnlockSelection(long nextRevision) {
        if (unlockSelectionRevision == nextRevision) return;
        unlockSelectionRevision = nextRevision;
        unlockPolicy = new GalaxyProximityPolicy(tuning);
        upcoming = null;
        addressChangeFar = null;
    }

    long unlockSelectionRevision() { return unlockSelectionRevision; }

    void resetDistanceEvidence() {
        lockPolicy = new GalaxyProximityPolicy(tuning.withFarDbm(farDbm()));
        unlockPolicy = new GalaxyProximityPolicy(tuning);
        lastSampleAtMs = -1;
        departureFarRun = false;
    }

    void resetRanging(long nowElapsedMs) {
        acceptAfterElapsedMs = nowElapsedMs;
        resetDistanceEvidence();
        upcoming = null;
        addressChangeFar = null;
        observed = null;
        clearRefreshState();
    }

    void resetRangingAfterDisconnect(long now) {
        FarEvidence confirmedFar = recentFarForAddressChange(now);
        resetRanging(now);
        addressChangeFar = confirmedFar;
    }

    void resetRangingForAddressChange(long nextRevision, long now) {
        FarEvidence confirmedFar = recentFarForAddressChange(now);
        syncSettings(nextRevision, now);
        resetRanging(now);
        if (confirmedFar != null) {
            addressChangeFar = new FarEvidence(confirmedFar.atMs(), confirmedFar.profile(), true);
        }
    }

    private FarEvidence recentFarForAddressChange(long now) {
        FarEvidence far = addressChangeFar;
        return far != null && !far.awaitingNewAddressSample() && !unlockPathChosenThisApproach()
                && far.freshAt(now, tuning.requestAgeMs()) ? far : null;
    }

    void changeSampleSource() {
        lockPolicy.changeSampleSource();
        unlockPolicy.changeSampleSource();
        departureFarRun = false;
    }

    boolean sampleFresh(long now) {
        return lastSampleAtMs >= 0 && now - lastSampleAtMs <= tuning.sampleAgeMs();
    }

    int lastRssi() { return lastRssi; }

    int smoothedRssi(ControlDirection direction) {
        int smoothed = activePolicy(direction).smoothedRssi();
        return smoothed == Integer.MIN_VALUE ? lastRssi : smoothed;
    }

    int farDbm() { return lockProfile == null ? tuning.farDbm() : lockProfile.dbm(); }

    GalaxyUnlockProfiles.Choice lockProfile() { return lockProfile; }

    void selectLockProfile(GalaxyUnlockProfiles.Choice choice) {
        if (java.util.Objects.equals(lockProfile, choice)) return;
        lockProfile = choice;
        lockPolicy = new GalaxyProximityPolicy(tuning.withFarDbm(farDbm()));
        departureFarRun = false;
    }

    void markUnlocked() {
        unlockPolicy.markUnlocked();
        unlockPath = UnlockPath.REGULAR_UNLOCK;
        unlockPathReachedNear = true;
    }

    void markOfficialWakeChosen(long nowElapsedMs) {
        unlockPath = UnlockPath.OFFICIAL_WAKE;
        unlockPathReachedNear = sampleFresh(nowElapsedMs) && unlockPolicy.visit() == GalaxyProximityPolicy.Visit.NEAR;
        wakeRearmAfterMs = -1L;
        lastWakeActivityAtMs = nowElapsedMs;
        recordTransition("WAKE", "CHOSEN", "official_wake_accepted");
    }

    private void clearUnlockPath() {
        unlockPath = UnlockPath.NONE;
        unlockPathReachedNear = false;
        wakeRearmAfterMs = -1L;
        lastWakeActivityAtMs = -1L;
    }

    boolean officialWakeChosen() {
        return unlockPath == UnlockPath.OFFICIAL_WAKE;
    }

    boolean unlockPathChosenThisApproach() {
        return unlockPath != UnlockPath.NONE;
    }

    void beginDepartureFarRun() {
        departureFarRun = lockPolicy.signalBand() == GalaxyProximityPolicy.Band.FAR;
    }

    boolean inDepartureFarRun() {
        return departureFarRun;
    }

    void clearDepartureFarRun() {
        departureFarRun = false;
    }

    boolean unlockedThisVisit() {
        return unlockPolicy.unlockedThisVisit();
    }

    boolean tryRelockRecovery(boolean freshConfirmedLocked, long lockObservedWallMs,
                              long unlockDispatchedWallMs, long nowElapsedMs) {
        if (unlockPolicy.tryRelockRecovery(freshConfirmedLocked, lockObservedWallMs,
                unlockDispatchedWallMs, nowElapsedMs)) {
            recordTransition("UNLOCK:NEAR", "UNLOCK:WAITING", "relock_recovery");
            return true;
        }
        return false;
    }

    void setAclConnected(boolean connected, long at) {
        // A connection event timestamps the end of the wait, even before the next range sample.
        if (connected) observeWakeSilence(at);
        observeBoundLink(connected ? GattState.PRESENT : GattState.ABSENT, at);
    }

    void observeBoundLink(GattState state, long at) {
        if (state == GattState.UNKNOWN) return;
        if (state == GattState.ABSENT) {
            if (boundLink == GattState.PRESENT && officialWakeChosen()) {
                // Radio silence while the link was up does not count towards an abandoned wake.
                lastWakeActivityAtMs = Math.max(lastWakeActivityAtMs, at);
            } else {
                observeWakeSilence(at);
            }
        }
        if (state != boundLink) {
            recordTransition("LINK_" + boundLink, "LINK_" + state, "bound_link_changed");
            boundLink = state;
        }
    }

    long revision() {
        return revision;
    }

    GalaxyUnlockProfiles.Choice upcoming() {
        return upcoming;
    }

    void armUnlockFromConfirmedFar(GalaxyUnlockProfiles.Choice profile) {
        upcoming = profile;
        unlockPolicy.armFromConfirmedFar(profile);
    }

    void selectUnlockProfile(Supplier<GalaxyUnlockProfiles.Choice> chooser) {
        GalaxyUnlockProfiles.Choice next = chooser.get();
        if (next == null && upcoming != null) unlockPolicy = new GalaxyProximityPolicy(tuning);
        if (addressChangeFar != null && !addressChangeFar.profile().equals(next)) addressChangeFar = null;
        upcoming = next;
    }

    boolean acceptsSample(CarTransport.Sample sample) {
        long at = sample.atElapsedMs();
        long now = sample.nowElapsedMs();
        return at >= acceptAfterElapsedMs && at <= now && at > lastSampleAtMs
                && now - at <= tuning.sampleAgeMs() && sample.rssi() > -127 && sample.rssi() < 0;
    }

    boolean recordSample(CarTransport.Sample sample, boolean lockEnabled, boolean unlockEnabled,
                         Supplier<GalaxyUnlockProfiles.Choice> profileChooser) {
        return recordSample(sample, lockEnabled, unlockEnabled, false, profileChooser);
    }

    boolean recordSample(CarTransport.Sample sample, boolean lockEnabled, boolean unlockEnabled,
                         boolean allowApproachFallback, Supplier<GalaxyUnlockProfiles.Choice> profileChooser) {
        if (!acceptsSample(sample)) return false;
        long at = sample.atElapsedMs();
        long now = sample.nowElapsedMs();
        if (lastSampleAtMs >= 0 && at - lastSampleAtMs > tuning.sampleAgeMs()) {
            departureFarRun = false;
        }
        if (unlockEnabled) {
            restoreFarAfterAddressChange(now, profileChooser);
        } else {
            addressChangeFar = null;
            unlockPolicy.clearApproach();
        }
        GalaxyProximityPolicy.Visit prevLockVisit = lockPolicy.visit();
        GalaxyProximityPolicy.Visit prevUnlockVisit = unlockPolicy.visit();
        int rssi = sample.rssi();
        if (lockEnabled) lockPolicy.receive(rssi, at, now);
        boolean approachFallback = false;
        if (unlockEnabled) {
            boolean trackApproach = allowApproachFallback && !unlockPathChosenThisApproach()
                    && prevUnlockVisit == GalaxyProximityPolicy.Visit.WAITING;
            if (upcoming == null || rssi <= tuning.farDbm() || trackApproach) {
                selectUnlockProfile(profileChooser);
            }
            if (upcoming != null) {
                unlockPolicy.receive(rssi, at, now, upcoming, trackApproach);
                observeUnlockPath(at, prevUnlockVisit);
                GalaxyProximityPolicy.Proposal proposal = unlockPolicy.pending(now);
                approachFallback = proposal != null && proposal.approachFallback();
                if (approachFallback || (prevUnlockVisit == GalaxyProximityPolicy.Visit.AWAY
                        && unlockPolicy.signalBand() == GalaxyProximityPolicy.Band.NEAR)) {
                    // A returning owner can meet the unlock threshold during the old departure run.
                    lockPolicy.consume();
                    departureFarRun = false;
                }
                if (unlockPolicy.sustainedFarAt(now) && !unlockPathChosenThisApproach()) {
                    addressChangeFar = new FarEvidence(at, unlockPolicy.sensitivity(), false);
                } else if (unlockPolicy.visit() == GalaxyProximityPolicy.Visit.NEAR) {
                    addressChangeFar = null;
                }
            }
        }
        if (lockPolicy.visit() != prevLockVisit) {
            recordTransition("LOCK:" + prevLockVisit, "LOCK:" + lockPolicy.visit(), "rssi=" + rssi);
        }
        if (lockPolicy.signalBand() != GalaxyProximityPolicy.Band.FAR || rssi > farDbm()) {
            departureFarRun = false;
        }
        if (unlockEnabled && unlockPolicy.visit() != prevUnlockVisit) {
            String reason = approachFallback ? "approach_fallback, " : "";
            recordTransition("UNLOCK:" + prevUnlockVisit, "UNLOCK:" + unlockPolicy.visit(), reason + "rssi=" + rssi);
        }
        lastSampleAtMs = at;
        lastRssi = rssi;
        return true;
    }

    private void restoreFarAfterAddressChange(long now, Supplier<GalaxyUnlockProfiles.Choice> profileChooser) {
        FarEvidence far = addressChangeFar;
        if (far == null || !far.awaitingNewAddressSample()) return;
        addressChangeFar = null;
        if (unlockPathChosenThisApproach() || !far.freshAt(now, tuning.requestAgeMs())
                || !far.profile().equals(profileChooser.get())) return;
        armUnlockFromConfirmedFar(far.profile());
        recordTransition("UNLOCK:WAITING", "UNLOCK:AWAY", "same_vehicle_address_change");
    }

    boolean wakeMayBeAbandoned(long at) {
        return officialWakeChosen() && !unlockPathReachedNear && boundLink != GattState.PRESENT
                && wakeRearmAfterMs < 0L && at - lastWakeActivityAtMs >= ABANDONED_WAKE_SILENCE_MS;
    }

    private void observeWakeSilence(long at) {
        if (wakeMayBeAbandoned(at)) wakeRearmAfterMs = lastWakeActivityAtMs + ABANDONED_WAKE_SILENCE_MS;
    }

    private void observeUnlockPath(long at, GalaxyProximityPolicy.Visit previousVisit) {
        if (unlockPath == UnlockPath.NONE) return;
        // A sample received after a link check can have been taken before the silence threshold.
        if (at < wakeRearmAfterMs) wakeRearmAfterMs = -1L;
        observeWakeSilence(at);
        lastWakeActivityAtMs = Math.max(lastWakeActivityAtMs, at);
        GalaxyProximityPolicy.Visit visit = unlockPolicy.visit();
        if (visit == GalaxyProximityPolicy.Visit.NEAR) unlockPathReachedNear = true;
        // The first far reading may still belong to the approach that already chose a path.
        if ((unlockPathReachedNear || wakeRearmAfterMs >= 0L)
                && previousVisit != visit && visit == GalaxyProximityPolicy.Visit.AWAY) {
            clearUnlockPath();
        }
    }

    GalaxyProximityPolicy.Proposal nextProposal(long nowElapsedMs) {
        GalaxyProximityPolicy.Proposal lock = lockPolicy.pending(nowElapsedMs);
        GalaxyProximityPolicy.Proposal unlock = unlockPolicy.pending(nowElapsedMs);
        if (lock != null && lock.direction() == ControlDirection.LOCK) return lock;
        return unlock != null && unlock.direction() == ControlDirection.UNLOCK ? unlock : null;
    }

    GalaxyProximityPolicy activePolicy(ControlDirection direction) {
        return direction == ControlDirection.LOCK ? lockPolicy : unlockPolicy;
    }

    GalaxyProximityPolicy.Proposal observed() {
        return observed;
    }

    void setWaitingReason(String reason) {
        this.waitingReason = reason == null ? "" : reason;
    }

    /** Returns the cancelled waiting reason if an observed proposal was dropped or changed, else empty. */
    String observeProposal(GalaxyProximityPolicy.Proposal next) {
        if (observed == next) return "";
        String cancelledReason = observed != null ? waitingReason : "";
        observed = next;
        clearRefreshState();
        return cancelledReason;
    }

    boolean beginRefreshIfNeeded(long nowElapsedMs) {
        if (refreshRequested) return false;
        refreshRequested = true;
        refreshRequestedAtMs = nowElapsedMs;
        return true;
    }

    boolean isRefreshTimedOut(long nowElapsedMs, long timeoutMs) {
        return refreshRequested && refreshRequestedAtMs >= 0 && nowElapsedMs - refreshRequestedAtMs >= timeoutMs;
    }

    void consumeProposal(ControlDirection direction) {
        recordTransition("PROPOSAL:" + direction, "CONSUMED", waitingReason.isEmpty() ? "completed" : waitingReason);
        activePolicy(direction).consume();
        observed = null;
        clearRefreshState();
    }

    List<TransitionEntry> recentTransitions() {
        return List.copyOf(transitions);
    }

    private void recordTransition(String fromState, String toState, String detail) {
        transitions.add(new TransitionEntry(System.currentTimeMillis(), fromState, toState,
                detail == null ? "" : detail));
        if (transitions.size() > 20) transitions.remove(0);
    }

    boolean isProposalValid(ControlDirection direction, long currentRevision, long nowElapsedMs,
                            GalaxyProximityPolicy.Proposal proposal, LocalDateTime wallClockNow) {
        GalaxyProximityPolicy policy = activePolicy(direction);
        return revision == currentRevision
                && policy.pending(nowElapsedMs) == proposal
                && (direction == ControlDirection.LOCK || policy.sensitivity().activeAt(wallClockNow));
    }

    void reset() {
        revision = -1;
        unlockSelectionRevision = -1;
        upcoming = null;
        lockProfile = null;
        addressChangeFar = null;
        resetDistanceEvidence();
        observed = null;
        clearRefreshState();
        boundLink = GattState.UNKNOWN;
        clearUnlockPath();
        departureFarRun = false;
        transitions.clear();
    }

    GalaxyUnlockProfiles.Choice effectiveUnlockProfile() {
        return upcoming == null || unlockPolicy.visit() == GalaxyProximityPolicy.Visit.WAITING
                ? upcoming : unlockPolicy.sensitivity();
    }

    private void clearRefreshState() {
        refreshRequested = false;
        refreshRequestedAtMs = -1;
        waitingReason = "";
    }
}
