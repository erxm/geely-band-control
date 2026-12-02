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

    @Test public void widgetBackupRequiresExactBondedPeerAndNoConflictingNoticeAddress() {
        assertTrue(LynkKeyLink.matchesWidgetConnection(CAR, Set.of(WATCH, CAR), true, ""));
        assertTrue(LynkKeyLink.matchesWidgetConnection(CAR, Set.of(CAR), true, CAR));
        assertFalse(LynkKeyLink.matchesWidgetConnection(CAR, Set.of(OTHER), true, ""));
        assertFalse(LynkKeyLink.matchesWidgetConnection(CAR, Set.of(CAR), false, ""));
        assertFalse(LynkKeyLink.matchesWidgetConnection(CAR, Set.of(CAR), true, OTHER));
    }

    @Test public void bindingReviewRechecksTheExplicitAddressOrUniqueReconnect() {
        assertTrue(LynkKeyLink.enrollmentStillMatches(CAR, null, Set.of(CAR, WATCH), CAR));
        assertFalse(LynkKeyLink.enrollmentStillMatches(CAR, Set.of(WATCH), Set.of(CAR, WATCH), OTHER));
        assertTrue(LynkKeyLink.enrollmentStillMatches(CAR, Set.of(WATCH), Set.of(CAR, WATCH), ""));
        assertFalse(LynkKeyLink.enrollmentStillMatches(CAR, Set.of(WATCH), Set.of(CAR, OTHER, WATCH), ""));
        assertFalse(LynkKeyLink.enrollmentStillMatches(CAR, null, Set.of(CAR), ""));
    }

    @Test public void restoresOnlyPreviouslyConfirmedAddressesWithNoCompetingKnownConnection() {
        assertEquals(OTHER, LynkKeyLink.restorableAddress(CAR, Set.of(CAR, OTHER), Set.of(OTHER, WATCH)));
        assertNull(LynkKeyLink.restorableAddress(CAR, Set.of(CAR), Set.of(OTHER)));
        assertNull(LynkKeyLink.restorableAddress(CAR, Set.of(CAR, OTHER), Set.of(CAR, OTHER)));
        assertNull(LynkKeyLink.restorableAddress(CAR, Set.of(CAR, OTHER, WATCH), Set.of(OTHER, WATCH)));
        assertNull(LynkKeyLink.restorableAddress(CAR, Set.of(CAR, OTHER), Set.of(WATCH)));
    }

    @Test public void needsAnOfficialAddressOrAnAndroidBondAndRejectsConflictingNotices() {
        assertTrue(LynkKeyLink.hasRecoveryProof(OTHER, true, "", false));
        assertFalse(LynkKeyLink.hasRecoveryProof(OTHER, false, "", false));
        assertTrue(LynkKeyLink.hasRecoveryProof(OTHER, false, OTHER, true));
        assertFalse(LynkKeyLink.hasRecoveryProof(OTHER, true, OTHER, false));
        assertFalse(LynkKeyLink.hasRecoveryProof(OTHER, true, CAR, false));
    }

    @Test public void namedAddressRequiresStableMatchingPeerAndFreshOfficialIdentity() {
        var link = new LynkKeyLink(CAR);
        var connected = Set.of(OTHER, WATCH);
        String name = "Vehicle Test 4A7";
        assertFalse(link.observeNamedRecovery(OTHER, connected, name, name, true, true, 1_000));
        assertFalse(link.observeNamedRecovery(OTHER, connected, name, name, true, true, 1_999));
        assertTrue(link.observeNamedRecovery(OTHER, connected, name, name, true, true, 2_000));
        assertFalse(link.observeNamedRecovery(OTHER, connected, name, name, true, false, 2_001));
        assertFalse(link.observeNamedRecovery(OTHER, connected, name, name, true, true, 3_100));
        assertFalse(link.observeNamedRecovery(OTHER, connected, name, name, false, true, 4_100));
        assertFalse(link.observeNamedRecovery(OTHER, Set.of(CAR, OTHER), name, name, true, true, 4_200));
        assertFalse(link.observeNamedRecovery(OTHER, connected, name, "different", true, true, 4_300));
        assertFalse(link.observeNamedRecovery(OTHER, connected, "", "", true, true, 4_400));
    }

    @Test public void namedAddressObservationRestartsAfterAChangedCandidateOrLongPause() {
        var link = new LynkKeyLink(CAR);
        String name = "Vehicle Test 4A7";
        assertFalse(link.observeNamedRecovery(OTHER, Set.of(OTHER), name, name, true, true, 1_000));
        assertFalse(link.observeNamedRecovery(WATCH, Set.of(WATCH), name, name, true, true, 2_000));
        assertFalse(link.observeNamedRecovery(WATCH, Set.of(WATCH), name, name, true, true, 14_001));
        assertTrue(link.observeNamedRecovery(WATCH, Set.of(WATCH), name, name, true, true, 15_001));
    }
}
