package com.otrong.carcontrol.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.util.Log;

import java.util.LinkedHashMap;
import java.util.Map;

/** The phone core is the only caller allowed to dispatch a resolved control. */
final class ActionRouter {
    private static final String TAG = "GarageApp";
    private static final int CONFIRM_NOTICE = 2;
    private static final String CONFIRM_CHANNEL = "galaxy_confirmation";
    private static final String UNMAPPED = "请在手机核对银河小组件配置";
    private static final String DISPATCHED = "已发送命令";
    private static final long CONTROL_WAIT_MS = 5_000;

    enum ControlPause {
        NONE("", ""),
        DISPATCH("blocked", "正在同步银河车况"),
        PHONE_CONFIRM("phone_confirm", "请在手机确认银河操作"),
        WIDGET_UPDATE("blocked", "已处理，等待银河更新");

        final String status;
        final String message;

        ControlPause(String status, String message) {
            this.status = status;
            this.message = message;
        }
    }

    enum VoiceRoute { REJECTED, TEST, CONFIRMATION_PAGE, LEGACY_MI_HOME_CONTROL }
    private enum LegacyEntry { MI_HOME, WEAR }

    private record AuthorizedTarget(LegacyEntry entry, WearTransport.Session session, CarAction action,
                                    BrandAdapter.Target target, LynkConfirmation expected) {}
    private record Dispatch(int cardId, CarAction action, String slot, String targetKey,
                            LegacyLynkConfirmation.Attempt lynkAttempt) {}
    private record DispatchResult(String state, String note) {}
    private record RequestKey(ModuleRegistry.Wear transport, String device, String id) {}
    private record Receipt(BandMessage request, String state, String note) {}

    private final GarageApp app;
    private final Handler main;
    final ConfirmationCoordinator confirmations;
    private final LegacyLynkConfirmation legacyLynk;
    private final Map<RequestKey, Receipt> receipts = new LinkedHashMap<>();
    private final Runnable controlTimeout = this::finishControlObservation;
    private Dispatch dispatch;
    private boolean confirmationVisible;
    private int handledConfirmation = AppWidgetManager.INVALID_APPWIDGET_ID;

    ActionRouter(GarageApp app, SharedPreferences prefs, Handler main) {
        this.app = app;
        this.main = main;
        confirmations = new ConfirmationCoordinator(app, prefs, main);
        legacyLynk = new LegacyLynkConfirmation(app);
    }

    void revoke() {
        confirmations.clearWearable();
        confirmations.clearMiHome();
        confirmations.clearOppoPage();
        legacyLynk.revoke();
    }

    void onMiHomeDisabled() {
        confirmations.clearMiHome();
        legacyLynk.revoke();
    }

    void onBrandChanged() {
        main.removeCallbacks(controlTimeout);
        dispatch = null;
        receipts.clear();
        handledConfirmation = AppWidgetManager.INVALID_APPWIDGET_ID;
        updateConfirmationNotice();
    }

    void onWidgetChange(int id) {
        if (app.brand == BrandConfig.LYNKCO) confirmations.clearWearable();
        ConfirmationCoordinator.VoiceConfirmation pending = confirmations.currentMiHome();
        if (pending != null && !voiceTargetMatches(pending, control(pending.action()))) {
            confirmations.clearMiHome();
            app.appendEvent("米家语音确认已取消", "车控按钮已变化", true);
        }
        if (handledConfirmation == id && !app.widgets.hasOfficialConfirmation(id)) {
            handledConfirmation = AppWidgetManager.INVALID_APPWIDGET_ID;
        }
        if (dispatch != null && dispatch.cardId() == id) {
            BrandAdapter.Control updated = control(dispatch.action());
            if (app.widgets.hasOfficialConfirmation(id) || targetChanged(updated, dispatch)) {
                finishControlObservation();
            }
        }
        updateConfirmationNotice();
    }

