package com.otrong.carcontrol.phone;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.IBinder;

import java.util.function.Consumer;

/** Briefly creates the official app's advertised wake service. The official app owns its key session. */
final class LynkOfficialWake {
    private static final String ACTION = "com.geely.geometry.miuiservice.action";
    private static final long RESPONSE_TIMEOUT_MS = 5_000L;
    private static final long RELEASE_AFTER_RESPONSE_MS = 2_000L;

    enum State {
        IDLE(""), REQUESTED("已请求唤醒，等待领克 App 响应"), STARTED("领克钥匙服务已启动"),
        RESPONDED("领克钥匙服务已响应"),
        UNAVAILABLE("领克 App 未提供可用的唤醒入口"), BLOCKED("系统未允许本次唤醒"),
        TIMEOUT("领克钥匙服务暂未响应"), DISCONNECTED("领克钥匙服务连接已结束");

        final String label;
        State(String label) { this.label = label; }
    }

    private final Context app;
    private final Handler main;
    private final Consumer<State> onState;
    private Attempt pending;
    private State state = State.IDLE;

    LynkOfficialWake(Context context, Handler main, Consumer<State> onState) {
        this.app = context.getApplicationContext();
        this.main = main;
        this.onState = onState;
    }

    State state() { return state; }

    void request() {
        if (pending != null) return;
        String pkg = BrandConfig.LYNKCO.packageName;
        Intent intent = new Intent(ACTION).setPackage(pkg);
        try {
            ResolveInfo info = app.getPackageManager().resolveService(intent, 0);
            ServiceInfo service = info == null ? null : info.serviceInfo;
            if (service == null || !pkg.equals(service.packageName) || !service.exported || !service.enabled
                    || !service.applicationInfo.enabled || service.permission != null
                    && app.checkSelfPermission(service.permission) != PackageManager.PERMISSION_GRANTED) {
                updateState(State.UNAVAILABLE);
                return;
            }
            intent.setComponent(new ComponentName(pkg, service.name));
            Attempt attempt = new Attempt();
            pending = attempt;
            updateState(State.REQUESTED);
            if (app.bindService(intent, attempt, Context.BIND_AUTO_CREATE)) main.postDelayed(attempt, RESPONSE_TIMEOUT_MS);
            else finish(attempt, State.BLOCKED);
        } catch (IllegalArgumentException | IllegalStateException | SecurityException denied) {
            finish(pending, State.BLOCKED);
        }
    }

    void cancel() { finish(pending, State.IDLE); }

    private void finish(Attempt attempt, State result) {
        if (attempt != pending) return;
        pending = null;
        updateState(result);
        if (attempt == null) return;
        main.removeCallbacks(attempt);
        try {
            app.unbindService(attempt);
        } catch (IllegalArgumentException | SecurityException alreadyReleased) {
            // The system can reject a bind before registering its connection.
        }
    }

    private void updateState(State next) {
        if (state == next) return;
        state = next;
        onState.accept(next);
    }

    private final class Attempt implements ServiceConnection, Runnable {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) { responded(State.RESPONDED); }
        @Override public void onNullBinding(ComponentName name) { responded(State.STARTED); }
        @Override public void onServiceDisconnected(ComponentName name) { finish(this, State.DISCONNECTED); }
        @Override public void onBindingDied(ComponentName name) { finish(this, State.DISCONNECTED); }

        private void responded(State result) {
            if (pending != this) return;
            updateState(result);
            main.removeCallbacks(this);
            main.postDelayed(this, RELEASE_AFTER_RESPONSE_MS);
        }

        @Override public void run() { finish(this, state == State.REQUESTED ? State.TIMEOUT : state); }
    }
}
