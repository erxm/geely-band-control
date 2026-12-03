package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class MiHomeNotificationListenerTest {
    @Test public void enforcesCooldownBeforeTogglingComponentBinding() {
        assertTrue(MiHomeNotificationListener.canToggleComponent(1_000L, 0L));
        assertFalse(MiHomeNotificationListener.canToggleComponent(10_000L, 1_000L));
        assertFalse(MiHomeNotificationListener.canToggleComponent(30_999L, 1_000L));
        assertTrue(MiHomeNotificationListener.canToggleComponent(31_000L, 1_000L));
    }
}
