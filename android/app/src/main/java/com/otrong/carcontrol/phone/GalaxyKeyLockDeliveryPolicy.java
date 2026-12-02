package com.otrong.carcontrol.phone;

/**
 * Safeguards automatic lock delivery when relying on a stale official notification snapshot,
 * and gates secondary unlock recovery on fresh confirmed LOCKED state.
 */
final class GalaxyKeyLockDeliveryPolicy {
    static final long STALE_NOTICE_MS = 60_000L;
    static final long RETRY_DELAY_MS = 6_000L;
    static final long MAX_RETRY_WINDOW_MS = 15_000L;
    static final long MAX_CONFIRMED_LOCK_AGE_MS = 90_000L;

    private GalaxyKeyLockDeliveryPolicy() {}

    static boolean isStaleNotification(long postedAtWallMs, long nowWallMs) {
        return postedAtWallMs <= 0L || nowWallMs < postedAtWallMs
                || (nowWallMs - postedAtWallMs) >= STALE_NOTICE_MS;
    }

    static boolean shouldScheduleRetry(ControlDirection direction, boolean deliveredViaNotification,
                                       boolean staleNotification, boolean autoLockEnabled,
                                       boolean confirmedLocked) {
        return direction == ControlDirection.LOCK
                && deliveredViaNotification
                && staleNotification
                && autoLockEnabled
                && !confirmedLocked;
    }

    static boolean shouldCancelRetry(boolean signalFresh, int rawRssi, int farDbm,
                                     boolean inFarBand, boolean confirmedLocked,
                                     boolean manualControlIntervened) {
        return !signalFresh || !inFarBand || rawRssi > farDbm || confirmedLocked || manualControlIntervened;
    }

    static boolean canRetryNow(boolean retryUsed, boolean autoLockEnabled,
                               boolean officialConnected, boolean signalFresh,
                               int rawRssi, int smoothedRssi, int farDbm,
                               boolean inFarBand, boolean inDepartureVisit,
                               boolean confirmedLocked, boolean manualControlIntervened,
                               long elapsedSinceDeliveryMs) {
        return !retryUsed
                && autoLockEnabled
                && officialConnected
                && signalFresh
                && inFarBand
                && inDepartureVisit
                && !confirmedLocked
                && !manualControlIntervened
                && elapsedSinceDeliveryMs >= RETRY_DELAY_MS
                && elapsedSinceDeliveryMs <= MAX_RETRY_WINDOW_MS
                && rawRssi <= farDbm
                && smoothedRssi <= farDbm;
    }

    static boolean hasFreshConfirmedLock(boolean confirmedLocked, long lockObservedAtMs,
                                         long unlockDispatchedAtMs, long nowMs) {
        return confirmedLocked
                && lockObservedAtMs > 0L
                && unlockDispatchedAtMs > 0L
                && lockObservedAtMs > unlockDispatchedAtMs
                && nowMs >= lockObservedAtMs
                && (nowMs - lockObservedAtMs) <= MAX_CONFIRMED_LOCK_AGE_MS;
    }
}
