package com.otrong.carcontrol.phone;

import org.junit.Test;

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

    @Test public void requiresFreshConfirmedLockAfterUnlockForSecondaryUnlockRecovery() {
        assertTrue(GalaxyKeyLockDeliveryPolicy.hasFreshConfirmedLock(true, 15_000L, 10_000L, 105_000L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.hasFreshConfirmedLock(true, 15_000L, 10_000L, 105_001L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.hasFreshConfirmedLock(true, 10_000L, 10_000L, 20_000L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.hasFreshConfirmedLock(false, 15_000L, 10_000L, 20_000L));
    }
}
