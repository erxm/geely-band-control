package com.otrong.carcontrol.phone;

import android.app.Notification;
import android.app.PendingIntent;
import android.bluetooth.BluetoothDevice;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Tracks current official key notifications only. All calls run on the main thread. */
final class OfficialKeyNotifications {
    private final BrandConfig brand;
    private final String packageName;
    private final Map<String, KeyNotice> notices = new LinkedHashMap<>();
    private final Set<String> officialPosts = new LinkedHashSet<>();

    OfficialKeyNotifications(BrandConfig brand) {
        this.brand = brand;
        packageName = brand.packageName;
    }

    record Revision(String key, long postedAt) {}

    record Button(PendingIntent intent, View view) {
        boolean send() throws PendingIntent.CanceledException {
            if (intent != null) {
                intent.send();
                return true;
            }
            return view.performClick();
        }
    }

    record KeyNotice(Button unlock, Button lock, boolean ready, String deviceAddress, long postedAt, Boolean lockState) {
        KeyNotice(Button unlock, Button lock, boolean ready, String deviceAddress, long postedAt) {
            this(unlock, lock, ready, deviceAddress, postedAt, null);
        }

        boolean identifies(String address, long now) {
            return ready && !deviceAddress.isEmpty() && deviceAddress.equalsIgnoreCase(address)
                    && postedAt > 0 && now >= postedAt && now - postedAt <= 30_000L;
        }

        Button button(ControlDirection direction) {
            if (!ready || unlock != null && lock != null && unlock.intent() != null
                    && unlock.intent().equals(lock.intent())) return null;
            return switch (direction) {
                case LOCK -> lock;
                case UNLOCK -> unlock;
                default -> null;
            };
        }
    }

    void clear() {
        notices.clear();
        officialPosts.clear();
    }

    void remove(String key) {
        notices.remove(key);
        officialPosts.remove(key);
    }

