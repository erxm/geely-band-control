package com.otrong.carcontrol.phone;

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

    record TransitionEntry(long timeMs, String fromState, String toState, String detail) {}

    private final GalaxyProximityPolicy.Tuning tuning;
    private final List<TransitionEntry> transitions = new ArrayList<>();
    private GalaxyProximityPolicy lockPolicy;
    private GalaxyProximityPolicy unlockPolicy;
    private long revision = -1;
    private long acceptAfterElapsedMs;
    private int lastRssi;
    private long lastSampleAtMs = -1;
    private GalaxyUnlockProfiles.Choice upcoming;
    private GalaxyProximityPolicy.Proposal observed;
    private boolean refreshRequested;
    private long refreshRequestedAtMs = -1;
    private String waitingReason = "";
    private boolean aclConnected;

    CarProximityEngine() {
        this(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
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
        lockPolicy = new GalaxyProximityPolicy(tuning);
        unlockPolicy = new GalaxyProximityPolicy(tuning);
        lastSampleAtMs = -1;
        observed = null;
        clearRefreshState();
        recordTransition("ANY", "WAITING", "sync_revision=" + nextRevision);
    }

    void setAclConnected(boolean connected) {
        if (this.aclConnected != connected) {
            recordTransition("ACL_" + this.aclConnected, "ACL_" + connected, "acl_state_changed");
        }
        this.aclConnected = connected;
    }

    boolean aclConnected() {
        return aclConnected;
    }

    long revision() {
        return revision;
    }

    GalaxyUnlockProfiles.Choice upcoming() {
        return upcoming;
    }

    void selectUnlockProfile(Supplier<GalaxyUnlockProfiles.Choice> chooser) {
        upcoming = chooser.get();
    }

    boolean recordSample(CarTransport.Sample sample, long currentRevision, boolean unlockEnabled,
                         Supplier<GalaxyUnlockProfiles.Choice> profileChooser) {
        syncSettings(currentRevision, sample.nowElapsedMs());
        long at = sample.atElapsedMs();
        long now = sample.nowElapsedMs();
        if (at < acceptAfterElapsedMs) return false;
        GalaxyProximityPolicy.Visit prevLockVisit = lockPolicy.visit();
        GalaxyProximityPolicy.Visit prevUnlockVisit = unlockPolicy.visit();
        int rssi = sample.rssi();
        lockPolicy.receive(rssi, at, now);
        if (unlockEnabled) {
            if (upcoming == null || rssi <= tuning.farDbm()) {
                upcoming = profileChooser.get();
            }
            if (upcoming != null) {
                unlockPolicy.receive(rssi, at, now, upcoming);
            }
        }
        if (lockPolicy.visit() != prevLockVisit) {
            recordTransition("LOCK:" + prevLockVisit, "LOCK:" + lockPolicy.visit(), "rssi=" + rssi);
        }
        if (unlockEnabled && unlockPolicy.visit() != prevUnlockVisit) {
            recordTransition("UNLOCK:" + prevUnlockVisit, "UNLOCK:" + unlockPolicy.visit(), "rssi=" + rssi);
        }
        if (at > lastSampleAtMs && at <= now && now - at <= tuning.sampleAgeMs() && rssi > -127 && rssi < 0) {
            lastSampleAtMs = at;
            lastRssi = rssi;
        }
        return true;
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

    GalaxyProximityPolicy displayedPolicy(boolean lockEnabled) {
        return lockEnabled ? lockPolicy : unlockPolicy;
    }

    GalaxyProximityPolicy.Proposal observed() {
        return observed;
    }

    String waitingReason() {
        return waitingReason;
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
        observed = null;
        clearRefreshState();
        aclConnected = false;
    }

    String formatStatus(String baseStatus, boolean unlockEnabled, long nowElapsedMs) {
        if (!unlockEnabled || upcoming == null) return baseStatus;
        GalaxyUnlockProfiles.Choice effective = unlockPolicy.visit() == GalaxyProximityPolicy.Visit.WAITING
                ? upcoming : unlockPolicy.sensitivity();
        String status = baseStatus + "\n解锁档「" + effective.name() + "」 · " + effective.dbm() + " dBm";
        if (!effective.equals(upcoming)) {
            status += " · 下次「" + upcoming.name() + "」 " + upcoming.dbm() + " dBm";
        }
        long age = nowElapsedMs - lastSampleAtMs;
        if (lastSampleAtMs >= 0 && age <= tuning.sampleAgeMs()) {
            status += " · 当前 " + lastRssi + " dBm";
        }
        return status;
    }

    private void clearRefreshState() {
        refreshRequested = false;
        refreshRequestedAtMs = -1;
        waitingReason = "";
    }
}
