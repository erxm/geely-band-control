package com.otrong.carcontrol.phone;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.content.pm.PackageManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.Objects;
import java.util.Set;

/** Owns the reviewed vehicle and the explicitly started monitoring session. */
final class LynkKeyAutomation {
    private static final String ADDRESS = "lynkKeyAddress";
    private static final String UNLOCK = "lynkKeyAutoUnlock";
    private static final String LOCK = "lynkKeyAutoLock";
    // Reuse the 0.5.29 top-card review so an upgrade does not require another widget binding.
    private static final String WIDGET_ID = "lynkKeyWidgetId";
    private static final String WIDGET_SIGNATURE = "lynkKeyWidgetSignature";
    private static final String CONFIRMED_ADDRESSES = "lynkKeyConfirmedAddresses";
    private static final String REVIEWED_NAME = "lynkReviewedPeerName";
    private static final String REVIEWED_HISTORY = "lynkOwnerReviewedAddressesV2";
    static final String RUN_ID = "lynkKeyRunId";

    record Run(long id, String address, boolean unlock, boolean lock) {
        boolean enabled(ControlDirection direction) {
            return direction == ControlDirection.UNLOCK ? unlock : direction == ControlDirection.LOCK && lock;
        }
    }

    record ReviewedWidget(int id, String signature) {}

    enum CardState {
        READY(""), UNAUTHORIZED("请在首页绑定顶部领克小组件并开启车控授权"),
        LOADING("等待顶部小组件加载车辆信息"), NEEDS_REVIEW("请核对本车与首页顶部小组件");
        final String hint;
        CardState(String hint) { this.hint = hint; }

        static CardState compare(ReviewedWidget top, int savedId, String savedSignature) {
            if (top.id() != savedId) return NEEDS_REVIEW;
            if (top.signature().isEmpty()) return LOADING;
            return top.signature().equals(savedSignature) ? READY : NEEDS_REVIEW;
        }
    }

    private final GarageApp app;
    private final SharedPreferences prefs;
    private final LynkKeyLink link = new LynkKeyLink();
    private final BleCarTransport transport = new BleCarTransport();
    private GalaxyUnlockProfiles unlockProfiles;
    private Run run;
    private long nextId;
    private String status = "";

    LynkKeyAutomation(GarageApp app, SharedPreferences prefs) {
        this.app = app;
        this.prefs = prefs;
    }

    boolean supported() { return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && GalaxyKeyScan.supported(app); }
    Run run() { return run; }
    String address() { return prefs.getString(ADDRESS, ""); }
    boolean unlock() { return prefs.getBoolean(UNLOCK, false); }
    boolean lock() { return prefs.getBoolean(LOCK, false); }
    String status() { return status; }

    private GalaxyKeyAddresses reviewedAddresses() {
        String history = prefs.getString(REVIEWED_HISTORY, "");
        if (!history.isEmpty()) return new GalaxyKeyAddresses("", history);
        String active = address();
        boolean reviewed = LynkKeyLink.hasReviewedAddress(active, prefs.getStringSet(CONFIRMED_ADDRESSES, Set.of()));
        return new GalaxyKeyAddresses(reviewed ? active : "", "");
    }

    boolean addressReviewed() { return !reviewedAddresses().encode().isEmpty(); }
    boolean verifiedAddress(String address) { return reviewedAddresses().contains(address); }
    private String savedName() { return prefs.getString(REVIEWED_NAME, ""); }

    CarKeyConnections.Candidate candidate(CarKeyConnections snapshot) {
        return snapshot.candidate(GalaxyKeyPeer.Names.LYNK);
    }

    CarKeyConnections.Candidate candidateForReview(CarKeyConnections snapshot) {
        var result = candidate(snapshot);
        String active = address();
        if (result.state() == CarKeyConnections.State.NO_RECOGNIZED_VEHICLE && verifiedAddress(active)
                && snapshot.includes(active) && BleCarTransport.bondedLe(app, active)) {
            for (var peer : snapshot.peers()) {
                if (active.equals(peer.address())) return new CarKeyConnections.Candidate(CarKeyConnections.State.READY, peer);
            }
        }
        return result;
    }

