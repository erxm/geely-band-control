package com.otrong.carcontrol.phone;

/** Galaxy brand capability pack declaration for passive key proximity control. */
final class GalaxyCapabilityPack implements CapabilityPack {
    static final GalaxyCapabilityPack INSTANCE = new GalaxyCapabilityPack();

    private GalaxyCapabilityPack() {}

    @Override public BrandConfig brand() {
        return BrandConfig.GALAXY;
    }

    @Override public boolean supportsProximity(CarAction action, ControlDirection direction) {
        return action == CarAction.LOCK
                && (direction == ControlDirection.LOCK || direction == ControlDirection.UNLOCK);
    }

    @Override public boolean requiresOwnerOptIn(ControlDirection direction) {
        return direction == ControlDirection.LOCK || direction == ControlDirection.UNLOCK;
    }

    @Override public Policy policy() {
        return Policy.GALAXY_DEFAULT;
    }
}
