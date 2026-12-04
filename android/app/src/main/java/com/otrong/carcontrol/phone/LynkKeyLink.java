package com.otrong.carcontrol.phone;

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
        var peer = matchingPeer(snapshot, current.name());
        if (peer == null) return Match.OFFLINE;
        if (current.address().equals(peer.address())) return Match.BOUND;
        if (snapshot.includes(current.address()) || previousStillOnline.getAsBoolean()) return Match.OFFLINE;
        if (reviewed.contains(peer.address())) return Match.RESTORED;
        observation = KeyAddressObservation.sample(previous, peer.address(), now);
        return observation.stable(now) ? Match.RESTORED : Match.CHECKING_NAME;
    }

    private static GalaxyKeyPeer matchingPeer(CarKeyConnections snapshot, String savedName) {
        var peer = snapshot.candidate(GalaxyKeyPeer.Names.LYNK).peer();
        return peer != null && GalaxyKeyPeer.Names.LYNK.fullMatch(savedName, peer) ? peer : null;
    }

    static boolean matchesConnectedPeer(CarKeyConnections snapshot, String address, String name) {
        var peer = matchingPeer(snapshot, name);
        return peer != null && address.equals(peer.address());
    }

    static boolean matchesAdvertisement(String bound, String savedName, String address, String name) {
        return bound.equals(address) && GalaxyKeyPeer.Names.LYNK.isFullName(savedName)
                && (name == null || name.isEmpty() || savedName.equalsIgnoreCase(name));
    }

    static boolean canControl(CarKeyConnections snapshot, String address, String name, GalaxyKeyAddresses reviewed) {
        return reviewed.contains(address) && matchesConnectedPeer(snapshot, address, name);
    }

    static GalaxyKeyAddresses reviewedAddresses(String savedName, String history) {
        return new GalaxyKeyAddresses("", GalaxyKeyPeer.Names.LYNK.isFullName(savedName) ? history : "");
    }
}
