package com.otrong.carcontrol.phone;

/** Two consistent observations of the same connected address in one short, uninterrupted window. */
record KeyAddressObservation(String address, long firstSeen) {
    static final long RECHECK_MS = 1_000L;
    private static final long MAX_AGE_MS = 12_000L;

    static KeyAddressObservation sample(KeyAddressObservation previous, String address, long now) {
        if (previous != null && address.equals(previous.address) && now >= previous.firstSeen
                && now - previous.firstSeen <= MAX_AGE_MS) return previous;
        return new KeyAddressObservation(address, now);
    }

    boolean stable(long now) { return now - firstSeen >= RECHECK_MS && now - firstSeen <= MAX_AGE_MS; }
}