    static VoiceRoute classifyVoice(VoiceAdapter.Proposal proposal, BrandConfig brand) {
        if (proposal.source() == null || !brand.namespace.equals(proposal.namespace())) return VoiceRoute.REJECTED;
        boolean hasControl = proposal.action() != null || proposal.toggle() != null || proposal.direction() != null;
        if (proposal.kind() == VoiceAdapter.Kind.TEST && !hasControl) return VoiceRoute.TEST;
        if (proposal.source() == ModuleRegistry.Voice.OPPO) {
            return proposal.kind() == VoiceAdapter.Kind.OPEN_CONFIRMATION && !hasControl
                    ? VoiceRoute.CONFIRMATION_PAGE : VoiceRoute.REJECTED;
        }
        return proposal.source() == ModuleRegistry.Voice.MI_HOME && proposal.kind() == VoiceAdapter.Kind.CONTROL && hasControl
                ? VoiceRoute.LEGACY_MI_HOME_CONTROL : VoiceRoute.REJECTED;
    }

    void onVoiceProposal(VoiceIngress.Accepted accepted) {
        VoiceAdapter.Proposal proposal = accepted.proposal();
        if (!app.voiceEnabled(proposal.source())) return;
        VoiceRoute route = classifyVoice(proposal, app.activeBrand().config());
        if (route == VoiceRoute.REJECTED) return;
        boolean miHome = proposal.source() == ModuleRegistry.Voice.MI_HOME;
        String source = miHome ? "米家" : "小布";
        Log.i(TAG, "event=voice_notification_received id=" + accepted.id() + " source=" + proposal.source()
                + " kind=" + proposal.kind() + " field=" + proposal.matchedField());
        app.appendEvent(source + "通知已接收", "已匹配「" + proposal.label() + "」 · " + proposal.matchedField(), false);
        switch (route) {
            case TEST -> app.recordVoiceTest(proposal.source(), proposal.matchedField());
            case CONFIRMATION_PAGE -> {
                confirmations.requestOppoPage(accepted.id(), proposal.postedAt());
                app.changed();
            }
            case LEGACY_MI_HOME_CONTROL -> routeMiHome(accepted.id(), proposal);
            case REJECTED -> { }
        }
    }

    private void routeMiHome(String id, VoiceAdapter.Proposal proposal) {
        LynkConfirmation toggle = proposal.toggle();
        CarAction action;
        BrandAdapter.Control control;
        if (toggle != null) {
            String function = toggle.label.substring("切换".length());
            Map.Entry<CarAction, BrandAdapter.Control> selected = null;
            for (var entry : app.activeBrand().resolve().entrySet()) {
                BrandAdapter.Target target = entry.getValue().target();
                if (target == null || !matchesLynkToggle(target, toggle)) continue;
                if (selected != null) {
                    app.setResult("语音" + toggle.label + " · 官方卡片有多个" + function + "按钮，请在穿戴端选择");
                    return;
                }
                selected = entry;
            }
            if (selected == null) {
                String notice = liveControlNotice(controlPause(), false);
                app.setResult("语音" + toggle.label + " · " + (notice.isEmpty() ? "未识别到可用的领克" + function + "按钮" : notice));
                return;
            }
            action = selected.getKey();
            control = selected.getValue();
        } else {
            action = proposal.action();
            control = control(action);
        }
        String blocked = voiceBlockedReason(control);
        if (blocked.isEmpty()) {
            if (toggle != null && !app.widgets.hasValidReading(control.target().cardId())) {
                blocked = "当前卡片状态不可读，请先刷新领克车况";
            } else if (toggle == null) {
                blocked = proposal.directionBlock(control.target().direction());
            }
        }
        if (confirmations.currentMiHome() != null && confirmations.pendingMiHome() == null) confirmations.clearMiHome();
        DispatchResult result;
        if (!blocked.isEmpty()) {
            result = new DispatchResult("blocked", blocked);
        } else if (confirmations.pendingMiHome() != null) {
            result = new DispatchResult("blocked", "已有语音指令等待手机确认");
        } else if (confirmations.confirmationSettings(action, control.target()).voice()) {
            confirmations.requestMiHome(id, action, control.target(), proposal.label(), toggle);
            result = new DispatchResult("confirm", "请在手机确认米家语音操作");
        } else {
            result = dispatchControl(new AuthorizedTarget(LegacyEntry.MI_HOME, null, action, control.target(), toggle));
        }
        Log.i(TAG, "event=dispatch_result id=" + id + " type=voice action=" + action.id
                + " result=" + result.state());
        app.setResult("语音" + proposal.label() + " · " + result.note());
    }

