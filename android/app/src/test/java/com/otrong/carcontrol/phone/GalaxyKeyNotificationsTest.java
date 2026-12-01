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
        var ready = new GalaxyKeyNotifications.KeyNotice(unlock, lock, true);
        assertSame(unlock, ready.button(ControlDirection.UNLOCK));
        assertSame(lock, ready.button(ControlDirection.LOCK));
        assertNull(new GalaxyKeyNotifications.KeyNotice(null, lock, true).button(ControlDirection.UNLOCK));
        assertNull(new GalaxyKeyNotifications.KeyNotice(unlock, lock, false).button(ControlDirection.UNLOCK));
    }

    @Test public void conflictingResourceAndLabelCannotSupplyADirection() {
        assertNull(GalaxyKeyNotifications.viewDirection("notif_tv_lock", "解锁"));
        assertNull(GalaxyKeyNotifications.viewDirection("notif_tv_unlock", "上锁"));
        assertEquals(ControlDirection.UNLOCK, GalaxyKeyNotifications.viewDirection("notif_tv_unlock", "解锁"));
    }
}
