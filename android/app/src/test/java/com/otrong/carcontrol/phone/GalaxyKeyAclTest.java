package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class GalaxyKeyAclTest {
    @Test public void unknownConnectedPeerAllowsOneBondCheckButNeverSuppliesEncryptionEvidence() {
        var probe = new GalaxyKeyBondProbe();
        assertFalse(probe.claim(1_000));
        probe.observe("new-one");
        assertTrue(probe.claim(1_000));
        assertFalse(probe.verified());
        probe.observe("new-one");
        assertFalse(probe.claim(90_000));
        probe.observe("");
        assertFalse(probe.claim(90_000));
        probe.observe("new-two");
        assertTrue(probe.claim(90_000));
        probe.observe("new-three");
        assertFalse(probe.claim(90_010));
        probe.encryptionChanged(true);
        assertTrue(probe.verified());
        probe.encryptionChanged(false);
        assertFalse(probe.verified());
    }

    @Test public void aFreshGattReconnectionRecoversAMissedAclEvent() {
        GalaxyKeyAcl acl = new GalaxyKeyAcl("bound");
        acl.observe("bound", false, 1_000);
        assertFalse(acl.observeGatt(GalaxyKeyAcl.GattState.PRESENT, 2_000));
        assertFalse(acl.observeGatt(GalaxyKeyAcl.GattState.ABSENT, 3_000));
        assertFalse(acl.observeGatt(GalaxyKeyAcl.GattState.UNKNOWN, 4_000));
        assertFalse(acl.observeGatt(GalaxyKeyAcl.GattState.PRESENT, 5_000));
        assertTrue(acl.disconnected());
        assertFalse(acl.observeGatt(GalaxyKeyAcl.GattState.ABSENT, 6_000));
        assertTrue(acl.observeGatt(GalaxyKeyAcl.GattState.PRESENT, 7_000));
        assertTrue(acl.recentlyConnected(7_100));
        assertFalse(acl.disconnected());
    }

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
