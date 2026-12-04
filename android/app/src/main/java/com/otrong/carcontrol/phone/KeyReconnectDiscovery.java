package com.otrong.carcontrol.phone;

/** Briefly tracks a named advertisement before it may prompt a check of the existing key. */
final class KeyReconnectDiscovery {
    private static final long CONFIRM_AFTER_MS = 1_000L;
    private String address = "";
    private long firstSeenAt = -1;
    private long lastSeenAt = -1;

    static boolean matchesName(String saved, String advertised) {
        return !saved.isEmpty() && saved.equalsIgnoreCase(advertised);
    }

    boolean observe(String seenAddress, int rssi, long sampleAt, long now) {
        if (seenAddress.isEmpty() || sampleAt <= 0 || sampleAt <= lastSeenAt || sampleAt > now
                || now - sampleAt > GalaxyProximityPolicy.SAMPLE_AGE_MS
                || rssi < GalaxyKeyWakePolicy.NORMAL_WAKE_DBM || rssi >= 0) return false;
        if (!address.equals(seenAddress) || lastSeenAt < 0
                || sampleAt - lastSeenAt > GalaxyProximityPolicy.SAMPLE_AGE_MS) {
            address = seenAddress;
            firstSeenAt = sampleAt;
        }
        lastSeenAt = sampleAt;
        return !candidate(now).isEmpty();
    }

    String candidate(long now) {
        return lastSeenAt >= 0 && lastSeenAt <= now && now - lastSeenAt <= GalaxyProximityPolicy.SAMPLE_AGE_MS
                && lastSeenAt - firstSeenAt >= CONFIRM_AFTER_MS ? address : "";
    }

    void clear() {
        address = "";
        firstSeenAt = -1;
        lastSeenAt = -1;
    }
}
