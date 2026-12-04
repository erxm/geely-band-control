package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.Assert.*;

public class PocketProximityTest {
    private static final long DISPATCH_WALL = 100_000L;
    private static final GalaxyUnlockProfiles.Choice UNLOCK = GalaxyUnlockProfiles.fallback(-75);
    private static final GalaxyUnlockProfiles.Choice LOCK = new GalaxyUnlockProfiles.Choice("上锁", -85, List.of());
    private static final GalaxyProximityPolicy.Tuning LYNK = new GalaxyProximityPolicy.Tuning(
            4_000L, 3_000L, 1_000L, 2_500L, 6_000L, 3_500L,
            GalaxyProximityPolicy.Tuning.DEFAULT.requestAgeMs(), 3, -85);

    @Test public void defaultPocketThresholdHasASeparateMarginAndDistanceLimit() {
        assertEquals(-83, PocketApproach.threshold(-75, -85));
        assertEquals(-83, PocketApproach.threshold(-80, -85));
        assertEquals(-79, PocketApproach.threshold(-75, -81));
        assertEquals(-90, PocketApproach.threshold(-90, -95));
    }

    @Test public void defaultApproachCanOfferUnlockWithoutChangingEitherRawBand() {
        var rig = new Ranging(PocketUnlockMode.ENABLED);
        var proposal = rig.approach();
        assertTrue(proposal.pocketUnlock());
        assertEquals(ControlDirection.UNLOCK, proposal.direction());
        assertEquals(GalaxyProximityPolicy.Band.MIDDLE, rig.engine.activePolicy(ControlDirection.UNLOCK).signalBand());
        assertEquals(GalaxyProximityPolicy.Band.MIDDLE, rig.engine.activePolicy(ControlDirection.LOCK).signalBand());
        assertEquals(-83, rig.engine.smoothedRssi(ControlDirection.UNLOCK));
        assertTrue(rig.engine.isProposalValid(ControlDirection.UNLOCK, 1, rig.now, proposal, LocalDateTime.now()));
    }

    @Test public void observationModeRecordsButNeverOffersTheCompensatedAction() {
        var rig = new Ranging(PocketUnlockMode.OBSERVE);
        assertNull(rig.approach());
        assertEquals(1, rig.engine.recentTransitions().stream().filter(t -> t.toState().equals("POCKET_NEAR")).count());
        rig.engine.setPocketMode(PocketUnlockMode.ENABLED);
        rig.send(-83, 8);
        assertNull(rig.engine.nextProposal(rig.now));
    }

    @Test public void coverAfterArrivalAndColdStartAtTheThresholdDoNotOfferUnlock() {
        var arrived = new Ranging(PocketUnlockMode.ENABLED);
        arrived.coveredAt = -1;
        arrived.send(-97, 24);
        arrived.send(-83, 8);
        arrived.coveredAt = arrived.now;
        arrived.send(-83, 12);
        assertNull(arrived.engine.nextProposal(arrived.now));

        var cold = new Ranging(PocketUnlockMode.ENABLED);
        cold.send(-83, 12);
        assertNull(cold.engine.nextProposal(cold.now));
    }

    @Test public void coverDwellFreshnessAndSourceChangesRevokePendingUnlock() {
        var approach = new PocketApproach();
        var timing = new GalaxyProximityPolicy.Tuning(3_000, 2_500, 300, 2_000, 6_000, 8_000, 12_000, 3, -85);
        approach.record(UNLOCK, 10_000, -83, -95, -95, -95, 10_050, timing);
        for (long at : new long[]{10_100, 10_250, 10_500, 10_799}) {
            approach.record(UNLOCK, 10_000, -83, -83, -83, -83, at, timing);
            assertNull(approach.pending(at, 12_000));
        }
        approach.record(UNLOCK, 10_000, -83, -83, -83, -83, 10_800, timing);
        assertNotNull(approach.pending(10_800, 12_000));
        assertNull(approach.pending(13_801, 12_000));

        var rig = new Ranging(PocketUnlockMode.ENABLED);
        var old = rig.approach();
        rig.coveredAt = -1;
        rig.send(-83, 1);
        assertFalse(rig.engine.isProposalValid(ControlDirection.UNLOCK, 1, rig.now, old, LocalDateTime.now()));
        rig.coveredAt = rig.now;
        rig.engine.changeSampleSource();
        rig.send(-83, 12);
        assertNull(rig.engine.nextProposal(rig.now));
    }

    @Test public void passiveFarCanArmLynkPocketRangingWithoutChangingItsConnectedVisit() {
        var rig = new Ranging(PocketUnlockMode.ENABLED, LYNK);
        CarProximityEngine passive = new CarProximityEngine(LYNK);
        passive.syncSettings(1, 0);
        for (long at = 500; at <= 6_000; at += 500) {
            var sample = new CarTransport.Sample("bound", -97, at, at, "broadcast");
            assertTrue(passive.recordSample(sample, false, true, () -> UNLOCK));
        }
        rig.now = 6_000;
        rig.engine.observePocketFar(passive, UNLOCK, rig.now);
        rig.send(-88, 6);
        rig.send(-83, 12);
        assertEquals(GalaxyProximityPolicy.Visit.WAITING, rig.engine.activePolicy(ControlDirection.UNLOCK).visit());
        assertTrue(rig.engine.nextProposal(rig.now).pocketUnlock());
    }

