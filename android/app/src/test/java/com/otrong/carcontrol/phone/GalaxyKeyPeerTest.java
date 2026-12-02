package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class GalaxyKeyPeerTest {
    private static final String CAR = "02:00:00:00:12:" + "AB";
    private static final String OTHER_CAR = "02:00:00:00:12:" + "CD";
    private static final String BAND = "02:00:00:00:12:" + "EF";

    @Test public void recognizesOneVehicleAlongsideWearable() {
        GalaxyKeyPeer car = new GalaxyKeyPeer(CAR, "GeelyAuto", true);
        GalaxyKeyPeer band = new GalaxyKeyPeer(BAND, "Mi Band", true);
        assertEquals(List.of(car), GalaxyKeyPeer.vehicleCandidates(List.of(band, car)));
    }

    @Test public void mergesTheSameVehicleFromBothGattProfiles() {
        GalaxyKeyPeer car = new GalaxyKeyPeer(CAR, "Geely_Auto", true);
        GalaxyKeyPeer duplicate = new GalaxyKeyPeer(CAR.toLowerCase(Locale.ROOT), " geely_auto ", true);
        assertEquals(List.of(car), GalaxyKeyPeer.vehicleCandidates(List.of(car, duplicate)));
    }

    @Test public void retainsSeparateVehiclesForAmbiguityCheck() {
        GalaxyKeyPeer car = new GalaxyKeyPeer(CAR, "GeelyAuto", true);
        GalaxyKeyPeer other = new GalaxyKeyPeer(OTHER_CAR, "GeelyVehicleA23", true);
        assertEquals(List.of(car, other), GalaxyKeyPeer.vehicleCandidates(List.of(car, other)));
    }

    @Test public void rejectsUnnamedUnrecognizedAndNonLePeersForBinding() {
        assertTrue(GalaxyKeyPeer.vehicleCandidates(List.of(
                new GalaxyKeyPeer(CAR, null, true),
                new GalaxyKeyPeer(OTHER_CAR, "GeelyAuto accessory", true),
                new GalaxyKeyPeer(BAND, "GeelyVehicleA23", false))).isEmpty());
    }

    @Test public void prefersAFullVehicleNameButRejectsConflictingNamesOnTheSameAddress() {
        GalaxyKeyPeer common = new GalaxyKeyPeer(CAR, "GeelyAuto", true);
        GalaxyKeyPeer named = new GalaxyKeyPeer(CAR, "GeelyVehicleA23", true);
        GalaxyKeyPeer conflicting = new GalaxyKeyPeer(CAR, "GeelyVehicleB23", true);
        assertEquals(List.of(named), GalaxyKeyPeer.vehicleCandidates(List.of(common, named)));
        assertEquals(List.of(named, conflicting), GalaxyKeyPeer.vehicleCandidates(List.of(named, conflicting)));
    }

    @Test public void rotationNeedsActiveAddressOrExactIndependentEvidence() {
        String name = "GeelyVehicleA23";
        GalaxyKeyPeer next = new GalaxyKeyPeer(OTHER_CAR, name, true);
        GalaxyKeyAddresses active = new GalaxyKeyAddresses(CAR, "");
        assertFalse(active.canRestore(next, name, false));
        assertTrue(active.canRestore(next, name, true));
        assertFalse(active.canRestore(next, "GeelyVehicleB23", true));
        assertFalse(active.canRestore(next, "GeelyAuto", true));
        assertFalse(active.canRestore(new GalaxyKeyPeer(OTHER_CAR, "GeelyAuto", true), "GeelyAuto", true));
        GalaxyKeyAddresses updated = new GalaxyKeyAddresses(OTHER_CAR, active.encode());
        assertTrue(updated.canRestore(next, name, false));
        assertFalse(updated.canRestore(new GalaxyKeyPeer(CAR, name, true), name, false));
        assertEquals(OTHER_CAR, updated.encode());
    }

    @Test public void nameBasedRotationRequiresAnExactThreeCharacterSuffixOnALePeer() {
        GalaxyKeyPeer named = new GalaxyKeyPeer(CAR, " GeelyVehicle948 ", true);
        assertTrue(named.matchesFullVehicleName("geelyvehicle948"));
        assertFalse(named.matchesFullVehicleName("GeelyVehicle849"));
        assertFalse(new GalaxyKeyPeer(CAR, "GeelyVehicle48", true).matchesFullVehicleName("GeelyVehicle48"));
        assertFalse(new GalaxyKeyPeer(CAR, "GeelyAuto", true).matchesFullVehicleName("GeelyAuto"));
        assertFalse(new GalaxyKeyPeer(CAR, "GeelyVehicle948", false).matchesFullVehicleName("GeelyVehicle948"));
    }

}
