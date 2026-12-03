package com.otrong.carcontrol.phone;

import java.time.Instant;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class GalaxyUnlockPreScanTest {
    private static final Instant WINDOW = Instant.parse("2026-12-03T00:00:00Z");
    private static final long WINDOW_ELAPSED_MS = 60_000L;

    @Test public void scansOnlyInThirtySecondsBeforeTheWindow() {
        assertEquals(WINDOW.minusSeconds(30), GalaxyUnlockPreScan.scanStart(WINDOW));
        assertFalse(GalaxyUnlockPreScan.active(WINDOW.minusMillis(30_001), WINDOW));
        assertTrue(GalaxyUnlockPreScan.active(WINDOW.minusSeconds(30), WINDOW));
        assertTrue(GalaxyUnlockPreScan.active(WINDOW.minusMillis(1), WINDOW));
        assertFalse(GalaxyUnlockPreScan.active(WINDOW, WINDOW));
    }

    @Test public void firstApproachUsesFreshFarEvidenceWithTheMatchedProfile() {
        GalaxyUnlockPreScan scan = new GalaxyUnlockPreScan();
        scan.start(WINDOW);
        collect(scan, -10_000, -500, -91);
        assertFalse(scan.samplePrecedesWindow(WINDOW, sample(0, -72)));
        var profile = GalaxyUnlockProfiles.fallback(-70);
        assertEquals(profile, scan.takeFarEvidence(WINDOW, WINDOW_ELAPSED_MS, () -> profile));
        assertNull(scan.takeFarEvidence(WINDOW, WINDOW_ELAPSED_MS, () -> profile));

        var engine = new CarProximityEngine();
        engine.armUnlockFromConfirmedFar(profile);
        for (long offset = 0; offset <= 2_000; offset += 500) {
            engine.recordSample(sample(offset, -72), false, true, () -> profile);
        }
        assertNull(engine.nextProposal(WINDOW_ELAPSED_MS + 2_000));
        for (long offset = 2_500; offset <= 5_000; offset += 500) {
            engine.recordSample(sample(offset, -66), false, true, () -> profile);
        }
        assertEquals(ControlDirection.UNLOCK, engine.nextProposal(WINDOW_ELAPSED_MS + 5_000).direction());
    }

    @Test public void rejectsNearStaleOrClearedEvidence() {
        GalaxyUnlockPreScan scan = new GalaxyUnlockPreScan();
        var profile = GalaxyUnlockProfiles.fallback(-75);
        scan.start(WINDOW);
        collect(scan, -13_000, -3_500, -90);
        assertNull(scan.takeFarEvidence(WINDOW, WINDOW_ELAPSED_MS, () -> profile));

        scan.start(WINDOW);
        collect(scan, -14_000, -4_000, -92);
        collect(scan, -3_500, -500, -66);
        assertNull(scan.takeFarEvidence(WINDOW, WINDOW_ELAPSED_MS, () -> profile));

        scan.start(WINDOW);
        collect(scan, -10_000, -500, -90);
        assertTrue(scan.samplePrecedesWindow(WINDOW.plusMillis(100),
                new CarTransport.Sample("key", -70, WINDOW_ELAPSED_MS - 100, WINDOW_ELAPSED_MS + 100, "BROADCAST")));
        scan.clear();
        assertNull(scan.takeFarEvidence(WINDOW, WINDOW_ELAPSED_MS, () -> profile));
    }

    @Test public void longestRangeRequiresItsOwnFarBandBeforeTheWindow() {
        GalaxyUnlockPreScan scan = new GalaxyUnlockPreScan();
        var profile = GalaxyUnlockProfiles.fallback(-90);
        scan.start(WINDOW);
        collect(scan, -13_000, -4_000, -94);
        collect(scan, -3_500, -500, -98);
        assertNull(scan.takeFarEvidence(WINDOW, WINDOW_ELAPSED_MS, () -> profile));

        scan.start(WINDOW);
        collect(scan, -10_000, -500, -95);
        assertEquals(profile, scan.takeFarEvidence(WINDOW, WINDOW_ELAPSED_MS, () -> profile));
    }

    private static void collect(GalaxyUnlockPreScan scan, long first, long last, int rssi) {
        for (long offset = first; offset <= last; offset += 500) {
            scan.record(WINDOW.plusMillis(offset), sample(offset, rssi));
        }
    }

    private static CarTransport.Sample sample(long offset, int rssi) {
        long at = WINDOW_ELAPSED_MS + offset;
        return new CarTransport.Sample("key", rssi, at, at, "BROADCAST");
    }
}
