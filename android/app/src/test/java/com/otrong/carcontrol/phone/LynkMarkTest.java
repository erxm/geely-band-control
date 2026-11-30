package com.otrong.carcontrol.phone;
import org.junit.Test;
import static org.junit.Assert.*;
public final class LynkMarkTest {
    @Test public void ownerEvidenceBindsSlotSignatureAndDescription() {
        LynkMark mark = new LynkMark("fr_window", "synthetic-a", "fixture", "车窗微开", "open");
        assertTrue(mark.matches("fr_window", "synthetic-a", "fixture"));
        assertFalse(mark.matches("fr_kjck", "synthetic-a", "fixture"));
        assertFalse(mark.matches("fr_window", "synthetic-b", "fixture"));
        assertFalse(mark.matches("fr_window", "synthetic-a", "changed"));
    }
    @Test public void signatureChangeInvalidatesPreparedTicket() {
        Confirmation confirmations = new Confirmation();
        String token = confirmations.prepare("fixture", CarAction.LYNK_WINDOW, "signature-a", 0);
        assertFalse(confirmations.consume("fixture", CarAction.LYNK_WINDOW, token, "signature-b", 1));
        assertFalse(confirmations.consume("fixture", CarAction.LYNK_WINDOW, token, "signature-a", 2));
    }

    @Test public void missingRenderIsNotEvidenceOfASignatureChange() {
        LynkMark mark = new LynkMark("fr_window", "signature-a", "", "车窗微开", "open");
        assertEquals(LynkMark.Observation.UNOBSERVABLE, mark.observe("fr_window", "", ""));
        assertEquals(LynkMark.Observation.SIGNATURE_CHANGED, mark.observe("fr_window", "signature-b", ""));
        assertEquals(LynkMark.Observation.MATCHED, mark.observe("fr_window", "signature-a", ""));
    }

    @Test public void staleLabelAndTokenDoNotReturnWhenAnObservedSignatureReappears() {
        var history = new LynkWidgets.SlotHistory();
        String fingerprint = "signature-a";
        assertFalse(history.observe(fingerprint));
        history.label = "窗微开";
        String before = new BrandAdapter.Target(BrandConfig.Brand.LYNKCO, 42, 1, "fr_window", fingerprint,
                "fixture", "车窗微开", ControlDirection.OPEN, null, history.generation).key();
        Confirmation confirmations = new Confirmation();
        String token = confirmations.prepare("fixture", CarAction.LYNK_WINDOW, before, 0);
        assertFalse(history.observe(""));
        assertEquals("窗微开", history.label);
        assertTrue(history.observe("signature-b"));
        assertEquals("", history.label);
        assertTrue(history.observe(fingerprint));
        String after = new BrandAdapter.Target(BrandConfig.Brand.LYNKCO, 42, 2, "fr_window", fingerprint,
                "fixture", "车窗微开", ControlDirection.OPEN, null, history.generation).key();
        assertNotEquals(before, after);
        assertFalse(confirmations.consume("fixture", CarAction.LYNK_WINDOW, token, after, 1));
    }
}