    boolean hasVoiceCommand(CarAction action, BrandAdapter.Target target) {
        for (MiHomeVoice.Command command : MiHomeVoice.commands(app.brand.namespace)) {
            if (command == MiHomeVoice.Command.TEST) continue;
            LynkConfirmation toggle = MiHomeVoice.toggle(command);
            if (toggle == null ? action == MiHomeVoice.action(app.brand.namespace, command) : matchesLynkToggle(target, toggle)) {
                return true;
            }
        }
        return false;
    }

    private static boolean voiceTargetMatches(ConfirmationCoordinator.VoiceConfirmation pending, BrandAdapter.Control control) {
        return control != null && control.target() != null && pending.targetKey().equals(control.target().key());
    }

    void respondToVoiceConfirmation(ConfirmationCoordinator.VoiceConfirmation pending, boolean accept) {
        if (!pending.equals(confirmations.pendingMiHome())) {
            app.setResult("米家语音确认已失效，请重新触发");
            return;
        }
        confirmations.clearMiHome();
        if (!accept) {
            app.setResult("已取消米家语音操作");
            return;
        }
        BrandAdapter.Control control = control(pending.action());
        String blocked = voiceBlockedReason(control);
        if (!app.voiceEnabled() || pending.brand() != app.brand.brand || !voiceTargetMatches(pending, control)) blocked = "车控授权或按钮已变化";
        else if (pending.toggle() != null && !app.widgets.hasValidReading(control.target().cardId())) {
            blocked = "当前卡片状态不可读，请先刷新领克车况";
        }
        DispatchResult result = blocked.isEmpty()
                ? dispatchControl(new AuthorizedTarget(LegacyEntry.MI_HOME, null, pending.action(), control.target(), pending.toggle()))
                : new DispatchResult("blocked", blocked);
        Log.i(TAG, "event=dispatch_result id=" + pending.id() + " type=voice_confirmation action="
                + pending.action().id + " result=" + result.state());
        app.setResult("语音" + pending.title() + " · " + result.note());
    }

    private static boolean matchesLynkToggle(BrandAdapter.Target target, LynkConfirmation toggle) {
        return switch (toggle) {
            case WINDOW_TOGGLE -> target.isLynkWindow();
            case LOCK_TOGGLE -> target.isLynkLock();
            case TRUNK_TOGGLE -> target.isLynkTrunk();
            default -> false;
        };
    }

    private static boolean legacyWear(WearTransport.Session session) {
        return session.transport() == ModuleRegistry.Wear.VELA || session.transport() == ModuleRegistry.Wear.SPP;
    }

