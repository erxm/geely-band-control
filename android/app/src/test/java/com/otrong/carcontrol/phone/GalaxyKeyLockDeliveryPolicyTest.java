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
                false, true, true, true, -90, -85, false, 5_999L));
        assertTrue(GalaxyKeyLockDeliveryPolicy.canRetryNow(
                false, true, true, true, -90, -85, false, 6_000L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.canRetryNow(
                true, true, true, true, -90, -85, false, 6_000L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.canRetryNow(
                false, true, true, true, -80, -85, false, 6_000L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.canRetryNow(
                false, true, true, true, -90, -85, true, 6_000L));
    }

    @Test public void requiresFreshConfirmedLockForSecondaryUnlockRecovery() {
        assertTrue(GalaxyKeyLockDeliveryPolicy.hasFreshConfirmedLock(true, 10_000L, 100_000L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.hasFreshConfirmedLock(true, 10_000L, 100_001L));
        assertFalse(GalaxyKeyLockDeliveryPolicy.hasFreshConfirmedLock(false, 10_000L, 20_000L));
    }
}
