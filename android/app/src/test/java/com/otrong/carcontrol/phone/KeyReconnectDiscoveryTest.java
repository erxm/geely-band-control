package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.*;

public final class KeyReconnectDiscoveryTest {
    private static final String FIRST = "02:00:00:00:10:01";
    private static final String SECOND = "02:00:00:00:10:02";

    @Test public void discoveryMatchesTheEntireSavedNameForBothBrands() {
        assertTrue(KeyReconnectDiscovery.matchesName("GeelyAuto", "geelyauto"));
        assertTrue(KeyReconnectDiscovery.matchesName("GeelyVehicle948", "GeelyVehicle948"));
        assertTrue(KeyReconnectDiscovery.matchesName("Lynk&CoVehicle007", "LYNK&COVEHICLE007"));
        assertFalse(KeyReconnectDiscovery.matchesName("Lynk&CoVehicle007", "Lynk&CoVehicle7"));
        assertFalse(KeyReconnectDiscovery.matchesName("GeelyAuto", "GeelyAuto nearby"));
        assertFalse(KeyReconnectDiscovery.matchesName("GeelyAuto", null));
        assertFalse(KeyReconnectDiscovery.matchesName("", ""));
    }

    @Test public void aNeverSeenAddressCanBecomeAReconnectCandidateAfterConsistentSamples() {
        var discovery = new KeyReconnectDiscovery();
        assertFalse(discovery.observe(FIRST, -90, 2_000, 2_000));
        assertFalse(discovery.observe(FIRST, -87, 2_999, 2_999));
        assertTrue(discovery.observe(FIRST, -86, 3_000, 3_000));
        assertEquals(FIRST, discovery.candidate(3_000));
        discovery.clear();
        assertEquals("", discovery.candidate(3_000));
    }

    @Test public void samplesFromTwoSameNameAddressesCannotBeCombined() {
        var discovery = new KeyReconnectDiscovery();
        assertFalse(discovery.observe(FIRST, -86, 2_000, 2_000));
        assertFalse(discovery.observe(SECOND, -82, 3_500, 3_500));
        assertFalse(discovery.observe(FIRST, -78, 4_500, 4_500));
        assertEquals("", discovery.candidate(4_500));
        assertTrue(discovery.observe(FIRST, -80, 5_500, 5_500));
        assertEquals(FIRST, discovery.candidate(5_500));
    }

    @Test public void weakRepeatedStaleAndFutureSamplesCannotStartOrExtendDiscovery() {
        var discovery = new KeyReconnectDiscovery();
        long expiry = GalaxyProximityPolicy.SAMPLE_AGE_MS;
        assertFalse(discovery.observe(FIRST, -96, 2_000, 2_000));
        assertFalse(discovery.observe(FIRST, -80, 2_001, 2_000));
        assertFalse(discovery.observe(FIRST, -80, 2_000, 2_001 + expiry));
        assertFalse(discovery.observe(FIRST, -90, 3_000, 3_000));
        assertFalse(discovery.observe(FIRST, -83, 3_000, 4_000));
        assertTrue(discovery.observe(FIRST, -83, 4_000, 4_000));
        assertFalse(discovery.observe(FIRST, -97, 5_000, 5_000));
        assertEquals("", discovery.candidate(4_001 + expiry));
    }
}
