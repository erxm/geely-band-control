package com.otrong.carcontrol.phone;

/** A recent system connection event may bridge an empty GATT profile list for the bound key. */
final class GalaxyKeyAcl {
    enum GattState { PRESENT, ABSENT, UNKNOWN }
    private static final long ATTACH_AGE_MS = 12_000L;
    private final String address;
    private long connectedAt = -1;
    private boolean disconnected;
    private boolean observedAbsent;

    GalaxyKeyAcl(String address) { this.address = address; }

    boolean observe(String observedAddress, boolean connected, long now) {
        if (!address.equalsIgnoreCase(observedAddress)) return false;
        connectedAt = connected ? now : -1;
        disconnected = !connected;
        observedAbsent = false;
        return true;
    }

    /** A cached online entry just after disconnection is insufficient. Wait for a new GATT edge. */
    boolean observeGatt(GattState state, long now) {
        if (!disconnected) return false;
        if (state == GattState.ABSENT) observedAbsent = true;
        if (state == GattState.UNKNOWN) observedAbsent = false;
        if (state != GattState.PRESENT || !observedAbsent) return false;
        return observe(address, true, now);
    }

    boolean recentlyConnected(long now) {
        return connectedAt >= 0 && now >= connectedAt && now - connectedAt <= ATTACH_AGE_MS;
    }

    boolean disconnected() { return disconnected; }

    boolean allowsConnectedRssi(boolean notificationRoute, boolean notificationReady) {
        return !disconnected && (!notificationRoute || notificationReady);
    }
}