    LynkKeyLink.Match checkAddress(CarKeyConnections snapshot, long now) {
        if (!addressReviewed() || !matchesWidget()) {
            link.clear();
            return LynkKeyLink.Match.OFFLINE;
        }
        String active = address();
        var reviewed = reviewedAddresses();
        var match = link.observe(snapshot, new GalaxyKeyPeer(active, savedName(), true), reviewed,
                () -> transport.isConnected(app, active), now);
        var peer = candidate(snapshot).peer();
        if (match == LynkKeyLink.Match.RESTORED && peer != null) {
            prefs.edit().putString(REVIEWED_HISTORY, reviewed.encode()).putString(ADDRESS, peer.address()).apply();
            link.clear();
            if (run != null) run = new Run(++nextId, peer.address(), run.unlock(), run.lock());
            status = reviewed.contains(peer.address()) ? "已恢复核对过的车机连接" : "已恢复同名车机测距";
            verifyCurrentOfficialPeer();
        } else if (match == LynkKeyLink.Match.BOUND && savedName().isEmpty() && reviewed.contains(active)
                && peer != null && active.equals(peer.address())) {
            prefs.edit().putString(REVIEWED_NAME, peer.name()).apply();
        }
        return match;
    }

    void verifyCurrentOfficialPeer() {
        String active = address();
        if ((!app.phoneVisible() && run == null) || active.isEmpty() || !addressReviewed() || verifiedAddress(active)
                || !matchesWidget() || !MiHomeNotificationListener.identifiesCurrentLynkPeer(active)) return;
        // A connected notice with no device, another address or a conflicting live car cannot vouch for a rotation.
        if (!LynkKeyLink.officialPeerMatches(CarKeyConnections.read(app), active, savedName())) return;
        var history = new GalaxyKeyAddresses(active, reviewedAddresses().encode());
        prefs.edit().putString(REVIEWED_HISTORY, history.encode()).apply();
        status = "领克钥匙已核对新的本车地址";
        app.changed();
    }

    void clearObservation() { link.clear(); }

    boolean nameConflicts(GalaxyKeyPeer peer) {
        return GalaxyKeyPeer.Names.LYNK.conflicts(savedName(), peer.name());
    }

    String diagnostic() {
        var snapshot = CarKeyConnections.read(app);
        int count = GalaxyKeyPeer.Names.LYNK.candidates(snapshot.peers()).size();
        long le = snapshot.peers().stream().filter(GalaxyKeyPeer::lowEnergy).map(GalaxyKeyPeer::address).distinct().count();
        long named = snapshot.peers().stream().filter(peer -> peer.lowEnergy() && !peer.name().isEmpty())
                .map(GalaxyKeyPeer::address).distinct().count();
        return "领克钥匙连接: " + candidate(snapshot).state().name() + " | 低功耗连接: " + le
                + " | 可读名称: " + named + " | 名称匹配: " + count
                + " | 绑定地址在线: " + snapshot.includes(address()) + " | 本车地址已核对: " + verifiedAddress(address())
                + " | 已启动监测: " + (run != null) + "\n";
    }

    boolean connectedForControl(Run selected) {
        return current(selected) && matchesWidget() && LynkKeyLink.canControl(CarKeyConnections.read(app),
                selected.address(), savedName(), reviewedAddresses());
    }

    GalaxyUnlockProfiles unlockProfiles() {
        if (unlockProfiles == null) {
            unlockProfiles = new GalaxyUnlockProfiles(app.getSharedPreferences("lynkUnlockProfiles", Context.MODE_PRIVATE));
        }
        return unlockProfiles;
    }

    ReviewedWidget topCard() {
        if (app.brand != BrandConfig.LYNKCO || !app.isArmed()) return null;
        var card = app.widgets.primary();
        String signature = app.widgets.keyCardSignature(app.widgets.providerIdentity());
        return card == null || signature.isEmpty() ? null : new ReviewedWidget(card.id, signature);
    }

