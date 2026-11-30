package com.otrong.carcontrol.phone;

import org.junit.Test;

import static com.otrong.carcontrol.phone.LynkWidgetIcons.IconStatus.MATCHED;
import static com.otrong.carcontrol.phone.LynkWidgetIcons.IconStatus.NO_CURRENT;
import static com.otrong.carcontrol.phone.LynkWidgetIcons.IconStatus.NO_DRAWABLE;
import static com.otrong.carcontrol.phone.WidgetTree.LynkScanResult.*;
import static org.junit.Assert.assertEquals;

public final class LynkSlotScanTest {
    @Test public void diagnosesAnAbsentIconEvenWhenTheContainerRemainsVisible() {
        var missing = new WidgetTree.LynkNodes(1, 1, 0, 0, 0, 0, 0, 0);
        assertEquals(ICON_MISSING, missing.result(false, false, NO_DRAWABLE, true));
        assertEquals(LOADING, missing.result(false, true, NO_DRAWABLE, true));
        assertEquals(CONFIRMING, missing.result(true, true, NO_DRAWABLE, true));
        var hidden = new WidgetTree.LynkNodes(1, 0, 1, 0, 32, 32, 1, 0);
        assertEquals(CONTAINER_HIDDEN, hidden.result(false, false, MATCHED, true));
    }

    @Test public void distinguishesMissingDrawableZeroSizeAndDuplicateClicks() {
        var zeroSize = new WidgetTree.LynkNodes(1, 1, 1, 1, 0, 32, 1, 0);
        assertEquals(ZERO_SIZE, zeroSize.result(false, false, MATCHED, true));
        var duplicates = new WidgetTree.LynkNodes(1, 1, 1, 1, 32, 32, 2, 2);
        assertEquals(MULTIPLE_CLICK_TARGETS, duplicates.result(false, false, MATCHED, true));
        assertEquals(NO_CURRENT_DRAWABLE, duplicates.result(false, false, NO_CURRENT, true));
        var normal = new WidgetTree.LynkNodes(1, 1, 1, 1, 32, 32, 1, 1);
        assertEquals(WidgetTree.LynkScanResult.NO_DRAWABLE, normal.result(false, false, NO_DRAWABLE, true));
        assertEquals(PROVIDER_UNAVAILABLE, normal.result(false, false, MATCHED, false));
        assertEquals(SCANNED, normal.result(false, false, MATCHED, true));
    }
}
