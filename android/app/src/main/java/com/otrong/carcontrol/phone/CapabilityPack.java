package com.otrong.carcontrol.phone;

/**
 * Declares vehicle-key capability metadata, risk policy, and refresh fallback limits
 * for a brand module without leaking raw widget views or credentials.
 */
interface CapabilityPack {
    record Policy(
            long refreshFallbackTimeoutMs,
            long sampleAgeMs,
            boolean supportsOfficialNotificationFallback
    ) {
        static final Policy GALAXY_DEFAULT = new Policy(8_000, 3_000, true);
    }

    BrandConfig brand();

    boolean supportsProximity(CarAction action, ControlDirection direction);

    boolean requiresOwnerOptIn(ControlDirection direction);

    Policy policy();
}
