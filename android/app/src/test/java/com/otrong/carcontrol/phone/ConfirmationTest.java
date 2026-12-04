package com.otrong.carcontrol.phone;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class ConfirmationTest {
    @Test public void aConfirmationOnlyDispatchesOnceForItsNode() {
        Confirmation registry = new Confirmation();
        String token = registry.prepare("band-a", CarAction.CLIMATE, "card-1-air", 0);
        assertFalse(registry.consume("band-b", CarAction.CLIMATE, token, "card-1-air", 100));
        assertTrue(registry.consume("band-a", CarAction.CLIMATE, token, "card-1-air", 100));
        assertFalse(registry.consume("band-a", CarAction.CLIMATE, token, "card-1-air", 120));
    }

    @Test public void rejectsExpiredTokensAndChangedButtons() {
        Confirmation registry = new Confirmation();
        String expired = registry.prepare("band", CarAction.TRUNK, "mapped-trunk", 0);
        assertFalse(registry.consume("band", CarAction.TRUNK, expired, "mapped-trunk", Confirmation.LIFETIME_MS));
        String changed = registry.prepare("band", CarAction.LOCK, "unlock", 0);
        assertFalse(registry.consume("band", CarAction.LOCK, changed, "lock", 100));
        assertFalse(registry.consume("band", CarAction.LOCK, changed, "unlock", 110));
    }

    @Test public void switchingModesInvalidatesAConfirmation() {
        Confirmation registry = new Confirmation();
        String token = registry.prepare("band", CarAction.SENTRY, "sentry", 0);
        registry.clear();
        assertFalse(registry.consume("band", CarAction.SENTRY, token, "sentry", 50));
    }

    @Test public void onlyTheMatchingNodeAndTokenCanCancelAConfirmation() {
        Confirmation registry = new Confirmation();
        String one = registry.prepare("first", CarAction.CLIMATE, "climate", 0);
        String two = registry.prepare("second", CarAction.SENTRY, "sentry", 0);
        registry.cancel("first", two);
        registry.cancel("second", two);
        assertTrue(registry.consume("first", CarAction.CLIMATE, one, "climate", 50));
        assertFalse(registry.consume("second", CarAction.SENTRY, two, "sentry", 50));
    }

    @Test public void reconnectingTheSameWearableCannotReuseItsOldTicket() {
        Confirmation registry = new Confirmation();
        WearTransport.Session first = new WearTransport.Session(ModuleRegistry.Wear.SPP, "bt:watch", 1);
        WearTransport.Session second = new WearTransport.Session(ModuleRegistry.Wear.SPP, "bt:watch", 2);
        String token = registry.prepare(first.confirmationKey(), CarAction.TRUNK, "card-trunk", 0);
        registry.disconnect(first.confirmationKey());
        assertFalse(registry.consume(second.confirmationKey(), CarAction.TRUNK, token, "card-trunk", 10));
    }

    @Test public void theSameSlotOnAnotherBrandOrWithAnotherDirectionInvalidatesAV1Ticket() {
        Confirmation registry = new Confirmation();
        BrandAdapter.Target original = new BrandAdapter.Target(BrandConfig.Brand.GALAXY, 3, 5, "slot",
                "fingerprint", "锁", "状态", ControlDirection.LOCK, null, 0);
        BrandAdapter.Target otherBrand = new BrandAdapter.Target(BrandConfig.Brand.GEELY, 3, 5, "slot",
                "fingerprint", "锁", "状态", ControlDirection.LOCK, null, 0);
        BrandAdapter.Target reversed = new BrandAdapter.Target(BrandConfig.Brand.GALAXY, 3, 6, "slot",
                "fingerprint", "锁", "状态", ControlDirection.UNLOCK, null, 0);
        BrandAdapter.Target sameButtonRedrawn = new BrandAdapter.Target(BrandConfig.Brand.GALAXY, 3, 6, "slot",
                "fingerprint", "锁", "状态", ControlDirection.LOCK, null, 0);
        String token = registry.prepare("band", CarAction.LOCK, original.key(), 0);
        assertFalse(registry.consume("band", CarAction.LOCK, token, otherBrand.key(), 10));
        token = registry.prepare("band", CarAction.LOCK, original.key(), 0);
        assertFalse(registry.consume("band", CarAction.LOCK, token, reversed.key(), 10));
        token = registry.prepare("band", CarAction.LOCK, original.key(), 0);
        assertTrue(registry.consume("band", CarAction.LOCK, token, sameButtonRedrawn.key(), 10));
    }

    @Test public void statelessQuickActionsAndLynkFunctionNamesAreIdentified() {
        BrandAdapter.Target lynkFind = new BrandAdapter.Target(BrandConfig.Brand.LYNKCO, 1, 1, "fr_kjck",
                "fp", "寻车", "", null, LynkWidgetIcons.Kind.FIND, 0);
        BrandAdapter.Target lynkEngine = new BrandAdapter.Target(BrandConfig.Brand.LYNKCO, 1, 1, "fr_kjck",
                "fp", "发动机", "", null, LynkWidgetIcons.Kind.ENGINE, 0);
        assertTrue(ConfirmationCoordinator.isStatelessQuickAction(CarAction.FIND, null));
        assertTrue(ConfirmationCoordinator.isStatelessQuickAction(CarAction.LYNK_KJCK, lynkFind));
        assertFalse(ConfirmationCoordinator.isStatelessQuickAction(CarAction.LYNK_KJCK, lynkEngine));
        assertEquals("车锁", LynkConfirmation.LOCK_TOGGLE.functionName());
        assertEquals("寻车", LynkConfirmation.FIND.functionName());
        assertEquals("发动机", LynkConfirmation.ENGINE.functionName());
        assertFalse(LynkConfirmation.FIND.matches("确认寻车"));
    }

    @Test public void lynkAutomaticLockConfirmationRequiresTheRequestedDirection() {
        var departure = LynkConfirmation.forLockDirection(ControlDirection.LOCK);
        var approach = LynkConfirmation.forLockDirection(ControlDirection.UNLOCK);
        assertTrue(departure.matches("确认闭锁车辆？"));
        assertFalse(departure.matches("确认解锁车门？"));
        assertTrue(approach.matches("确认解锁车门？"));
        assertFalse(approach.matches("确认闭锁车辆？"));
        assertFalse(approach.matches("确认车锁操作？"));
        assertNull(LynkConfirmation.forLockDirection(ControlDirection.OPEN));
    }
}
