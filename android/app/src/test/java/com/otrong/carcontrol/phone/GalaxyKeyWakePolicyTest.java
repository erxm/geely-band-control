package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class GalaxyKeyWakePolicyTest {
    @Test public void relaxesWakeThresholdAfterLongAbsence() {
        assertEquals(GalaxyKeyWakePolicy.NORMAL_WAKE_DBM,
                GalaxyKeyWakePolicy.wakeThresholdDbm(100_000L, 200_000L));
        assertEquals(GalaxyKeyWakePolicy.LONG_ABSENCE_WAKE_DBM,
                GalaxyKeyWakePolicy.wakeThresholdDbm(100_000L, 100_000L + GalaxyKeyWakePolicy.LONG_ABSENCE_MS));
        assertEquals(GalaxyKeyWakePolicy.LONG_ABSENCE_WAKE_DBM,
                GalaxyKeyWakePolicy.wakeThresholdDbm(0L, 50_000L));
    }

    @Test public void gatesBeaconWakeOnLinkStateThresholdAndCooldown() {
        assertFalse(GalaxyKeyWakePolicy.shouldWakeOnBeacon(true, false, -80, 100_000L, 0L, 120_000L));
        assertFalse(GalaxyKeyWakePolicy.shouldWakeOnBeacon(false, true, -80, 100_000L, 0L, 120_000L));
        assertFalse(GalaxyKeyWakePolicy.shouldWakeOnBeacon(false, false, -96, 100_000L, 0L, 120_000L));
        assertTrue(GalaxyKeyWakePolicy.shouldWakeOnBeacon(false, false, -94, 100_000L, 0L, 120_000L));
        assertFalse(GalaxyKeyWakePolicy.shouldWakeOnBeacon(false, false, -94, 100_000L, 118_000L, 120_000L));
        assertTrue(GalaxyKeyWakePolicy.shouldWakeOnBeacon(false, false, -94, 100_000L, 115_000L, 120_000L));
    }

    @Test public void gatesScreenOnWakeWithinThirtySecondsOfLastBeacon() {
        assertTrue(GalaxyKeyWakePolicy.shouldWakeOnScreenOn(true, false, false, 100_000L, 0L, 125_000L));
        assertFalse(GalaxyKeyWakePolicy.shouldWakeOnScreenOn(true, false, false, 90_000L, 0L, 125_000L));
        assertFalse(GalaxyKeyWakePolicy.shouldWakeOnScreenOn(true, true, false, 100_000L, 0L, 125_000L));
        assertFalse(GalaxyKeyWakePolicy.shouldWakeOnScreenOn(true, false, false, 100_000L, 122_000L, 125_000L));
    }
}
