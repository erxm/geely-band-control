package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class LynkKeyWakeTest {
    private static final String BOUND = "AA:BB:CC:DD:EE:FF";
    private static final String OTHER = "AA:BB:CC:DD:EE:01";
    private static final long NOW = 10_000L;
    private static final LynkKeyAutomation.Run UNLOCK = new LynkKeyAutomation.Run(1, BOUND, true, false);

    @Test public void requiresUnlockMonitoringAndBoundVehicle() {
        var current = sample(BOUND, -80, NOW);
        assertTrue(LynkKeyService.acceptsWakeAdvertisement(UNLOCK, current));
        assertFalse(LynkKeyService.acceptsWakeAdvertisement(null, current));
        var lockOnly = new LynkKeyAutomation.Run(2, BOUND, false, true);
        assertFalse(LynkKeyService.acceptsWakeAdvertisement(lockOnly, current));
        assertFalse(LynkKeyService.acceptsWakeAdvertisement(UNLOCK, sample(OTHER, -80, NOW)));
    }

    @Test public void rejectsStaleFutureAndInvalidSamples() {
        assertTrue(LynkKeyService.acceptsWakeAdvertisement(UNLOCK, sample(BOUND, -80, NOW - 4_000L)));
        assertFalse(LynkKeyService.acceptsWakeAdvertisement(UNLOCK, sample(BOUND, -80, NOW - 4_001L)));
        assertFalse(LynkKeyService.acceptsWakeAdvertisement(UNLOCK, sample(BOUND, -80, NOW + 1L)));
        assertFalse(LynkKeyService.acceptsWakeAdvertisement(UNLOCK, sample(BOUND, -80, 0L)));
        assertFalse(LynkKeyService.acceptsWakeAdvertisement(UNLOCK, sample(BOUND, -127, NOW)));
        assertFalse(LynkKeyService.acceptsWakeAdvertisement(UNLOCK, sample(BOUND, 0, NOW)));
    }

    @Test public void requiresTheSeparateWakeSwitchAndAnActiveUnlockChoice() {
        var morning = LocalDateTime.of(2026, 12, 2, 8, 30);
        var work = new GalaxyUnlockProfiles.Choice("Work", -68,
                List.of(new GalaxyUnlockProfiles.Period(GalaxyUnlockProfiles.EVERY_DAY, 480, 540)));
        assertTrue(LynkKeyService.permitsOfficialWake(UNLOCK, true, work, morning));
        assertFalse(LynkKeyService.permitsOfficialWake(UNLOCK, false, work, morning));
        assertFalse(LynkKeyService.permitsOfficialWake(UNLOCK, true, null, morning));
        assertFalse(LynkKeyService.permitsOfficialWake(UNLOCK, true, work, morning.plusHours(1)));
        var lockOnly = new LynkKeyAutomation.Run(2, BOUND, false, true);
        assertFalse(LynkKeyService.permitsOfficialWake(lockOnly, true, work, morning));
    }

    private static CarTransport.Sample sample(String address, int rssi, long at) {
        return new CarTransport.Sample(address, rssi, at, NOW, "ble_scan");
    }
}