    @SuppressWarnings("deprecation")
    void update(Context context, StatusBarNotification posted) {
        if (!packageName.equals(posted.getPackageName())) return;
        remove(posted.getKey());
        if (!Process.myUserHandle().equals(posted.getUser())
                || Build.VERSION.SDK_INT >= 29 && !packageName.equals(posted.getOpPkg())) return;
        try {
            int uid = context.getPackageManager().getPackageUid(packageName, 0);
            if (posted.getUid() != uid) return;
            Notification notification = posted.getNotification();
            if (brand == BrandConfig.LYNKCO && (notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
            officialPosts.add(posted.getKey());
            NoticeFields fields = readFields(context, notification.extras, notification.bigContentView);
            if (!fields.recognized() || fields.views.isEmpty()) {
                NoticeFields compact = readFields(context, notification.extras, notification.contentView);
                if (compact.recognized()) {
                    if (!fields.recognized() || !compact.views.isEmpty() && compact.ready == fields.ready
                            && compact.disconnected == fields.disconnected) fields = compact;
                    else fields.disconnected |= compact.disconnected;
                }
            }
            if (!fields.recognized()) return;
            EnumMap<ControlDirection, List<Button>> actions = new EnumMap<>(ControlDirection.class);
            if (notification.actions != null) {
                for (Notification.Action action : notification.actions) {
                    if (action == null || action.actionIntent == null || action.actionIntent.getCreatorUid() != uid
                            || !packageName.equals(action.actionIntent.getCreatorPackage())) continue;
                    add(actions, direction(action.title), new Button(action.actionIntent, null));
                }
            }
            boolean ready = fields.ready && !fields.disconnected;
            // Some notifications carry only a status label. Only an explicit device identifies the peer.
            Object device = notification.extras == null ? null : notification.extras.getParcelable(BluetoothDevice.EXTRA_DEVICE);
            notices.put(posted.getKey(), new KeyNotice(fields.choose(ControlDirection.UNLOCK, actions),
                    fields.choose(ControlDirection.LOCK, actions), ready,
                    device instanceof BluetoothDevice peer ? peer.getAddress() : "",
                    posted.getPostTime(), fields.lockState));
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            // A missing, replaced or incompatible official app cannot supply a control.
        }
    }

    private NoticeFields readFields(Context context, Bundle extras, RemoteViews remote) {
        NoticeFields fields = new NoticeFields(brand == BrandConfig.LYNKCO);
        if (extras != null) {
            for (String key : List.of(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT,
                    Notification.EXTRA_BIG_TEXT, Notification.EXTRA_SUB_TEXT)) {
                fields.observeText(extras.getCharSequence(key));
            }
        }
        if (remote != null && packageName.equals(remote.getPackage())) {
            try {
                fields.visit(remote.apply(context, new FrameLayout(context)));
            } catch (RuntimeException incompatibleView) {
                // A posting can still expose standard actions and status text.
            }
        }
        return fields;
    }

    boolean ready() {
        KeyNotice notice = singleNotice();
        return notice != null && notice.ready();
    }

    boolean identifies(String address, long now) {
        KeyNotice notice = singleNotice();
        return notice != null && notice.identifies(address, now);
    }

    String status() {
        if (notices.isEmpty()) {
            String name = brand == BrandConfig.GALAXY ? "银河" : brand.name;
            return officialPosts.isEmpty() ? "未读到" + name + "通知" : "读到" + name + "通知，未识别钥匙状态";
        }
        if (notices.size() != 1) return "存在多条钥匙通知";
        return ready() ? "钥匙已就绪" : "钥匙通知未就绪";
    }

    Button button(ControlDirection direction) {
        KeyNotice notice = singleNotice();
        return notice == null ? null : notice.button(direction);
    }

    Revision readyRevision() {
        KeyNotice notice = singleNotice();
        if (notice == null || !notice.ready()) return null;
        return new Revision(notices.keySet().iterator().next(), notice.postedAt());
    }

    String readyDeviceAddress() {
        KeyNotice notice = singleNotice();
        return notice != null && notice.ready() ? notice.deviceAddress() : "";
    }

    long postedAt() {
        KeyNotice notice = singleNotice();
        return notice == null ? 0L : notice.postedAt();
    }

    Boolean explicitLockState() {
        KeyNotice notice = singleNotice();
        return notice == null ? null : notice.lockState();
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
            case "已连接", "已连接车辆", "车辆已连接", "蓝牙钥匙已连接", "手机钥匙已连接", "连接状态：已连接", "连接状态:已连接" -> true;
            default -> false;
        };
    }

    private static void add(Map<ControlDirection, List<Button>> slots, ControlDirection direction, Button button) {
        if (direction != null) slots.computeIfAbsent(direction, ignored -> new ArrayList<>()).add(button);
    }

    static boolean lynkKeyReadyText(String text) {
        return "手机钥匙已连接".equals(text) || "蓝牙钥匙已连接".equals(text);
    }

    private static final class NoticeFields {
        final boolean lynk;
        final EnumMap<ControlDirection, List<Button>> views = new EnumMap<>(ControlDirection.class);
        boolean keyNotice;
        boolean ready;
        boolean disconnected;
        Boolean lockState;

        NoticeFields(boolean lynk) { this.lynk = lynk; }

        boolean recognized() { return keyNotice && (ready || disconnected); }

        void observeText(CharSequence value) {
            if (value == null) return;
            String text = value.toString().replaceAll("\\s+", "");
            keyNotice |= text.contains("蓝牙钥匙") || text.contains("手机钥匙");
            ready |= lynk ? lynkKeyReadyText(text) : readyText(text);
            disconnected |= text.contains("未连接") || text.contains("已断开") || text.contains("连接中");
            Boolean parsedLock = parseLockState(text);
            if (parsedLock != null) lockState = parsedLock;
        }

        static Boolean parseLockState(String text) {
            if (text.contains("已上锁") || text.contains("已闭锁") || text.contains("已锁定") || "已锁".equals(text)) {
                return Boolean.TRUE;
            }
            if (text.contains("已解锁") || text.contains("未上锁")) {
                return Boolean.FALSE;
            }
            return null;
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
                case "notif_tv_status_conn" -> { keyNotice = true; ready = true; }
                case "notif_layout_lock_unlock" -> { keyNotice = true; ready |= !lynk; }
                case "notif_tv_status_disconn", "notif_tv_status_no" -> { keyNotice = true; disconnected = true; }
                case "notif_tv_lock", "notif_tv_unlock" -> keyNotice = true;
                default -> { }
            }
            if (view instanceof TextView text) {
                observeText(text.getText());
                if (view.isEnabled() && view.hasOnClickListeners()) {
                    ControlDirection direction = lynk && !"notif_tv_lock".equals(id) && !"notif_tv_unlock".equals(id)
                            ? null : viewDirection(id, text.getText());
                    add(views, direction, new Button(null, view));
                }
            }
            if (view instanceof ViewGroup group) {
                for (int i = 0; i < group.getChildCount(); i++) visit(group.getChildAt(i));
            }
        }

        Button choose(ControlDirection direction, Map<ControlDirection, List<Button>> actions) {
            List<Button> standard = actions.getOrDefault(direction, List.of());
            if (standard.size() == 1) return standard.get(0);
            if (lynk && !standard.isEmpty()) return null;
            List<Button> rendered = views.getOrDefault(direction, List.of());
            return rendered.size() == 1 ? rendered.get(0) : null;
        }
    }

    static ControlDirection viewDirection(String id, CharSequence label) {
        ControlDirection text = direction(label);
        ControlDirection resource = switch (id) {
            case "notif_tv_lock" -> ControlDirection.LOCK;
            case "notif_tv_unlock" -> ControlDirection.UNLOCK;
            default -> null;
        };
        if (text != null && resource != null && text != resource) return null;
        return text != null ? text : resource;
    }
}