    @Test public void lynkConfirmationKeepsCheckingCoverageAndDistanceAfterTheFirstClick() {
        var rig = new Ranging(PocketUnlockMode.ENABLED, LYNK);
        var proposal = rig.approach();
        rig.engine.markPocketUnlocked(proposal, rig.now, DISPATCH_WALL, true);
        assertFalse(rig.engine.isProposalValid(ControlDirection.UNLOCK, 1, rig.now, proposal, LocalDateTime.now()));
        rig.send(-70, 7);
        var stronger = rig.engine.nextProposal(rig.now);
        assertNotNull(stronger);
        assertFalse(stronger.pocketUnlock());
        rig.engine.consumeProposal(stronger);
        assertTrue(rig.engine.canConfirmPocketUnlock(proposal, UNLOCK, rig.coveredAt, rig.now));
        assertFalse(rig.engine.canConfirmPocketUnlock(proposal, UNLOCK, -1, rig.now));
        assertFalse(rig.engine.canConfirmPocketUnlock(proposal, UNLOCK, rig.coveredAt, rig.now + 3_001));
        rig.engine.changeSampleSource();
        assertFalse(rig.engine.canConfirmPocketUnlock(proposal, UNLOCK, rig.coveredAt, rig.now));
    }

    @Test public void earlyUnlockCanRelockOnlyWithFreshReadbackAndSameSourceDrop() {
        var rig = new Ranging(PocketUnlockMode.ENABLED);
        rig.engine.markPocketUnlocked(rig.approach(), rig.now, DISPATCH_WALL, false);
        rig.send(-83, 6);
        rig.confirmAt(DISPATCH_WALL - 1);
        rig.send(-86, 16);
        assertNull(rig.engine.nextProposal(rig.now));
        rig.send(-89, 15);
        assertNull(rig.engine.nextProposal(rig.now));
        rig.confirmAt(DISPATCH_WALL + 1);
        var lock = rig.engine.nextProposal(rig.now);
        assertNotNull(lock);
        assertTrue(lock.pocketDeparture());
        assertEquals(-89, rig.engine.pocketDepartureDbm());
        rig.engine.consumeProposal(lock);
        rig.engine.suppressPocketVisit(rig.now);
        rig.send(-83, 6);
        assertNull(rig.engine.nextProposal(rig.now));
        rig.send(-97, 24);
        rig.send(-88, 6);
        rig.send(-83, 12);
        assertTrue(rig.engine.nextProposal(rig.now).pocketUnlock());
    }

    @Test public void sourceSwitchCannotTurnAnEarlierPeakIntoProofOfLeaving() {
        var rig = new Ranging(PocketUnlockMode.ENABLED);
        rig.engine.markPocketUnlocked(rig.approach(), rig.now, DISPATCH_WALL, false);
        rig.send(-83, 6);
        rig.confirmAt(DISPATCH_WALL + 1);
        rig.engine.changeSampleSource();
        rig.source = "broadcast";
        rig.send(-92, 24);
        assertNull(rig.engine.nextProposal(rig.now));
    }

    @Test public void pocketObservationDoesNotCancelAnOriginalLockOrItsDepartureRun() {
        var rig = new Ranging(PocketUnlockMode.ENABLED);
        rig.send(-66, 10);
        rig.send(-96, 17);
        var original = rig.engine.nextProposal(rig.now);
        assertNotNull(original);
        assertEquals(ControlDirection.LOCK, original.direction());
        rig.engine.beginDepartureFarRun();
        rig.coveredAt = rig.now;
        rig.send(-96, 6);
        assertSame(original, rig.engine.nextProposal(rig.now));
        assertTrue(rig.engine.inDepartureFarRun());
    }

    @Test public void manualInterventionInvalidatesTheAttemptAndRequiresFreshFarEvidence() {
        var rig = new Ranging(PocketUnlockMode.ENABLED);
        assertNotNull(rig.approach());
        rig.engine.suppressPocketVisit(rig.now);
        rig.send(-88, 8);
        rig.send(-83, 12);
        assertNull(rig.engine.nextProposal(rig.now));
        rig.send(-97, 24);
        rig.send(-88, 6);
        rig.send(-83, 12);
        assertTrue(rig.engine.nextProposal(rig.now).pocketUnlock());
    }

    private static final class Ranging {
        final CarProximityEngine engine;
        long coveredAt;
        long now;
        String source = "connection";

        Ranging(PocketUnlockMode mode) { this(mode, GalaxyProximityPolicy.Tuning.DEFAULT); }

        Ranging(PocketUnlockMode mode, GalaxyProximityPolicy.Tuning tuning) {
            engine = new CarProximityEngine(tuning);
            engine.syncSettings(1, 0);
            engine.syncUnlockSelection(1);
            engine.selectLockProfile(LOCK);
            engine.setPocketMode(mode);
        }

        GalaxyProximityPolicy.Proposal approach() {
            send(-97, 24);
            send(-88, 6);
            send(-83, 12);
            return engine.nextProposal(now);
        }

        void send(int rssi, int samples) {
            for (int i = 0; i < samples; i++) {
                now += 500;
                var sample = new CarTransport.Sample("bound", rssi, now, now, source);
                assertTrue(engine.recordSample(sample, true, true, true, () -> UNLOCK));
                if ("connection".equals(source)) engine.recordPocketApproach(UNLOCK, coveredAt, now);
            }
        }

        void confirmAt(long observedWall) {
            engine.updatePocketDepartureEvidence(
                    new GalaxyKeyLockDeliveryPolicy.LockEvidence(true, false, observedWall), DISPATCH_WALL + 15_000);
        }
    }
}
