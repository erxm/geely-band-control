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

    @Test public void verifiesOnlyTheConfirmedAddressAfterBinding() {
        GalaxyKeyPeer carWithNoName = new GalaxyKeyPeer(CAR, null, true);
        GalaxyKeyPeer other = new GalaxyKeyPeer(OTHER_CAR, "GeelyAuto", true);
        assertTrue(GalaxyKeyPeer.hasConnectedAddress(List.of(carWithNoName, other), CAR));
        assertFalse(GalaxyKeyPeer.hasConnectedAddress(List.of(other), CAR));
    }
}
