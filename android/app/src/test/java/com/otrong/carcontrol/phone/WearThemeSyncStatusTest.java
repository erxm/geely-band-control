package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.appearance.WearThemeSync;
import com.otrong.carcontrol.appearance.WearThemeSync.Phase;
import com.otrong.carcontrol.appearance.WearThemeSync.Report;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class WearThemeSyncStatusTest {
    private static final String SELECTION = "00000000-0000-0000-0000-000000000001";
    private static final String RETRY = "00000000-0000-0000-0000-000000000002";
    private static final WearTransport.Session WATCH = new WearTransport.Session(ModuleRegistry.Wear.SPP, "watch", 1);
    private static final WearTransport.Session BAND = new WearTransport.Session(ModuleRegistry.Wear.VELA, "band", 2);

    @Test public void appliedRequiresCurrentTokenAndEachDeviceIsReportedSeparately() {
        var tracker = new WearThemeSyncStatus();
        assertTrue(tracker.summary(SELECTION).text().contains("待连接"));
        tracker.observe(WATCH, new Report("", null), 1);
        assertEquals("同步中", tracker.summary(SELECTION).text());
        tracker.observe(WATCH, new Report(SELECTION, Phase.APPLIED), 10);
        tracker.observe(BAND, new Report(SELECTION, Phase.PALETTE), 20);
        assertEquals("已应用 1 台 · 已应用配色 1 台", tracker.summary(SELECTION).text());
        assertEquals("同步中 2 台", tracker.summary(RETRY).text());
        tracker.observe(BAND, new Report(RETRY, Phase.LOCAL), 30);
        assertEquals("同步中 1 台 · 使用本机主题 1 台", tracker.summary(RETRY).text());
    }

    @Test public void failureCanRetryAndOfflineOrLegacyDevicesNeverCountAsApplied() {
        var tracker = new WearThemeSyncStatus();
        tracker.observe(WATCH, new Report(SELECTION, Phase.FAILED), 100);
        assertTrue(tracker.summary(SELECTION).canRetry());
        assertFalse(tracker.summary(RETRY).canRetry());
        assertTrue(tracker.disconnected(WATCH));
        tracker.observe(BAND, null, 200);
        assertTrue(tracker.summary(SELECTION).text().contains("需更新"));
        tracker.expire(tracker.nextExpiry());
        assertTrue(tracker.summary(SELECTION).text().contains("待连接"));
    }

    @Test public void wireDistinguishesLegacyIdleAndTypedReports() throws Exception {
        var status = new JSONObject().put("v", 1).put("type", "status").put("id", "status-01");
        assertNull(decode(status).themeSync());
        assertEquals(new Report("", null), decode(status.put(WearThemeSync.FIELD, new JSONArray())).themeSync());
        var applied = new Report(SELECTION, Phase.APPLIED);
        assertEquals(applied, decode(status.put(WearThemeSync.FIELD, applied.json())).themeSync());
        assertNull(decode(status.put(WearThemeSync.FIELD, new JSONArray().put(RETRY).put("done"))).themeSync());
    }

    private static BandMessage decode(JSONObject status) throws Exception {
        return BandMessage.decode(status.toString().getBytes(StandardCharsets.UTF_8));
    }
}
