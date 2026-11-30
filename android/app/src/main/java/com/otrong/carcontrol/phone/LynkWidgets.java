package com.otrong.carcontrol.phone;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.view.View;
import java.util.function.IntConsumer;

/** Configurable slot identities shared by 4.2.9 through 4.3.1. */
final class LynkWidgets extends GalaxyWidgets {
    enum SlotState {
        READY(""), LOADING("loading"), UNKNOWN("unknown"), CONFIRMING("");

        final String wireValue;

        SlotState(String wireValue) { this.wireValue = wireValue; }
    }

    // Vehicle state is independent of whether the official toggle has a current click target.
    static final String STATE_UNKNOWN = "state_unknown";

    static final class SlotHistory {
        private String fingerprint = "";
        long generation;
        String label = "";
        long signatureChangedAt = -1;
        long markInvalidatedAt = -1;

        boolean changedFrom(String current) {
            return !current.isEmpty() && !fingerprint.isEmpty() && !fingerprint.equals(current);
        }

        boolean observe(String current) {
            if (current.isEmpty()) return false;
            boolean changed = changedFrom(current);
            if (changed) {
                generation++;
                label = "";
            }
            fingerprint = current;
            return changed;
        }
    }

    LynkWidgets(Context context, SharedPreferences prefs, Handler main, IntConsumer onChange, BrandConfig config) {
        super(context, prefs, main, onChange, config);
    }

    static Binding binding(WidgetTree.Button button) {
        CarAction action = actionForSlot(button.slot());
        return action == null ? null : new Binding(button.slot(), button.fingerprint(), action.id, "");
    }

    static CarAction actionForSlot(String slot) {
        return switch (slot) {
            case "fr_unlock" -> CarAction.LYNK_UNLOCK;
            case "fr_window" -> CarAction.LYNK_WINDOW;
            case "fr_kjck" -> CarAction.LYNK_KJCK;
            case "fr_ccqk" -> CarAction.LYNK_CCQK;
            default -> null;
        };
    }

    static SlotState slotState(WidgetTree tree, View root, String slot,
                               WidgetTree.Button button, boolean ownerMarked) {
        if (tree.confirmationVisible(root)) return SlotState.CONFIRMING;
        if (tree.loading(root) || tree.slotLoading(root, slot)) return SlotState.LOADING;
        if (button == null || (!ownerMarked && button.match() == null && button.lynkIcon() == null)) {
            return SlotState.UNKNOWN;
        }
        return SlotState.READY;
    }
}
