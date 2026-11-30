package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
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
}
