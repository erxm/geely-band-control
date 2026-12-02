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

    @Test public void losingUnlockProfileCancelsUnlockWithoutResettingLockRanging() {
        CarProximityEngine engine = new CarProximityEngine();
        GalaxyUnlockProfiles.Choice profile = GalaxyUnlockProfiles.fallback(GalaxyProximityPolicy.NEAR_DBM);
        engine.syncSettings(1, 10_000);
        for (long at = 11_000; at <= 20_000; at += 3_000) {
            engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -92, at, at, "ble_scan"),
                    true, true, () -> profile);
        }
        for (long at = 23_000; at <= 24_500; at += 500) {
            engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -62, at, at, "ble_scan"),
                    true, true, () -> profile);
        }
        assertEquals(ControlDirection.UNLOCK, engine.nextProposal(24_500).direction());

        engine.selectUnlockProfile(() -> null);
        assertNull(engine.nextProposal(24_500));
        assertEquals(GalaxyProximityPolicy.Visit.NEAR, engine.activePolicy(ControlDirection.LOCK).visit());

        engine.resetRanging(25_000);
        assertEquals(GalaxyProximityPolicy.Visit.WAITING, engine.activePolicy(ControlDirection.LOCK).visit());
        assertFalse(engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -62, 24_900, 25_100, "ble_scan"),
                true, true, () -> profile));
    }

    @Test public void abandonedFarWakeReleasesOnNextFarConfirmationEvenWhenAclConnectsEarly() {
        CarProximityEngine engine = new CarProximityEngine();
        GalaxyUnlockProfiles.Choice profile = GalaxyUnlockProfiles.fallback(GalaxyProximityPolicy.NEAR_DBM);
        engine.syncSettings(1, 1_000);
        // First visit: far beacon triggers official wake, never connects or enters near.
        assertTrue(engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -92, 2_000, 2_000, "ble_scan"),
                true, true, () -> profile));
        engine.markOfficialWakeChosen(2_000L);
        assertTrue(engine.unlockPathChosenThisApproach());

        // 62s silence, then second arrival: far beacon at 64s, early ACL connect at 66s, 8s far confirmation -> AWAY.
        long base = 64_000;
        assertTrue(engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -92, base, base, "ble_scan"),
                true, true, () -> profile));
        engine.setAclConnected(true);
        for (long at = base + 1_000; at <= base + 9_000; at += 1_000) {
            assertTrue(engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -92, at, at, "CONNECTION"),
                    true, true, () -> profile));
        }
        assertEquals(GalaxyProximityPolicy.Visit.AWAY, engine.activePolicy(ControlDirection.UNLOCK).visit());
        assertFalse(engine.unlockPathChosenThisApproach());

        // Approaching now generates UNLOCK normally.
        for (long at = base + 10_000; at <= base + 13_000; at += 1_000) {
            assertTrue(engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -68, at, at, "CONNECTION"),
                    true, true, () -> profile));
        }
        assertEquals(ControlDirection.UNLOCK, engine.nextProposal(base + 13_000).direction());
    }

    @Test public void unbrokenAclConnectionKeepsOfficialWakeLockedAcrossSilence() {
        CarProximityEngine engine = new CarProximityEngine();
        GalaxyUnlockProfiles.Choice profile = GalaxyUnlockProfiles.fallback(GalaxyProximityPolicy.NEAR_DBM);
        engine.syncSettings(1, 1_000);
        // Wake in far field, then connect ACL and stay connected across 62s silence.
        assertTrue(engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -92, 2_000, 2_000, "ble_scan"),
                true, true, () -> profile));
        engine.markOfficialWakeChosen(2_000L);
        engine.setAclConnected(true);

        long base = 64_000;
        for (long at = base; at <= base + 9_000; at += 1_000) {
            assertTrue(engine.recordSample(new CarTransport.Sample("AA:BB:CC:DD:EE:FF", -92, at, at, "CONNECTION"),
                    true, true, () -> profile));
        }
        assertEquals(GalaxyProximityPolicy.Visit.AWAY, engine.activePolicy(ControlDirection.UNLOCK).visit());
        // Must still hold OFFICIAL_WAKE because the link never disconnected.
        assertTrue(engine.officialWakeChosen());
        assertTrue(engine.unlockPathChosenThisApproach());
    }
}
