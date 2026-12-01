package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public final class GalaxyKeyNotificationsTest {
    @Test public void recognizesDirectionalButtons() {
        assertEquals(ControlDirection.UNLOCK, GalaxyKeyNotifications.direction("解锁"));
        assertEquals(ControlDirection.LOCK, GalaxyKeyNotifications.direction("上锁"));
        assertEquals(ControlDirection.LOCK, GalaxyKeyNotifications.direction(" 闭锁 "));
    }

    @Test public void ignoresToggleAndDescriptiveLabels() {
        assertNull(GalaxyKeyNotifications.direction("解锁或上锁"));
        assertNull(GalaxyKeyNotifications.direction("已解锁"));
        assertNull(GalaxyKeyNotifications.direction("钥匙设置"));
    }

    @Test public void readinessRequiresAnExplicitConnectedStatus() {
        assertTrue(GalaxyKeyNotifications.readyText("手机钥匙已连接"));
        assertTrue(GalaxyKeyNotifications.readyText("车辆已连接"));
        assertTrue(GalaxyKeyNotifications.readyText("连接状态：已连接"));
        assertFalse(GalaxyKeyNotifications.readyText("手机钥匙未连接"));
        assertFalse(GalaxyKeyNotifications.readyText("请确认手机钥匙已连接"));
        assertFalse(GalaxyKeyNotifications.readyText("正在连接"));
    }

    @Test public void usesOnlyTheRequestedDirectionOnAReadyNotice() {
        var unlock = new GalaxyKeyNotifications.Button(null, null);
        var lock = new GalaxyKeyNotifications.Button(null, null);
        var ready = new GalaxyKeyNotifications.KeyNotice(unlock, lock, true, "", 1000);
        assertSame(unlock, ready.button(ControlDirection.UNLOCK));
        assertSame(lock, ready.button(ControlDirection.LOCK));
        assertNull(new GalaxyKeyNotifications.KeyNotice(null, lock, true, "", 1000).button(ControlDirection.UNLOCK));
        assertNull(new GalaxyKeyNotifications.KeyNotice(unlock, lock, false, "", 1000).button(ControlDirection.UNLOCK));
    }

    @Test public void onlyFreshConnectedNoticesWithTheExactDeviceCanIdentifyAPeer() {
        String address = "02:00:00:00:12:AB";
        var ready = new GalaxyKeyNotifications.KeyNotice(null, null, true, address, 1_000);
        assertTrue(ready.identifies(address, 2_000));
        assertFalse(ready.identifies(address, 31_001));
        assertFalse(ready.identifies(address, 999));
        assertFalse(ready.identifies("02:00:00:00:12:CD", 2_000));
        assertFalse(new GalaxyKeyNotifications.KeyNotice(null, null, false, address, 1_000).identifies(address, 2_000));
        assertFalse(new GalaxyKeyNotifications.KeyNotice(null, null, true, "", 1_000).identifies(address, 2_000));
    }

    @Test public void conflictingResourceAndLabelCannotSupplyADirection() {
        assertNull(GalaxyKeyNotifications.viewDirection("notif_tv_lock", "解锁"));
        assertNull(GalaxyKeyNotifications.viewDirection("notif_tv_unlock", "上锁"));
        assertEquals(ControlDirection.UNLOCK, GalaxyKeyNotifications.viewDirection("notif_tv_unlock", "解锁"));
    }
}
