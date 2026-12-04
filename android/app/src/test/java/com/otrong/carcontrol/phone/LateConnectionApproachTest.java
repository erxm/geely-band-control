package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.Assert.*;

public class LateConnectionApproachTest {
    private static final String BOUND = "bound";
    private static final GalaxyUnlockProfiles.Choice PLAN = GalaxyUnlockProfiles.fallback(-75);

    @Test public void sameEngineCanRecoverAfterTheNormalRangingWindowWasReset() {
        var engine = new CarProximityEngine();
        scanApproach(engine, engine, PLAN);
        engine.resetDistanceEvidence();
        assertLateUnlockOnce(engine, PLAN);
    }

    @Test public void connectedEngineCanUseVerifiedPassiveApproach() {
        var engine = new CarProximityEngine();
        scanApproach(engine, new CarProximityEngine(), PLAN);
        engine.markOfficialWakeChosen(12_000);
        assertLateUnlockOnce(engine, PLAN);
    }

    @Test public void aStrongFirstConnectedReadingDoesNotCreateAnApproach() {
        var engine = new CarProximityEngine();
        for (long at = 0; at <= 10_000; at += 500) recordBroadcast(engine, engine, PLAN, -97, at);
        engine.resetDistanceEvidence();
        connect(engine, PLAN, BOUND, 14_000);
        assertNull(engine.nextProposal(16_000));
        assertTrue(BluetoothKeyDisplay.distanceStatus(engine, 16_000, false, true)
                .contains("等待下一次靠近"));
    }

    @Test public void ignoresExpiredApproachesDifferentAddressesAndNewPlans() {
        var engine = new CarProximityEngine();
        scanApproach(engine, new CarProximityEngine(), PLAN);
        connect(engine, PLAN, BOUND, 24_000);
        assertNull(engine.nextProposal(26_000));

        engine = new CarProximityEngine();
        scanApproach(engine, new CarProximityEngine(), PLAN);
        connect(engine, PLAN, "another", 14_000);
        assertNull(engine.nextProposal(16_000));

        engine = new CarProximityEngine();
        scanApproach(engine, new CarProximityEngine(), PLAN);
        var newPlan = new GalaxyUnlockProfiles.Choice("其他地点", -75, List.of(), false, "other",
                false, false, false);
        connect(engine, newPlan, BOUND, 14_000);
        assertNull(engine.nextProposal(16_000));
    }

    @Test public void manualInterventionClearsThePendingLateUnlock() {
        var engine = new CarProximityEngine();
        scanApproach(engine, new CarProximityEngine(), PLAN);
        connect(engine, PLAN, BOUND, 14_000);
        var pending = engine.nextProposal(16_000);
        assertNotNull(pending);
        assertTrue(pending.lateConnection());
        engine.suppressPocketVisit(16_000);
        assertNull(engine.nextProposal(16_000));
    }

    private static void assertLateUnlockOnce(CarProximityEngine engine, GalaxyUnlockProfiles.Choice choice) {
        connect(engine, choice, BOUND, 14_000);
        var proposal = engine.nextProposal(16_000);
        assertNotNull(proposal);
        assertTrue(proposal.lateConnection());
        assertFalse(engine.blocksUnlockProposal(proposal));
        assertEquals(98_000 + proposal.at(), proposal.minimumLockObservedAt(114_000, 16_000));
        assertTrue(engine.isProposalValid(ControlDirection.UNLOCK, -1, 16_000, proposal, LocalDateTime.now()));
        engine.observeProposal(proposal);
        assertTrue(BluetoothKeyDisplay.distanceStatus(engine, 16_000, false, true).contains("正在核对锁态"));
        engine.consumeProposal(proposal);
        connect(engine, choice, BOUND, 16_500);
        assertNull(engine.nextProposal(18_500));
        long rangingRevision = engine.rangingRevision();
        engine.markUnlocked();
        assertEquals(rangingRevision, engine.rangingRevision());
        assertTrue(BluetoothKeyDisplay.distanceStatus(engine, 18_500, false, true).contains("已发出解锁请求"));
        engine.changeSampleSource();
        assertNotEquals(rangingRevision, engine.rangingRevision());
    }

    private static void scanApproach(CarProximityEngine engine, CarProximityEngine radio, GalaxyUnlockProfiles.Choice choice) {
        for (long at = 0; at <= 9_000; at += 500) recordBroadcast(engine, radio, choice, -96, at);
        for (long at = 9_500; at <= 11_500; at += 500) recordBroadcast(engine, radio, choice, -81, at);
    }

    private static void recordBroadcast(CarProximityEngine engine, CarProximityEngine radio, GalaxyUnlockProfiles.Choice choice,
                                        int rssi, long at) {
        var sample = new CarTransport.Sample(BOUND, rssi, at, at, "broadcast");
        assertTrue(radio.recordSample(sample, false, true, () -> choice));
        engine.recordLateConnectionBroadcast(radio, sample, choice);
    }

    private static void connect(CarProximityEngine engine, GalaxyUnlockProfiles.Choice choice, String address, long start) {
        for (long at = start; at <= start + 2_000; at += 500) {
            var sample = new CarTransport.Sample(address, -66, at, at, "connection");
            assertTrue(engine.recordSample(sample, false, true, true, () -> choice));
            engine.offerLateConnectionUnlock(sample, choice);
        }
    }
}
