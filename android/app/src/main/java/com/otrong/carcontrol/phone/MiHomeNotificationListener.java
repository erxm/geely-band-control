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
    static boolean hasAccess(Context context) {
        return context.getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(new ComponentName(context, com.garage.bandcontrol.MiHomeNotificationListener.class));
    }

    @Override public void onListenerConnected() {
        GarageApp app = app();
        app.galaxyKeyNotifications.clear();
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active != null) {
                for (StatusBarNotification notice : active) app.galaxyKeyNotifications.update(this, notice);
            }
        } catch (SecurityException | IllegalStateException unavailable) {
            app.galaxyKeyNotifications.clear();
        }
        app.setVoiceListenerConnected(true);
    }

    @Override public void onListenerDisconnected() {
        app().galaxyKeyNotifications.clear();
        app().setVoiceListenerConnected(false);
    }

    @Override public void onDestroy() {
        app().galaxyKeyNotifications.clear();
        app().setVoiceListenerConnected(false);
        super.onDestroy();
    }

    @Override public void onNotificationPosted(StatusBarNotification posted) {
        GarageApp app = app();
        String source = posted.getPackageName();
        if (BrandConfig.GALAXY.packageName.equals(source)) {
            app.galaxyKeyNotifications.update(this, posted);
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
        if (BrandConfig.GALAXY.packageName.equals(removed.getPackageName())) {
            app().galaxyKeyNotifications.remove(removed.getKey());
        }
    }

    private GarageApp app() { return (GarageApp) getApplication(); }
}
