package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class GalaxyWidgetRefreshTest {
    @Test public void sameMinuteRequiresObservedLoadingBeforeAValidResponse() {
        assertFalse(GalaxyWidgets.refreshResponseConfirmed(60_000, 60_000, false));
        assertTrue(GalaxyWidgets.refreshResponseConfirmed(60_000, 60_000, true));
        assertTrue(GalaxyWidgets.refreshResponseConfirmed(60_000, 120_000, false));
        assertFalse(GalaxyWidgets.refreshResponseConfirmed(60_000, 0, true));
        assertFalse(GalaxyWidgets.refreshResponseConfirmed(60_000, 1, true));
    }

    @Test public void confirmedResponseKeepsAnOldReportedTimeUsableForFortyFiveSeconds() {
        assertTrue(GalaxyWidgets.lockReadingFresh(60_000, 10_000, 120_000, 55_000));
        assertFalse(GalaxyWidgets.lockReadingFresh(60_000, 10_000, 120_000, 55_001));
        assertFalse(GalaxyWidgets.lockReadingFresh(60_000, -1, 120_000, 10_000));
        assertFalse(GalaxyWidgets.lockReadingFresh(0, 10_000, 120_000, 10_000));
    }

    @Test public void independentlyFreshOfficialTimeIsStillUsable() {
        assertTrue(GalaxyWidgets.lockReadingFresh(60_000, -1, 90_000, 10_000));
        assertFalse(GalaxyWidgets.lockReadingFresh(60_000, -1, 59_999, 10_000));
        assertFalse(GalaxyWidgets.lockReadingFresh(60_000, 10_000, 59_999, 10_001));
    }
}
