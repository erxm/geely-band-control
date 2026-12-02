package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class LynkKeyLinkTest {
    private static final String CAR = "00:11:22:33:44:55";
    private static final String OTHER = "00:11:22:33:44:66";
    private static final String WATCH = "00:11:22:33:44:77";

    @Test public void enrollmentAssumesExactlyOneNewPeer() {
        assertEquals(CAR, LynkKeyLink.newPeer(Set.of(WATCH), Set.of(WATCH, CAR)));
        assertNull(LynkKeyLink.newPeer(Set.of(CAR, WATCH), Set.of(CAR, WATCH)));
        assertNull(LynkKeyLink.newPeer(Set.of(WATCH), Set.of(WATCH, CAR, OTHER)));
    }

    @Test public void startupNeedsAnExplicitAddressOrAnObservedReconnect() {
        var link = new LynkKeyLink(CAR);
        assertFalse(link.observe(Set.of(CAR), "ready", "", 100));
        assertFalse(link.observe(Set.of(OTHER), "ready", CAR, 200));
        assertFalse(link.observe(Set.of(CAR), "ready", OTHER, 300));
        assertTrue(link.observe(Set.of(CAR), "ready", CAR, 400));
        assertFalse(link.observe(Set.of(CAR), null, "", 500));
    }

    @Test public void sameVehicleReconnectWorksWithoutAnAddressInTheOfficialNotice() {
        var link = new LynkKeyLink(CAR);
        assertFalse(link.observe(Set.of(WATCH), null, "", 100));
        assertFalse(link.observe(Set.of(CAR, WATCH), null, "", 200));
        assertTrue(link.observe(Set.of(CAR, WATCH), "ready", "", 500));
        assertTrue(link.observe(Set.of(CAR, WATCH), "ready", "", 10_000));
        assertFalse(link.observe(Set.of(WATCH), "ready", "", 11_000));
        assertFalse(link.observe(Set.of(WATCH), null, "", 12_000));
        assertTrue(link.observe(Set.of(CAR, WATCH), "ready", "", 13_000));
    }

    @Test public void twoNewPeersAndLateNoticesAreAmbiguous() {
        var link = new LynkKeyLink(CAR);
        assertFalse(link.observe(Set.of(WATCH), null, "", 100));
        assertFalse(link.observe(Set.of(CAR, OTHER, WATCH), "ready", "", 200));
        assertFalse(link.observe(Set.of(CAR, WATCH), "ready", "", 300));
        assertFalse(link.observe(Set.of(WATCH), null, "", 1_000));
        assertFalse(link.observe(Set.of(CAR, WATCH), null, "", 2_000));
        assertFalse(link.observe(Set.of(CAR, WATCH), "ready", "", 11_000));
    }
}
