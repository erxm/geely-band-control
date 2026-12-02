package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class GalaxyKeyPowerSavePolicyTest {
    @Test public void entersAwayIdleOnlyAfterThreeMinutesScreenOffWithoutVehicleActivity() {
        assertFalse(GalaxyKeyPowerSavePolicy.isAwayIdle(true, false, false, 0L, 0L, 200_000L));
        assertFalse(GalaxyKeyPowerSavePolicy.isAwayIdle(false, true, false, 0L, 1_000L, 200_000L));
        assertFalse(GalaxyKeyPowerSavePolicy.isAwayIdle(false, false, true, 0L, 1_000L, 200_000L));
        assertFalse(GalaxyKeyPowerSavePolicy.isAwayIdle(false, false, false, 50_000L, 1_000L, 200_000L));
        assertTrue(GalaxyKeyPowerSavePolicy.isAwayIdle(false, false, false, 10_000L, 1_000L, 190_000L));
    }

    @Test public void adjustsTickAndConnectedRssiIntervals() {
        assertEquals(GalaxyKeyPowerSavePolicy.ACTIVE_TICK_INTERVAL_MS,
                GalaxyKeyPowerSavePolicy.tickIntervalMs(true, true));
        assertEquals(GalaxyKeyPowerSavePolicy.IDLE_TICK_INTERVAL_MS,
                GalaxyKeyPowerSavePolicy.tickIntervalMs(false, false));
        assertEquals(GalaxyKeyPowerSavePolicy.AWAY_TICK_INTERVAL_MS,
                GalaxyKeyPowerSavePolicy.tickIntervalMs(false, true));
        assertEquals(GalaxyKeyPowerSavePolicy.NORMAL_CONNECTED_RSSI_INTERVAL_MS,
                GalaxyKeyPowerSavePolicy.connectedRssiIntervalMs(false));
        assertEquals(GalaxyKeyPowerSavePolicy.DRIVING_CONNECTED_RSSI_INTERVAL_MS,
                GalaxyKeyPowerSavePolicy.connectedRssiIntervalMs(true));
    }
}
