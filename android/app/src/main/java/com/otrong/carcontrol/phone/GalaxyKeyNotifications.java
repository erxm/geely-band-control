package com.otrong.carcontrol.phone;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.service.notification.StatusBarNotification;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.RemoteViews;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Tracks current official key notifications only. All calls run on the main thread. */
final class GalaxyKeyNotifications {
    private static final String PACKAGE = BrandConfig.GALAXY.packageName;
    private final Map<String, KeyNotice> notices = new LinkedHashMap<>();

    record Button(PendingIntent intent, View view) {
        boolean send() throws PendingIntent.CanceledException {
            if (intent != null) {
                intent.send();
                return true;
            }
            return view.performClick();
        }
    }

    private record KeyNotice(Button unlock, Button lock, boolean ready) {}

    void clear() { notices.clear(); }
    void remove(String key) { notices.remove(key); }

    @SuppressWarnings("deprecation")
    void update(Context context, StatusBarNotification posted) {
        if (!PACKAGE.equals(posted.getPackageName())) return;
        notices.remove(posted.getKey());
        if (!Process.myUserHandle().equals(posted.getUser())
                || Build.VERSION.SDK_INT >= 29 && !PACKAGE.equals(posted.getOpPkg())) return;
        try {
            int uid = context.getPackageManager().getPackageUid(PACKAGE, 0);
            if (posted.getUid() != uid) return;
            Notification notification = posted.getNotification();
            NoticeFields fields = new NoticeFields();
            Bundle extras = notification.extras;
            if (extras != null) {
                for (String key : List.of(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT,
                        Notification.EXTRA_BIG_TEXT, Notification.EXTRA_SUB_TEXT)) {
                    fields.observeText(extras.getCharSequence(key));
                }
            }
            RemoteViews remote = notification.bigContentView != null ? notification.bigContentView : notification.contentView;
            if (remote != null && PACKAGE.equals(remote.getPackage())) {
                try {
                    fields.visit(remote.apply(context, new FrameLayout(context)));
                } catch (RuntimeException incompatibleView) {
                    // Standard notification actions remain usable when the custom view cannot be inflated.
                }
            }
            if (!fields.keyNotice || !(fields.ready || fields.disconnected)) return;
            EnumMap<ControlDirection, List<Button>> actions = new EnumMap<>(ControlDirection.class);
            if (notification.actions != null) {
                for (Notification.Action action : notification.actions) {
                    if (action == null || action.actionIntent == null || action.actionIntent.getCreatorUid() != uid
                            || !PACKAGE.equals(action.actionIntent.getCreatorPackage())) continue;
                    add(actions, direction(action.title), new Button(action.actionIntent, null));
                }
            }
            boolean ready = fields.ready && !fields.disconnected;
            notices.put(posted.getKey(), new KeyNotice(fields.choose(ControlDirection.UNLOCK, actions),
                    fields.choose(ControlDirection.LOCK, actions), ready));
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            // A missing, replaced or incompatible official app cannot supply a control.
        }
    }

    boolean ready() {
        KeyNotice notice = singleNotice();
        return notice != null && notice.ready();
    }

    Button button(ControlDirection direction) {
        KeyNotice notice = singleNotice();
        if (notice == null || !notice.ready()) return null;
        return switch (direction) {
            case LOCK -> notice.lock();
            case UNLOCK -> notice.unlock();
            default -> null;
        };
    }

    private KeyNotice singleNotice() {
        return notices.size() == 1 ? notices.values().iterator().next() : null;
    }

    static ControlDirection direction(CharSequence text) {
        return switch (text == null ? "" : text.toString().trim()) {
            case "解锁" -> ControlDirection.UNLOCK;
            case "上锁", "闭锁" -> ControlDirection.LOCK;
            default -> null;
        };
    }

    static boolean readyText(String text) {
        return switch (text) {
            case "已连接", "已连接车辆", "蓝牙钥匙已连接", "手机钥匙已连接" -> true;
            default -> false;
        };
    }

    private static void add(Map<ControlDirection, List<Button>> slots, ControlDirection direction, Button button) {
        if (direction != null) slots.computeIfAbsent(direction, ignored -> new ArrayList<>()).add(button);
    }

    private static final class NoticeFields {
        final EnumMap<ControlDirection, List<Button>> views = new EnumMap<>(ControlDirection.class);
        boolean keyNotice;
        boolean ready;
        boolean disconnected;

        void observeText(CharSequence value) {
            if (value == null) return;
            String text = value.toString().replaceAll("\\s+", "");
            keyNotice |= text.contains("蓝牙钥匙") || text.contains("手机钥匙");
            ready |= readyText(text);
            disconnected |= text.contains("未连接") || text.contains("已断开") || text.contains("连接中");
        }

        void visit(View view) {
            if (view == null || view.getVisibility() != View.VISIBLE) return;
            String id = "";
            if (view.getId() != View.NO_ID) {
                try {
                    id = view.getResources().getResourceEntryName(view.getId());
                } catch (android.content.res.Resources.NotFoundException ignored) {
                    // Some rendered views have generated IDs.
                }
            }
            switch (id) {
                case "notif_tv_status_conn", "notif_layout_lock_unlock" -> { keyNotice = true; ready = true; }
                case "notif_tv_status_disconn", "notif_tv_status_no" -> { keyNotice = true; disconnected = true; }
                case "notif_tv_lock", "notif_tv_unlock" -> keyNotice = true;
                default -> { }
            }
            if (view instanceof TextView text) {
                observeText(text.getText());
                if (view.isEnabled() && view.hasOnClickListeners()) {
                    ControlDirection action = direction(text.getText());
                    if (action == null && id.equals("notif_tv_lock")) action = ControlDirection.LOCK;
                    if (action == null && id.equals("notif_tv_unlock")) action = ControlDirection.UNLOCK;
                    add(views, action, new Button(null, view));
                }
            }
            if (view instanceof ViewGroup group) {
                for (int i = 0; i < group.getChildCount(); i++) visit(group.getChildAt(i));
            }
        }

        Button choose(ControlDirection direction, Map<ControlDirection, List<Button>> actions) {
            List<Button> standard = actions.getOrDefault(direction, List.of());
            if (standard.size() == 1) return standard.get(0);
            List<Button> rendered = views.getOrDefault(direction, List.of());
            return rendered.size() == 1 ? rendered.get(0) : null;
        }
    }
}
