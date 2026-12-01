package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class GalaxyKeyAclTest {
    @Test public void onlyBoundAddressCanSupplyRecentLinkEvidence() {
        GalaxyKeyAcl acl = new GalaxyKeyAcl("bound");
        assertFalse(acl.observe("other", true, 1_000));
        assertFalse(acl.recentlyConnected(1_001));
        assertTrue(acl.observe("BOUND", true, 2_000));
        assertTrue(acl.recentlyConnected(2_001));
        assertFalse(acl.recentlyConnected(14_001));
    }

    @Test public void widgetRangingDoesNotNeedNotificationButBothRoutesRejectADisconnect() {
        GalaxyKeyAcl acl = new GalaxyKeyAcl("bound");
        assertTrue(acl.allowsConnectedRssi(false, false));
        assertFalse(acl.allowsConnectedRssi(true, false));
        assertTrue(acl.allowsConnectedRssi(true, true));

        acl.observe("bound", false, 1_000);
        assertFalse(acl.allowsConnectedRssi(false, false));
        assertFalse(acl.allowsConnectedRssi(true, true));

        acl.observe("bound", true, 2_000);
        assertTrue(acl.allowsConnectedRssi(false, false));
    }

    @Test public void sameVehicleDisconnectRevokesLinkEvidence() {
        GalaxyKeyAcl acl = new GalaxyKeyAcl("bound");
        acl.observe("bound", true, 1_000);
        assertFalse(acl.observe("other", false, 2_000));
        assertTrue(acl.recentlyConnected(2_001));
        assertTrue(acl.observe("bound", false, 3_000));
        assertFalse(acl.recentlyConnected(3_001));
        assertTrue(acl.disconnected());
        assertTrue(acl.observe("bound", true, 4_000));
        assertFalse(acl.disconnected());
    }
}
