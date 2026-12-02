package com.otrong.carcontrol.phone;

import org.junit.Test;

import static com.otrong.carcontrol.phone.LynkWidgetIcons.LockAppearance.LOCKED;
import static com.otrong.carcontrol.phone.LynkWidgetIcons.LockAppearance.UNKNOWN;
import static com.otrong.carcontrol.phone.LynkWidgetIcons.LockAppearance.UNLOCKED;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public final class LynkWidgetAutomaticLockTest {
    @Test public void acceptsOnlyAnExplicitDirectionOrAnUncontestedOwnerMark() {
        assertEquals(ControlDirection.LOCK, LynkWidgets.automaticLockReading(null, "闭锁", UNKNOWN).direction());
        assertEquals(ControlDirection.UNLOCK, LynkWidgets.automaticLockReading(null, "解锁车门", UNKNOWN).direction());
        assertEquals(ControlDirection.LOCK, LynkWidgets.automaticLockReading(ControlDirection.LOCK, "车门已解锁", UNKNOWN).direction());
        assertEquals(ControlDirection.UNLOCK, LynkWidgets.automaticLockReading(ControlDirection.UNLOCK, "车锁", UNKNOWN).direction());
        assertNull(LynkWidgets.automaticLockReading(null, "车锁", UNKNOWN).direction());
        assertNull(LynkWidgets.automaticLockReading(null, "车辆已解锁", UNKNOWN).direction());
        assertNull(LynkWidgets.automaticLockReading(ControlDirection.UNLOCK, "上锁车门", UNKNOWN).direction());
        assertNull(LynkWidgets.automaticLockReading(ControlDirection.LOCK, "车门已闭锁", UNKNOWN).direction());
    }

    @Test public void lockActionLabelsAreNotTreatedAsReadback() {
        assertEquals(Boolean.FALSE, LynkWidgets.explicitLocked("车辆已解锁"));
        assertEquals(Boolean.TRUE, LynkWidgets.explicitLocked("车辆已闭锁"));
        assertNull(LynkWidgets.explicitLocked("闭锁"));
        assertNull(LynkWidgets.explicitLocked("解锁"));
    }

    @Test public void exactIconIdentifiesCurrentLockStateAndTheOppositeAction() {
        assertEquals(new LynkWidgets.LockReading(ControlDirection.UNLOCK, true),
                LynkWidgets.automaticLockReading(null, "", LOCKED));
        assertEquals(new LynkWidgets.LockReading(ControlDirection.LOCK, false),
                LynkWidgets.automaticLockReading(null, "车锁", UNLOCKED));
        assertEquals(new LynkWidgets.LockReading(ControlDirection.LOCK, false),
                LynkWidgets.automaticLockReading(ControlDirection.LOCK, "车辆已解锁", UNLOCKED));
    }

    @Test public void disagreementBetweenIconTextOrOwnerMarkSuppressesActionAndState() {
        var noEvidence = new LynkWidgets.LockReading(null, null);
        assertEquals(noEvidence, LynkWidgets.automaticLockReading(null, "上锁车门", LOCKED));
        assertEquals(noEvidence, LynkWidgets.automaticLockReading(null, "车辆已解锁", LOCKED));
        assertEquals(noEvidence, LynkWidgets.automaticLockReading(ControlDirection.UNLOCK, "车锁", UNLOCKED));
    }
}
