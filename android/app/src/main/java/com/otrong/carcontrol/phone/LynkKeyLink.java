package com.otrong.carcontrol.phone;

import java.util.Set;
import java.util.function.BooleanSupplier;

/** Classifies one real connection snapshot against the owner's current vehicle binding. */
final class LynkKeyLink {
    enum Match { OFFLINE, BOUND, CHECKING_NAME, RESTORED }

    private KeyAddressObservation observation;

    void clear() { observation = null; }

    Match observe(CarKeyConnections snapshot, GalaxyKeyPeer current, GalaxyKeyAddresses reviewed,
                  BooleanSupplier previousStillOnline, long now) {
        var previous = observation;
        clear();
        var candidate = snapshot.candidate(GalaxyKeyPeer.Names.LYNK);
        if (snapshot.state() != CarKeyConnections.State.READY
                || candidate.state() == CarKeyConnections.State.MULTIPLE_VEHICLES) return Match.OFFLINE;
        var peer = candidate.peer();
        if (snapshot.includes(current.address())) {
            if (peer != null && (!current.address().equals(peer.address())
                    || GalaxyKeyPeer.Names.LYNK.conflicts(current.name(), peer.name()))) return Match.OFFLINE;
            return Match.BOUND;
        }
        if (peer == null || GalaxyKeyPeer.Names.LYNK.conflicts(current.name(), peer.name())
                || previousStillOnline.getAsBoolean()) return Match.OFFLINE;
        if (reviewed.contains(peer.address())) return Match.RESTORED;
        if (!GalaxyKeyPeer.Names.LYNK.fullMatch(current.name(), peer)) return Match.OFFLINE;
        observation = KeyAddressObservation.sample(previous, peer.address(), now);
        return observation.stable(now) ? Match.RESTORED : Match.CHECKING_NAME;
    }

    static boolean officialPeerMatches(CarKeyConnections snapshot, String active, String name) {
        var peer = snapshot.candidate(GalaxyKeyPeer.Names.LYNK).peer();
        return peer != null && active.equals(peer.address()) && GalaxyKeyPeer.Names.LYNK.fullMatch(name, peer);
    }

    static boolean canControl(CarKeyConnections snapshot, String address, String name, GalaxyKeyAddresses reviewed) {
        if (!reviewed.contains(address) || !snapshot.includes(address)) return false;
        var candidate = snapshot.candidate(GalaxyKeyPeer.Names.LYNK);
        if (candidate.state() == CarKeyConnections.State.MULTIPLE_VEHICLES) return false;
        var peer = candidate.peer();
        return peer == null || address.equals(peer.address()) && !GalaxyKeyPeer.Names.LYNK.conflicts(name, peer.name());
    }

    // Before 0.5.32 an address set could include aliases with no owner review.
    static boolean hasReviewedAddress(String active, Set<String> history) {
        return !active.isEmpty() && history.size() == 1 && history.contains(active);
    }
}
