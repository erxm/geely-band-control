package com.otrong.carcontrol.phone;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

public class MiHomeNotificationListener extends NotificationListenerService {
    private static MiHomeNotificationListener bound;
    private boolean readingGalaxyKey;

    static boolean hasAccess(Context context) {
        return context.getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(new ComponentName(context, com.garage.bandcontrol.MiHomeNotificationListener.class));
    }

    static void syncBinding(GarageApp app) {
        MiHomeNotificationListener current = bound;
        if (!app.needsNotificationListener()) {
            if (current != null) current.unbindWhenIdle();
            return;
        }
        if (current != null) {
            current.syncGalaxyKey();
        } else if (hasAccess(app)) {
            requestRebind(new ComponentName(app, com.garage.bandcontrol.MiHomeNotificationListener.class));
        }
    }

    @Override public void onListenerConnected() {
        bound = this;
        if (!app().needsNotificationListener()) {
            unbindWhenIdle();
            return;
        }
        app().setVoiceListenerConnected(true);
        syncGalaxyKey();
    }

    private void syncGalaxyKey() {
        boolean needed = app().usesGalaxyKeyNotifications();
        if (readingGalaxyKey == needed) return;
        readingGalaxyKey = needed;
        if (needed) refreshGalaxyKeyNotifications();
        else app().galaxyKeyNotifications.clear();
    }

    private void unbindWhenIdle() {
        clearBinding();
        requestUnbind();
    }

    static void refreshGalaxyKeyNotifications() {
        MiHomeNotificationListener current = bound;
        if (current == null || !current.readingGalaxyKey || !current.app().usesGalaxyKeyNotifications()) return;
        current.refreshKeyNotifications(current.app().galaxyKeyNotifications);
    }

    /** Optional identity evidence from an already enabled listener. Does not dispatch notification actions. */
    static boolean identifiesCurrentLynkPeer(String address) {
        MiHomeNotificationListener listener = bound;
        if (listener == null || !listener.app().voiceListenerConnected() || listener.app().brand != BrandConfig.LYNKCO) return false;
        var notices = new OfficialKeyNotifications(BrandConfig.LYNKCO.packageName);
        listener.refreshKeyNotifications(notices);
        return notices.identifies(address, System.currentTimeMillis());
    }

    private void refreshKeyNotifications(OfficialKeyNotifications notices) {
        try {
            StatusBarNotification[] active = getActiveNotifications();
            notices.clear();
            if (active != null) {
                for (StatusBarNotification notice : active) notices.update(this, notice);
            }
        } catch (SecurityException | IllegalStateException unavailable) {
            notices.clear();
        }
    }

    @Override public void onListenerDisconnected() {
        clearBinding();
    }

    @Override public void onDestroy() {
        clearBinding();
        super.onDestroy();
    }

    private void clearBinding() {
        if (bound != this) return;
        bound = null;
        readingGalaxyKey = false;
        app().galaxyKeyNotifications.clear();
        app().setVoiceListenerConnected(false);
    }

    @Override public void onNotificationPosted(StatusBarNotification posted) {
        if (bound != this) return;
        GarageApp app = app();
        String source = posted.getPackageName();
        if (BrandConfig.LYNKCO.packageName.equals(source) && app.brand == BrandConfig.LYNKCO) {
            app.lynkKey.verifyCurrentOfficialPeer();
            return;
        }
        if (BrandConfig.GALAXY.packageName.equals(source)) {
            if (readingGalaxyKey && app.usesGalaxyKeyNotifications()) app.galaxyKeyNotifications.update(this, posted);
            return;
        }
        if (!app.listensForVoice(source)) return;
        if (OppoVoiceAdapter.PACKAGE.equals(source) && Build.VERSION.SDK_INT >= 29
                && (!source.equals(posted.getOpPkg()) || !ModuleRegistry.Voice.OPPO.matchesUid(this, posted.getUid()))) return;
        Notification notification = posted.getNotification();
        Bundle extras = notification.extras;
        if (extras == null || (notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        boolean handled = app.onVoiceNotification(new VoiceAdapter.Notice(source, posted.getKey(), posted.getPostTime(),
                extras.getCharSequence(Notification.EXTRA_TEXT), extras.getCharSequence(Notification.EXTRA_BIG_TEXT),
                extras.getCharSequence(Notification.EXTRA_TITLE)));
        if (handled && MiHomeVoice.isSource(source) && posted.isClearable()) {
            dismissHandledMiHomeNotification(posted);
        }
    }

    private void dismissHandledMiHomeNotification(StatusBarNotification posted) {
        String key = posted.getKey();
        try {
            StatusBarNotification[] active = getActiveNotifications(new String[]{key});
            // A replacement can reuse the same key while the command is being handled.
            if (active != null && active.length == 1 && active[0].getPostTime() == posted.getPostTime()) {
                cancelNotification(key);
            }
        } catch (SecurityException | IllegalStateException unavailable) {
            Log.w("MiHomeNotification", "Unable to dismiss processed Mi Home notification", unavailable);
        }
    }

    @Override public void onNotificationRemoved(StatusBarNotification removed) {
        if (bound != this) return;
        String source = removed.getPackageName();
        if (readingGalaxyKey && BrandConfig.GALAXY.packageName.equals(source)) {
            app().galaxyKeyNotifications.remove(removed.getKey());
        }
    }

    private GarageApp app() { return (GarageApp) getApplication(); }
}
