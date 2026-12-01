package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class WearDiscoveryTest {
    @Test public void freshInstallKeepsVelaAvailableUntilAWatchIsConfirmed() {
        WearDiscovery discovery = new WearDiscovery(false);

        assertFalse(discovery.updateConnections(false, false));
        assertTrue(discovery.shouldRunVela(false, false));
        assertTrue(discovery.updateConnections(true, false));
        assertTrue(discovery.prefersWatch());
        assertTrue(discovery.shouldRunVela(true, false));
        assertTrue(discovery.shouldRunVela(false, true));
        assertFalse(discovery.shouldRunVela(false, false));
    }

    @Test public void rememberedWatchWaitsPassivelyAfterRestartAndProbesOnDisconnect() {
        WearDiscovery discovery = new WearDiscovery(true);

        assertFalse(discovery.updateConnections(false, false));
        assertFalse(discovery.shouldRunVela(false, false));
        assertFalse(discovery.updateConnections(true, false));
        assertTrue(discovery.updateConnections(false, false));
        assertFalse(discovery.updateConnections(false, false));
        assertTrue(discovery.shouldRunVela(true, false));
        assertFalse(discovery.shouldRunVela(false, false));
    }

    @Test public void confirmedVelaKeepsPollingAndSupportsBothTransports() {
        WearDiscovery discovery = new WearDiscovery(true);

        assertFalse(discovery.updateConnections(false, true));
        assertFalse(discovery.prefersWatch());
        assertTrue(discovery.shouldRunVela(false, false));
        assertFalse(discovery.updateConnections(false, false));
        assertTrue(discovery.shouldRunVela(false, false));
        assertFalse(discovery.updateConnections(true, true));
        assertTrue(discovery.shouldRunVela(false, false));
        assertTrue(discovery.updateConnections(true, false));
        assertTrue(discovery.prefersWatch());
    }
}