    void prepare(WearTransport.Session session, BandMessage request) {
        if (!legacyWear(session) || !app.link.isCurrent(session)) return;
        if (request.brand().isEmpty() && app.brand.recognizedIconsOnly()) {
            app.reply(session, request, "blocked", "请更新穿戴端后使用" + app.brand.name + "车控");
            return;
        }
        if (!request.brand().isEmpty() && !app.brand.brand.name().equals(request.brand())) {
            app.reply(session, request, "blocked", "车辆品牌已切换，请核对车况后重新选择");
            return;
        }
        if (replyIfControlPending(session, request)) return;
        BrandAdapter.Control control = control(request.action());
        String blocked = wearBlockedReason(control);
        if (!blocked.isEmpty()) {
            if (request.action() == CarAction.LOCK) {
                app.appendEvent("车锁准备被拦截", blocked + " · 车辆状态「" + app.widgets.read().motion() + "」", true);
            }
            app.reply(session, request, "blocked", blocked);
            return;
        }
        BrandAdapter.Target target = control.target();
        if (app.brand != BrandConfig.LYNKCO && request.direction() == null && target.direction() == ControlDirection.CLOSE) {
            app.reply(session, request, "blocked", "请更新手环端后使用「" + target.title() + "」");
            return;
        }
        if (request.direction() != null && request.direction() != target.direction()) {
            app.reply(session, request, "blocked", "按钮状态已变化，请重新选择");
            return;
        }
        String token = confirmations.prepare(session, request.action(), target);
        LynkConfirmation known = lynkConfirmation(target);
        String title = known == null ? target.title() : "领克 · " + known.label;
        boolean confirmationRequired = confirmations.confirmationSettings(request.action(), target).wearable();
        app.send(session, request.id(), () -> BandMessage.reply(request.id(), "confirm", title)
                .put("token", token).put("action", request.action().id)
                .put("confirmationRequired", confirmationRequired));
    }

    void execute(WearTransport.Session session, BandMessage request) {
        if (!legacyWear(session) || !app.link.isCurrent(session)) return;
        Receipt previous = receipts.get(receiptKey(session, request));
        if (previous != null) {
            if (previous.request().equals(request)) {
                Log.i(TAG, "event=receipt_replayed" + requestFields(request) + " result=" + previous.state());
                app.reply(session, request, previous.state(), previous.note());
            } else {
                dispatchReply(session, request, "blocked", "请求已失效，请重新选择");
            }
            return;
        }
        if (replyIfControlPending(session, request)) return;
        BrandAdapter.Control control = control(request.action());
        String blocked = wearBlockedReason(control);
        BrandAdapter.Target target = blocked.isEmpty() ? control.target() : null;
        String key = target == null ? "" : target.key();
        boolean confirmed = confirmations.consume(session, request.action(), request.token(), key);
        if (!blocked.isEmpty()) {
            dispatchReply(session, request, "blocked", blocked);
            return;
        }
        if (!confirmed) {
            dispatchReply(session, request, "blocked", "确认已失效或按钮已变化，请重新选择");
            return;
        }
        LynkConfirmation expected = lynkConfirmation(target);
        DispatchResult result = dispatchControl(new AuthorizedTarget(LegacyEntry.WEAR, session, request.action(),
                target, expected));
        String note = result.note();
        if ("dispatched".equals(result.state())) {
            String command = target.title();
            if (target.brand() == BrandConfig.Brand.LYNKCO) {
                String label = expected == null ? target.lynkShortLabel() : expected.label;
                if (!label.isEmpty()) command = label;
            }
            note = "已发送「" + command + "」";
        }
        receipt(session, request, result.state(), note);
    }

    private DispatchResult dispatchControl(AuthorizedTarget authorized) {
        boolean fromVoice = authorized.entry() == LegacyEntry.MI_HOME;
        boolean sourceReady = fromVoice ? app.miHomeReady() : app.hasService() && app.link.isCurrent(authorized.session());
        BrandAdapter.Target target = authorized.target();
        CarAction action = authorized.action();
        if (!sourceReady || !app.isArmed() || target.brand() != app.brand.brand) {
            return new DispatchResult("blocked", "车控授权或连接已变化");
        }
        if (action == CarAction.LOCK) {
            app.appendEvent("准备" + target.title(), "车辆状态「" + app.widgets.read().motion()
                    + "」 · 锁态「" + target.lockState() + "」", false);
        }
        LegacyLynkConfirmation.Attempt attempt = app.brand == BrandConfig.LYNKCO
                ? legacyLynk.prepare(target, authorized.expected(), fromVoice, authorized.session()) : null;
        try {
            if (!app.widgets.clickAuthorizedControl(action, target)) {
                return new DispatchResult("blocked", "官方按钮当前不可点击");
            }
        } catch (RuntimeException unavailable) {
            return new DispatchResult("unknown", "转交结果未知，请到" + app.brand.appName + " App 查看");
        }
        dispatch = new Dispatch(target.cardId(), action, target.slot(), target.key(), attempt);
        confirmations.clearWearable();
        confirmations.clearMiHome();
        main.postDelayed(controlTimeout, CONTROL_WAIT_MS);
        return new DispatchResult("dispatched", DISPATCHED);
    }

