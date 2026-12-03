package com.otrong.carcontrol.phone;

/** A continuous series of genuine ranged advertisements permits at most one optional wake request. */
final class LynkWakeVisit {
    private long lastSeen = -1;
    private long lastAttempt = -1;
    private boolean attempted;

    boolean observe(boolean allowed, boolean connected, int rssi, long sampleAt, long now) {
        if (sampleAt <= lastSeen || sampleAt > now || now - sampleAt > GalaxyProximityPolicy.SAMPLE_AGE_MS) return false;
        long previous = lastSeen;
        if (previous < 0 || sampleAt - previous > GalaxyKeyWakePolicy.MAX_INTERACTIVE_AD_AGE_MS) attempted = false;
        lastSeen = sampleAt;
        if (!allowed || attempted || !GalaxyKeyWakePolicy.shouldWakeOnBeacon(
                connected, false, rssi, previous, lastAttempt, now)) return false;
        attempted = true;
        lastAttempt = now;
        return true;
    }

    void reset() { lastSeen = -1; attempted = false; }
}
