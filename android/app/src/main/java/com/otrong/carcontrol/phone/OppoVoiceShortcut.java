package com.otrong.carcontrol.phone;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.util.Log;

import java.util.List;

/** A launcher shortcut that supplies no command, brand, or proof of authorization. */
final class OppoVoiceShortcut {
    private static final String ID = "oppo-voice-confirmation";

    private OppoVoiceShortcut() {}

    static void sync(Context context, boolean enabled) {
        ShortcutManager shortcuts = context.getSystemService(ShortcutManager.class);
        if (shortcuts == null) return;
        try {
            ShortcutInfo existing = shortcuts.getDynamicShortcuts().stream()
                    .filter(shortcut -> ID.equals(shortcut.getId())).findFirst().orElse(null);
            if (!enabled) {
                if (existing != null || shortcuts.getPinnedShortcuts().stream()
                        .anyMatch(shortcut -> ID.equals(shortcut.getId()) && shortcut.isEnabled())) {
                    shortcuts.disableShortcuts(List.of(ID));
                }
                return;
            }
            Intent launcher = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
            if (launcher == null || launcher.getComponent() == null) return;
            if (existing != null && launcher.getComponent().equals(existing.getActivity())) return;
            if (shortcuts.getPinnedShortcuts().stream()
                    .anyMatch(shortcut -> ID.equals(shortcut.getId()) && !shortcut.isEnabled())) {
                shortcuts.enableShortcuts(List.of(ID));
            }
            Intent open = new Intent(context, MainActivity.class).setAction(MainActivity.SHOW_OPPO_CONFIRMATION)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            shortcuts.addDynamicShortcuts(List.of(new ShortcutInfo.Builder(context, ID)
                    .setActivity(launcher.getComponent())
                    .setShortLabel("打开车控确认页")
                    .setIcon(Icon.createWithResource(context, R.drawable.ic_garage))
                    .setIntent(open)
                    .build()));
        } catch (RuntimeException unavailable) {
            Log.i("OppoVoiceShortcut", "Launcher shortcut unavailable");
        }
    }
}