    private LynkConfirmation lynkConfirmation(BrandAdapter.Target target) {
        if (app.brand != BrandConfig.LYNKCO || !app.widgets.hasValidReading(target.cardId())) return null;
        LynkConfirmation marked = LynkConfirmation.forMark(target.lockState(), target.direction());
        if (marked == null) {
            if (target.isLynkWindow()) return LynkConfirmation.WINDOW_TOGGLE;
            if (target.isLynkLock()) return LynkConfirmation.LOCK_TOGGLE;
            if (target.isLynkTrunk()) return LynkConfirmation.TRUNK_TOGGLE;
        }
        return marked;
    }

    private boolean replyIfControlPending(WearTransport.Session session, BandMessage request) {
        ControlPause pause = controlPause();
        if (pause == ControlPause.NONE) return false;
        String note = pause.message.replace("银河", app.brand.name);
        if ("execute".equals(request.type())) dispatchReply(session, request, pause.status, note);
        else app.reply(session, request, pause.status, note);
        return true;
    }

    void finishControlObservation() {
        if (dispatch == null) return;
        Dispatch finished = dispatch;
        dispatch = null;
        main.removeCallbacks(controlTimeout);
        if (app.widgets.hasOfficialConfirmation(finished.cardId())) {
            if (app.brand == BrandConfig.LYNKCO) {
                String fallback = legacyLynk.submit(finished.cardId(), handledConfirmation, finished.lynkAttempt());
                if (fallback.isEmpty()) {
                    handledConfirmation = finished.cardId();
                    updateConfirmationNotice();
                    app.setResult("已提交领克官方确认，等待车况回传");
                    return;
                }
                app.appendEvent("领克仍需手机确认", fallback, true);
            }
            app.setResult(ControlPause.PHONE_CONFIRM.message.replace("银河", app.brand.name));
        } else {
            app.changed();
        }
    }

    private static RequestKey receiptKey(WearTransport.Session session, BandMessage request) {
        return new RequestKey(session.transport(), session.node(), request.id());
    }

    private static boolean targetChanged(BrandAdapter.Control updated, Dispatch dispatched) {
        if (updated == null || !updated.ready()) return false;
        BrandAdapter.Target target = updated.target();
        return target.cardId() == dispatched.cardId() && target.slot().equals(dispatched.slot())
                && !target.key().equals(dispatched.targetKey());
    }

    private void receipt(WearTransport.Session session, BandMessage request, String state, String note) {
        receipts.put(receiptKey(session, request), new Receipt(request, state, note));
        if (receipts.size() > 24) receipts.remove(receipts.keySet().iterator().next());
        app.setResult(note);
        dispatchReply(session, request, state, note);
    }

    private void dispatchReply(WearTransport.Session session, BandMessage request, String state, String note) {
        String result = "phone_confirm".equals(state) ? "blocked" : state;
        Log.i(TAG, "event=dispatch_result" + requestFields(request) + " result=" + result);
        app.reply(session, request, state, note);
    }

    static String requestFields(BandMessage request) {
        String action = request.action() == null ? "-" : request.action().id;
        return " id=" + request.id() + " type=" + request.type() + " action=" + action;
    }