    CardState cardState() {
        if (app.brand != BrandConfig.LYNKCO || !app.isArmed()) return CardState.UNAUTHORIZED;
        var card = app.widgets.primary();
        if (card == null) return CardState.UNAUTHORIZED;
        var top = new ReviewedWidget(card.id, app.widgets.keyCardSignature(app.widgets.providerIdentity()));
        return CardState.compare(top, prefs.getInt(WIDGET_ID, -1), prefs.getString(WIDGET_SIGNATURE, ""));
    }

    boolean matchesWidget() { return cardState() == CardState.READY; }

    void revokeWidget() {
        link.clear();
        prefs.edit().remove(WIDGET_ID).remove(WIDGET_SIGNATURE).apply();
        stop("顶部小组件或授权已变化，请重新核对本车");
    }

    boolean bind(String previous, GalaxyKeyPeer peer, ReviewedWidget reviewed, boolean keepSettings) {
        if (app.brand != BrandConfig.LYNKCO || run != null || !app.phoneVisible() || reviewed == null
                || !previous.equals(address()) || !Objects.equals(reviewed, topCard())) return false;
        var snapshot = CarKeyConnections.read(app);
        if (!peer.equals(candidateForReview(snapshot).peer())) return false;
        if (keepSettings && (!matchesWidget() || nameConflicts(peer) || !previous.equals(peer.address())
                && (snapshot.includes(previous) || transport.isConnected(app, previous)))) return false;
        var history = new GalaxyKeyAddresses(peer.address(), keepSettings ? reviewedAddresses().encode() : "");
        var editor = prefs.edit().putString(ADDRESS, peer.address()).putString(REVIEWED_NAME, peer.name())
                .putString(REVIEWED_HISTORY, history.encode()).putStringSet(CONFIRMED_ADDRESSES, Set.of(peer.address()))
                .putInt(WIDGET_ID, reviewed.id()).putString(WIDGET_SIGNATURE, reviewed.signature());
        if (!keepSettings) editor.remove(UNLOCK).remove(LOCK);
        editor.apply();
        link.clear();
        status = "已核对本车和顶部小组件";
        app.changed();
        return true;
    }

    void configure(boolean unlock, boolean lock) {
        if (run != null || address().isEmpty()) return;
        prefs.edit().putBoolean(UNLOCK, unlock).putBoolean(LOCK, lock).apply();
        app.changed();
    }

    String start() {
        if (!supported() || !app.phoneVisible() || app.brand != BrandConfig.LYNKCO) return "请在领克蓝牙钥匙页开启监测";
        if (!BluetoothAdapter.checkBluetoothAddress(address()) || !addressReviewed()) return "请先完成本车识别";
        if (!unlock() && !lock()) return "请先开启至少一项自动动作";
        CardState card = cardState();
        if (card != CardState.READY) return card.hint;
        if (app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            return "请授予附近设备权限后启动监测";
        }
        if (run != null) return "";
        link.clear();
        Run selected = new Run(++nextId, address(), unlock(), lock());
        run = selected;
        status = "正在启动息屏监测";
        try {
            app.startForegroundService(new Intent(app, LynkKeyService.class).putExtra(RUN_ID, selected.id()));
            app.updateWidgetListening();
            app.changed();
            return "";
        } catch (IllegalStateException | SecurityException unavailable) {
            finished(selected, "系统未能启动领克钥匙监测");
            return status;
        }
    }

    void stop() { stop("领克钥匙监测已停止"); }

    private void stop(String reason) {
        if (run == null) return;
        finished(run, reason);
        app.stopService(new Intent(app, LynkKeyService.class));
    }

    boolean current(Run selected) { return selected != null && selected == run && app.brand == BrandConfig.LYNKCO; }

    void report(Run selected, String message) {
        if (!current(selected) || status.equals(message)) return;
        status = message;
        app.changed();
    }

    void finished(Run selected, String message) {
        if (selected == null || run != selected) return;
        run = null;
        link.clear();
        status = message;
        app.updateWidgetListening();
        app.changed();
    }
}
