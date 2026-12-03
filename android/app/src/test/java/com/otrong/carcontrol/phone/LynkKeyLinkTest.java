package com.otrong.carcontrol.phone;

import org.junit.Test;
import java.util.Set;

import static com.otrong.carcontrol.phone.LynkKeyLink.Step.*;
import static org.junit.Assert.*;

public final class LynkKeyLinkTest {
    private static final String CAR = "car";
    private static final String WATCH = "watch";

    @Test public void twoObservedConnectionsIdentifyOneBondedPeerWithoutNotificationAccess() {
        var link = new LynkKeyLink(Set.of(WATCH), 10);
        assertEquals(CONNECT, link.observe(Set.of(WATCH), CAR::equals, 11));
        assertEquals(DISCONNECT, link.observe(Set.of(WATCH, CAR), CAR::equals, 12));
        assertEquals(DISCONNECT, link.observe(Set.of(WATCH, CAR), CAR::equals, 13));
        assertEquals(RECONNECT, link.observe(Set.of(WATCH), CAR::equals, 14));
        assertEquals(CONFIRM, link.observe(Set.of(WATCH, CAR), CAR::equals, 15));
        assertEquals(CAR, link.candidate());
        assertEquals(INVALID, link.observe(Set.of(WATCH), CAR::equals, 16));
    }

    @Test public void rejectsUnbondedAmbiguousExpiredOrUnavailableSamples() {
        assertEquals(INVALID, new LynkKeyLink(Set.of(), 0).observe(Set.of(CAR), p -> false, 1));
        assertEquals(INVALID, new LynkKeyLink(Set.of(), 0).observe(Set.of(CAR, WATCH), p -> true, 1));
        assertEquals(INVALID, new LynkKeyLink(Set.of(), 0).observe(null, p -> true, 1));
        assertEquals(INVALID, new LynkKeyLink(Set.of(), 0).observe(Set.of(CAR), p -> true, LynkKeyLink.WINDOW_MS));
    }

    @Test public void rejectsDifferentReconnectedPeerAndConcurrentPeerDuringReview() {
        var link = new LynkKeyLink(Set.of(), 0);
        link.observe(Set.of(CAR), p -> true, 1);
        link.observe(Set.of(), p -> true, 2);
        assertEquals(INVALID, link.observe(Set.of(WATCH), p -> true, 3));
        link = new LynkKeyLink(Set.of(), 0);
        link.observe(Set.of(CAR), p -> true, 1);
        link.observe(Set.of(), p -> true, 2);
        link.observe(Set.of(CAR), p -> true, 3);
        assertEquals(INVALID, link.observe(Set.of(CAR, WATCH), p -> true, 4));
    }

    @Test public void onlyThePreviouslyReviewedTopCardIsEligibleAcrossAnUpgradeOrSwitch() {
        var top = new LynkKeyAutomation.ReviewedWidget(12, "vehicle-image");
        assertEquals(LynkKeyAutomation.CardState.READY, LynkKeyAutomation.CardState.compare(top, 12, "vehicle-image"));
        assertEquals(LynkKeyAutomation.CardState.NEEDS_REVIEW, LynkKeyAutomation.CardState.compare(top, -1, ""));
        assertEquals(LynkKeyAutomation.CardState.NEEDS_REVIEW, LynkKeyAutomation.CardState.compare(top, 13, "vehicle-image"));
        assertEquals(LynkKeyAutomation.CardState.NEEDS_REVIEW, LynkKeyAutomation.CardState.compare(top, 12, "other-vehicle"));
        var loading = new LynkKeyAutomation.ReviewedWidget(12, "");
        assertEquals(LynkKeyAutomation.CardState.LOADING, LynkKeyAutomation.CardState.compare(loading, 12, "vehicle-image"));
    }

    @Test public void upgradesOnlyAnUnambiguousSavedAddress() {
        assertTrue(LynkKeyLink.hasReviewedAddress(CAR, Set.of(CAR)));
        assertFalse(LynkKeyLink.hasReviewedAddress(CAR, Set.of(CAR, WATCH)));
        assertFalse(LynkKeyLink.hasReviewedAddress(CAR, Set.of(WATCH)));
        assertFalse(LynkKeyLink.hasReviewedAddress(CAR, Set.of()));
    }
}
