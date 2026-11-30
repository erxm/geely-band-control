package com.otrong.carcontrol.phone;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

public class MiHomeNotificationListener extends NotificationListenerService {
    private static MiHomeNotificationListener keyListener;

    static boolean hasAccess(Context context) {
        return context.getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(new ComponentName(context, com.garage.bandcontrol.MiHomeNotificationListener.class));
    }

    @Override public void onListenerConnected() {
        keyListener = this;
        refreshGalaxyKeyNotifications();
        app().setVoiceListenerConnected(true);
    }

    static void refreshGalaxyKeyNotifications() {
        MiHomeNotificationListener current = keyListener;
        if (current == null) return;
        GalaxyKeyNotifications notices = current.app().galaxyKeyNotifications;
        try {
            StatusBarNotification[] active = current.getActiveNotifications();
            notices.clear();
            if (active != null) {
                for (StatusBarNotification notice : active) notices.update(current, notice);
            }
        } catch (SecurityException | IllegalStateException unavailable) {
            notices.clear();
        }
    }

    @Override public void onListenerDisconnected() {
        clearKeyListener();
    }

    @Override public void onDestroy() {
        clearKeyListener();
        super.onDestroy();
    }

    private void clearKeyListener() {
        if (keyListener != this) return;
        keyListener = null;
        app().galaxyKeyNotifications.clear();
        app().setVoiceListenerConnected(false);
    }

    @Override public void onNotificationPosted(StatusBarNotification posted) {
        GarageApp app = app();
        String source = posted.getPackageName();
        if (BrandConfig.GALAXY.packageName.equals(source)) {
            if (keyListener == this) app.galaxyKeyNotifications.update(this, posted);
            return;
        }
        if (!app.listensForVoice(source)) return;
        if (OppoVoiceAdapter.PACKAGE.equals(source) && Build.VERSION.SDK_INT >= 29
                && (!source.equals(posted.getOpPkg()) || !ModuleRegistry.Voice.OPPO.matchesUid(this, posted.getUid()))) return;
        Notification notification = posted.getNotification();
        Bundle extras = notification.extras;
        if (extras == null || (notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        app.onVoiceNotification(new VoiceAdapter.Notice(source, posted.getKey(), posted.getPostTime(),
                extras.getCharSequence(Notification.EXTRA_TEXT), extras.getCharSequence(Notification.EXTRA_BIG_TEXT),
                extras.getCharSequence(Notification.EXTRA_TITLE)));
    }

    @Override public void onNotificationRemoved(StatusBarNotification removed) {
        if (keyListener == this && BrandConfig.GALAXY.packageName.equals(removed.getPackageName())) {
            app().galaxyKeyNotifications.remove(removed.getKey());
        }
    }

    private GarageApp app() { return (GarageApp) getApplication(); }
}
