package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public final class OppoVoiceAdapterTest {
    private static final long NOW = 60_000;
    private static final String TEST = "GALAXY_V1:TEST";
    private static final String OPEN = "GALAXY_V1:OPEN_CONFIRMATION";
    private final OppoVoiceAdapter adapter = new OppoVoiceAdapter();
    private final VoiceIngress ingress = new VoiceIngress();

    @Test public void exactFieldsRouteToTestOrAnInertConfirmationPage() {
        VoiceAdapter.Proposal test = adapter.parse(BrandConfig.GALAXY, notice("test", NOW, TEST, TEST, "小布"));
        assertEquals(ModuleRegistry.Voice.OPPO, test.source());
        assertEquals("正文", test.matchedField());
        assertEquals(ActionRouter.VoiceRoute.TEST, ActionRouter.classifyVoice(test, BrandConfig.GALAXY));

        VoiceAdapter.Proposal page = adapter.parse(BrandConfig.GALAXY, notice("page", NOW, "小布", OPEN, null));
        assertEquals("展开正文", page.matchedField());
        assertEquals(ActionRouter.VoiceRoute.CONFIRMATION_PAGE, ActionRouter.classifyVoice(page, BrandConfig.GALAXY));
        assertNull(page.action());
        assertNull(page.direction());
        assertNull(page.toggle());
        assertEquals("标题", adapter.parse(BrandConfig.GALAXY, notice("title", NOW, null, null, OPEN)).matchedField());
    }

    @Test public void rejectsWhitespaceConflictingFieldsAndTheWrongBrand() {
        assertNull(adapter.parse(BrandConfig.GALAXY, notice("prefix", NOW, "小布 " + TEST, null, null)));
        assertNull(adapter.parse(BrandConfig.GALAXY, notice("space", NOW, TEST + " ", null, null)));
        assertNull(adapter.parse(BrandConfig.GALAXY, notice("conflict", NOW, TEST, null, OPEN)));
        assertNull(adapter.parse(BrandConfig.GEELY, notice("wrong", NOW, OPEN, null, null)));
        assertNull(adapter.parse(BrandConfig.GALAXY, notice("mixed", NOW, TEST, "ZEEKR_V1:TEST", null)));
        for (BrandConfig brand : BrandConfig.options()) {
            assertNotNull(adapter.parse(brand, notice("own", NOW, brand.namespace + ":TEST", null, null)));
        }
    }

    @Test public void galaxyAliasesPreserveOnlyTestAndConfirmationPage() {
        VoiceAdapter.Proposal page = adapter.parse(BrandConfig.GALAXY,
                notice("legacy", NOW, "GARAGE_V1:OPEN_CONFIRMATION", OPEN, null));
        assertEquals("GALAXY_V1", page.namespace());
        assertEquals(VoiceAdapter.Kind.OPEN_CONFIRMATION, page.kind());
        assertNull(adapter.parse(BrandConfig.GALAXY, notice("conflict", NOW, "GARAGE_V1:TEST", OPEN, null)));
        assertNull(adapter.parse(BrandConfig.GALAXY, notice("control", NOW, "GARAGE_V1:UNLOCK", null, null)));
    }

    @Test public void notificationSourceAndCurrentBrandMustBothBeAllowed() {
        VoiceAdapter.Notice wrongSource = new VoiceAdapter.Notice("com.coloros.shortcuts.other", "spoof", NOW, TEST, null, null);
        assertNull(ingress.receive(BrandConfig.GALAXY, wrongSource, (source, brand) -> true, NOW, 0));
        VoiceAdapter.Notice test = notice("off", NOW, TEST, null, null);
        assertNull(ingress.receive(BrandConfig.GALAXY, test, (source, brand) -> false, NOW, 0));
        assertNull(ingress.receive(BrandConfig.GALAXY, test,
                (source, brand) -> source == ModuleRegistry.Voice.MI_HOME, NOW, 0));
        assertNull(ingress.receive(BrandConfig.GEELY, notice("other", NOW, "GEELY_V1:TEST", null, null),
                (source, brand) -> brand == BrandConfig.GALAXY, NOW, 0));
        assertNotNull(receive(test, NOW, 0));
    }

    @Test public void expiresAtThirtySecondsAndDebouncesEachIntentForFiveSeconds() {
        assertNull(receive(notice("old", NOW - VoiceIngress.MAX_AGE_MS - 1, TEST, null, null), NOW, 0));
        assertNull(receive(notice("future", NOW + 1, TEST, null, null), NOW, 0));
        VoiceAdapter.Notice first = notice("first", NOW - VoiceIngress.MAX_AGE_MS, TEST, null, null);
        assertNotNull(receive(first, NOW, 0));
        assertNull(receive(notice("same-action", NOW + 1, TEST, null, null), NOW + 1, 1));
        assertNotNull(receive(notice("other-action", NOW + 1, OPEN, null, null), NOW + 1, 1));
        assertNotNull(receive(notice("boundary", NOW + VoiceIngress.REPEAT_MS, TEST, null, null),
                NOW + VoiceIngress.REPEAT_MS, VoiceIngress.REPEAT_MS));
    }

    @Test public void reEnablingAnAdapterDoesNotReplayARecentNotification() {
        VoiceAdapter.Notice page = notice("page", NOW, OPEN, null, null);
        assertNotNull(receive(page, NOW, 0));
        ingress.stop(ModuleRegistry.Voice.OPPO);
        assertNull(receive(page, NOW + VoiceIngress.REPEAT_MS, VoiceIngress.REPEAT_MS));
    }

    @Test public void pilotCannotRouteAnyCarActionEvenIfAProposalReachesTheCore() {
        for (MiHomeVoice.Command command : MiHomeVoice.Command.values()) {
            if (command == MiHomeVoice.Command.TEST) continue;
            assertNull(adapter.parse(BrandConfig.GALAXY, notice("control", NOW, command.code, null, null)));
        }
        for (VoiceAdapter.Kind kind : VoiceAdapter.Kind.values()) {
            VoiceAdapter.Proposal proposal = new VoiceAdapter.Proposal(ModuleRegistry.Voice.OPPO, BrandConfig.GALAXY.namespace,
                    kind, CarAction.LOCK, ControlDirection.UNLOCK, null, "", "", NOW);
            assertEquals(ActionRouter.VoiceRoute.REJECTED, ActionRouter.classifyVoice(proposal, BrandConfig.GALAXY));
        }
        assertEquals(ActionRouter.VoiceRoute.REJECTED,
                ActionRouter.classifyVoice(adapter.parse(BrandConfig.GALAXY, notice("page", NOW, OPEN, null, null)),
                        BrandConfig.LYNKCO));
    }

    private VoiceIngress.Accepted receive(VoiceAdapter.Notice notice, long now, long elapsed) {
        return ingress.receive(BrandConfig.GALAXY, notice, (source, brand) ->
                source == ModuleRegistry.Voice.OPPO && brand == BrandConfig.GALAXY, now, elapsed);
    }

    private static VoiceAdapter.Notice notice(String key, long postedAt, String text, String expanded, String title) {
        return new VoiceAdapter.Notice(OppoVoiceAdapter.PACKAGE, key, postedAt, text, expanded, title);
    }
}
