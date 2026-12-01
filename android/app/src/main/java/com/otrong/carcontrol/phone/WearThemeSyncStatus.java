package com.otrong.carcontrol.phone;

import com.otrong.carcontrol.appearance.WearThemeSync.Report;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

final class WearThemeSyncStatus {
    private static final long DEVICE_IDLE_MS = 45_000;

    private enum State {
        SYNCING("同步中"), APPLIED("已应用"), PALETTE("已应用配色"), FAILED("同步失败"),
        LOCAL("使用本机主题"), LEGACY("穿戴端需更新以回传进度");

        final String label;
        State(String label) { this.label = label; }
    }

    private record Device(Report report, long expiresAt) {}
    record Summary(String text, boolean canRetry) {}
    private final Map<WearTransport.Session, Device> devices = new LinkedHashMap<>();

    void observe(WearTransport.Session session, Report report, long now) {
        devices.put(session, new Device(report, now + DEVICE_IDLE_MS));
    }

    boolean disconnected(WearTransport.Session session) { return devices.remove(session) != null; }

    void expire(long now) { devices.values().removeIf(device -> device.expiresAt() <= now); }

    long nextExpiry() {
        return devices.values().stream().mapToLong(Device::expiresAt).min().orElse(0);
    }

    Summary summary(String selectedToken) {
        if (devices.isEmpty()) return new Summary("待连接 · 请在穿戴端打开腕上车控", false);
        Map<State, Integer> counts = new EnumMap<>(State.class);
        for (Device device : devices.values()) {
            Report report = device.report();
            State state = report == null ? State.LEGACY
                    : !selectedToken.equals(report.token()) || report.phase() == null ? State.SYNCING
                    : State.valueOf(report.phase().name());
            counts.merge(state, 1, Integer::sum);
        }
        var labels = new ArrayList<String>();
        counts.forEach((state, count) -> labels.add(devices.size() == 1 ? state.label : state.label + " " + count + " 台"));
        return new Summary(String.join(" · ", labels), counts.containsKey(State.FAILED));
    }
}
