package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.time.LocalDateTime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class CarProximityEngineTest {
    @Test public void tunedEngineGeneratesProposalsAndRespectsRevisionReset() {
        CarProximityEngine engine = new CarProximityEngine(GalaxyProximityPolicy.Tuning.VEHICLE_TUNED);
        GalaxyUnlockProfiles.Choice profile = GalaxyUnlockProfiles.fallback(GalaxyProximityPolicy.NEAR_DBM);
        engine.syncSettings(1, 10_000);

        // Samples older than acceptAfterElapsedMs are ignored.
        assertFalse(engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -90, 9_500, 10_100, "ble_scan"),
                false, true, () -> profile));

        long t = 11_000;
        for (int i = 0; i < 4; i++) {
            assertTrue(engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -92, t + i * 3_000L, t + i * 3_000L, "ble_scan"),
                    false, true, () -> profile));
        }
        assertEquals(GalaxyProximityPolicy.Visit.AWAY, engine.activePolicy(ControlDirection.UNLOCK).visit());

        t += 12_000;
        for (int i = 0; i < 4; i++) {
            assertTrue(engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -62, t + i * 500L, t + i * 500L, "ble_scan"),
                    false, true, () -> profile));
        }
        GalaxyProximityPolicy.Proposal unlock = engine.nextProposal(t + 1_500);
        assertNotNull(unlock);
        assertEquals(ControlDirection.UNLOCK, unlock.direction());
        assertTrue(engine.isProposalValid(ControlDirection.UNLOCK, 1, t + 1_500, unlock, LocalDateTime.now()));

        // Revision change resets pending evidence.
        engine.syncSettings(2, t + 2_000);
        assertNull(engine.nextProposal(t + 2_000));
    }

    @Test public void refreshFallbackTimeoutAndCapabilityPackContract() {
        CarProximityEngine engine = new CarProximityEngine();
        assertTrue(engine.beginRefreshIfNeeded(1_000));
        assertFalse(engine.beginRefreshIfNeeded(2_000));
        assertFalse(engine.isRefreshTimedOut(8_999, CarProximityEngine.DEFAULT_REFRESH_TIMEOUT_MS));
        assertTrue(engine.isRefreshTimedOut(9_000, CarProximityEngine.DEFAULT_REFRESH_TIMEOUT_MS));

        ModuleRegistry.CarKey galaxyKey = ModuleRegistry.CarKey.forBrand(BrandConfig.GALAXY);
        assertNotNull(galaxyKey);
        CapabilityPack pack = galaxyKey.capabilityPack();
        assertEquals(BrandConfig.GALAXY, pack.brand());
        assertTrue(pack.supportsProximity(CarAction.LOCK, ControlDirection.LOCK));
        assertTrue(pack.supportsProximity(CarAction.LOCK, ControlDirection.UNLOCK));
        assertFalse(pack.supportsProximity(CarAction.FIND, null));
    }
}
