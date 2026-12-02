package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class GalaxyKeyLockDeliveryPolicyTest {
    @Test public void detectsStaleNotificationsAndSchedulesSingleLockRetryOnly() {
        assertTrue(GalaxyKeyLockDeliveryPolicy.isStaleNotification(0L, 100_000L));
        assertTrue(GalaxyKeyLockDeliveryPolicy.isStaleNotification(10_000L, 70_000L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.isStaleNotification(10_000L, 69_999L));

        assertTrue(GalaxyKeyLockDeliveryPolicy.shouldScheduleRetry(
                ControlDirection.LOCK, true, true, true, false));
        assertFalse(GalaxyKeyLockDeliveryPolicy.shouldScheduleRetry(
                ControlDirection.UNLOCK, true, true, true, false));
        assertFalse(GalaxyKeyLockDeliveryPolicy.shouldScheduleRetry(
                ControlDirection.LOCK, true, false, true, false));
        assertFalse(GalaxyKeyLockDeliveryPolicy.shouldScheduleRetry(
                ControlDirection.LOCK, true, true, true, true));
    }

    @Test public void allowsRetryOnlyAfterSixSecondsWhileStillFarAndUnconfirmed() {
        assertFalse(GalaxyKeyLockDeliveryPolicy.canRetryNow(
                false, true, true, true, -90, -90, -85, true, true, false, false, 5_999L));
        assertTrue(GalaxyKeyLockDeliveryPolicy.canRetryNow(
                false, true, true, true, -90, -90, -85, true, true, false, false, 6_000L));
        // Exceeding 15s max retry window (e.g., 120s suspend) or not in LEFT visit must block retry.
        assertFalse(GalaxyKeyLockDeliveryPolicy.canRetryNow(
                false, true, true, true, -90, -90, -85, true, true, false, false, 15_001L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.canRetryNow(
                false, true, true, true, -90, -90, -85, true, false, false, false, 6_000L));
        // Turning back (raw RSSI -68 / leaving FAR band) must cancel & block retry even if smoothed is -92.
        assertTrue(GalaxyKeyLockDeliveryPolicy.shouldCancelRetry(true, -68, -85, false, false, false));
        assertFalse(GalaxyKeyLockDeliveryPolicy.canRetryNow(
                false, true, true, true, -68, -92, -85, false, true, false, false, 6_000L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.canRetryNow(
                false, true, true, true, -90, -92, -85, true, true, false, true, 6_000L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.canRetryNow(
                true, true, true, true, -90, -90, -85, true, true, false, false, 6_000L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.canRetryNow(
                false, true, true, true, -90, -90, -85, true, true, true, false, 6_000L));
    }

    @Test public void eachLockRetryWaitsForItsOwnSingleRefresh() {
        var first = new GalaxyKeyLockDeliveryPolicy.PendingRetry(5_000L, 100_000L, 1L);
        assertFalse(first.refreshFinished());
        assertTrue(first.beginRefresh());
        assertFalse(first.refreshFinished());
        assertFalse(first.beginRefresh());

        var next = new GalaxyKeyLockDeliveryPolicy.PendingRetry(20_000L, 115_000L, 1L);
        first.finishRefresh();
        assertTrue(first.refreshFinished());
        assertFalse(first.beginRefresh());
        assertFalse(next.refreshFinished());
        assertTrue(next.beginRefresh());
    }

    @Test public void requiresFreshConfirmedLockAfterUnlockForSecondaryUnlockRecovery() {
        assertTrue(GalaxyKeyLockDeliveryPolicy.hasFreshConfirmedLock(true, 15_000L, 10_000L, 105_000L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.hasFreshConfirmedLock(true, 15_000L, 10_000L, 105_001L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.hasFreshConfirmedLock(true, 10_000L, 10_000L, 20_000L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.hasFreshConfirmedLock(false, 15_000L, 10_000L, 20_000L));
    }

    @Test public void requiresNewExplicitUnlockedEvidenceForLynkLockRetry() {
        var unlocked = new GalaxyKeyLockDeliveryPolicy.LockEvidence(true, false, 101_000L);
        var locked = new GalaxyKeyLockDeliveryPolicy.LockEvidence(true, true, 101_000L);
        assertTrue(GalaxyKeyLockDeliveryPolicy.confirmedUnlockedAfter(unlocked, 100_000L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.confirmedUnlockedAfter(unlocked, 101_000L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.confirmedUnlockedAfter(locked, 100_000L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.confirmedUnlockedAfter(GalaxyKeyLockDeliveryPolicy.LockEvidence.CONFLICT, 100_000L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.confirmedUnlockedAfter(GalaxyKeyLockDeliveryPolicy.LockEvidence.UNKNOWN, 100_000L));
    }

    @Test public void renewedNoticeMustBeNewerThanDispatchAndFreshOnTheSameClock() {
        assertTrue(GalaxyKeyLockDeliveryPolicy.isNoticeRenewedAfter(101_000L, 100_000L, 105_000L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.isNoticeRenewedAfter(100_000L, 100_000L, 105_000L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.isNoticeRenewedAfter(99_000L, 100_000L, 105_000L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.isNoticeRenewedAfter(101_000L, 100_000L, 100_000L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.isNoticeRenewedAfter(101_000L, 100_000L, 161_000L));
    }

    @Test public void resolvesLockEvidenceByNewestTimestampAndRejectsSameTimeConflict() {
        var olderLockedNotice = new GalaxyKeyLockDeliveryPolicy.LockEvidence(true, true, 100_000L);
        var newerUnlockedWidget = new GalaxyKeyLockDeliveryPolicy.LockEvidence(true, false, 101_000L);
        var resolved1 = GalaxyKeyLockDeliveryPolicy.resolveLockEvidence(olderLockedNotice, newerUnlockedWidget);
        assertTrue(resolved1.known());
        assertFalse(resolved1.locked());
        assertEquals(101_000L, resolved1.observedWallMs());

        var olderUnlockedNotice = new GalaxyKeyLockDeliveryPolicy.LockEvidence(true, false, 100_000L);
        var newerLockedWidget = new GalaxyKeyLockDeliveryPolicy.LockEvidence(true, true, 101_000L);
        var resolved2 = GalaxyKeyLockDeliveryPolicy.resolveLockEvidence(olderUnlockedNotice, newerLockedWidget);
        assertTrue(resolved2.known());
        assertTrue(resolved2.locked());
        assertEquals(101_000L, resolved2.observedWallMs());

        var sameTimeConflict = GalaxyKeyLockDeliveryPolicy.resolveLockEvidence(
                new GalaxyKeyLockDeliveryPolicy.LockEvidence(true, true, 101_000L), newerUnlockedWidget);
        assertFalse(sameTimeConflict.known());
        assertTrue(sameTimeConflict.conflict());
    }
}