    void respondOnPhone(GalaxyWidgets.Card card, WidgetTree.OfficialConfirmation shown, long revision, boolean accept) {
        WidgetTree.OfficialConfirmation current = app.widgets.officialConfirmation(card);
        if (current == null || app.widgets.revision(card) != revision || !current.equals(shown)) {
            app.setResult("官方确认已变化，请重新打开卡片核对");
            return;
        }
        if (handledConfirmation == card.id) {
            app.setResult("这次官方确认已处理");
            return;
        }
        try {
            boolean clicked = (accept ? current.accept() : current.cancel()).performClick();
            if (clicked) handledConfirmation = card.id;
            updateConfirmationNotice();
            app.setResult(clicked ? "已点击" + app.brand.name + "的" + (accept ? "确认" : "取消") : "官方确认按钮当前不可点击");
        } catch (RuntimeException unavailable) {
            app.setResult("操作结果未知，请打开" + app.brand.appName + " App 查看");
        }
    }

    private void updateConfirmationNotice() {
        boolean visible = controlPause() == ControlPause.PHONE_CONFIRM;
        if (visible == confirmationVisible) return;
        confirmationVisible = visible;
        NotificationManager manager = app.getSystemService(NotificationManager.class);
        if (!visible) {
            manager.cancel(CONFIRM_NOTICE);
            return;
        }
        if (!manager.areNotificationsEnabled()) return;
        manager.createNotificationChannel(new NotificationChannel(CONFIRM_CHANNEL, "车控官方确认",
                NotificationManager.IMPORTANCE_DEFAULT));
        Intent open = new Intent(app, MainActivity.class).setAction(MainActivity.SHOW_CONFIRMATION)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openNotification = PendingIntent.getActivity(app, CONFIRM_NOTICE, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        manager.notify(CONFIRM_NOTICE, new Notification.Builder(app, CONFIRM_CHANNEL)
                .setSmallIcon(R.drawable.ic_garage)
                .setContentTitle(app.getString(R.string.app_name))
                .setContentText(ControlPause.PHONE_CONFIRM.message.replace("银河", app.brand.name))
                .setContentIntent(openNotification)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .build());
    }

    GalaxyWidgets.Card phoneConfirmationCard() {
        return app.widgets == null ? null : app.widgets.confirmationCard(handledConfirmation);
    }

    ControlPause controlPause() {
        GalaxyWidgets.Card card = app.widgets == null ? null : app.widgets.primary();
        if (card != null && app.widgets.hasOfficialConfirmation(card.id)) {
            return card.id == handledConfirmation ? ControlPause.WIDGET_UPDATE : ControlPause.PHONE_CONFIRM;
        }
        return dispatch == null ? ControlPause.NONE : ControlPause.DISPATCH;
    }

    String liveControlNotice(ControlPause pause, boolean requireWearService) {
        return ControlPolicy.liveControlNotice(
                pause == ControlPause.NONE ? "" : pause.message.replace("银河", app.brand.name),
                requireWearService,
                app.hasService(),
                app.isArmed());
    }

    private BrandAdapter.Control control(CarAction action) {
        return app.activeBrand().resolve().get(action);
    }

    private String wearBlockedReason(BrandAdapter.Control control) {
        if (control == null) return UNMAPPED.replace("银河", app.brand.name);
        String notice = liveControlNotice(controlPause(), true);
        return notice.isEmpty() ? control.blockedReason() : notice;
    }

    private String voiceBlockedReason(BrandAdapter.Control control) {
        if (control == null) return UNMAPPED.replace("银河", app.brand.name);
        String notice = liveControlNotice(controlPause(), false);
        return notice.isEmpty() ? control.blockedReason() : notice;
    }

    void refresh(GalaxyWidgets.RefreshResult result) {
        if (app.widgets == null) {
            result.accept("blocked", "请先选择车辆品牌");
            return;
        }
        if (dispatch != null) {
            result.accept("cached", ControlPause.DISPATCH.message);
            return;
        }
        app.widgets.refresh(result);
    }
}
