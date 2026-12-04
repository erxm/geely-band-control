package com.otrong.carcontrol.phone;

/** Hands recent, same-vehicle broadcast evidence to the verified connection. */
final class LateConnectionApproach {
    private String address;
    private GalaxyUnlockProfiles.Choice plan;
    private long farAt = -1;
    private int farDbm;
    private long lastBroadcastAt;
    private long strongerSince = -1;
    private int strongerSamples;
    private long lastConnectionAt = -1;
    private long confirmUntil = -1;
    private String endedReason = "";

    void record(CarTransport.Sample sample, GalaxyUnlockProfiles.Choice choice, boolean confirmedFar, int medianDbm,
                GalaxyProximityPolicy.Tuning tuning) {
        long at = sample.atElapsedMs();
        if (plan != null && at <= lastBroadcastAt) return;
        interruptConnection();
        if (plan != null) {
            if (!matches(sample, choice)) end("解锁方案或本车地址已变化");
            else if (at - lastBroadcastAt > tuning.sampleAgeMs()) end("连接前的广播测距中断");
            else if (at - farAt > tuning.requestAgeMs()) end("连接前的靠近记录已过期");
        }
        if (choice == null) return;
        if (confirmedFar) {
            address = sample.address();
            plan = choice;
            farAt = at;
            farDbm = Math.max(sample.rssi(), medianDbm);
            strongerSince = -1;
            strongerSamples = 0;
            endedReason = "";
        } else if (plan != null) {
            int strongerDbm = farDbm + GalaxyUnlockProfiles.MIN_DISTANCE_GAP_DBM;
            if (sample.rssi() >= strongerDbm && medianDbm >= strongerDbm) {
                if (strongerSince < 0) strongerSince = at;
                if (strongerSamples < tuning.minSamples()) strongerSamples++;
            } else {
                strongerSince = -1;
                strongerSamples = 0;
            }
        }
        if (plan != null) lastBroadcastAt = at;
    }

    boolean confirm(CarTransport.Sample sample, GalaxyUnlockProfiles.Choice choice, boolean stableNear,
                    GalaxyProximityPolicy.Tuning tuning) {
        if (plan == null) {
            if (endedReason.isEmpty()) endedReason = "缺少已确认的远场记录";
            return false;
        }
        if (!matches(sample, choice)) return end("解锁方案或本车地址已变化");
        long at = sample.atElapsedMs();
        long now = sample.nowElapsedMs();
        if (lastConnectionAt < 0) {
            if (at <= lastBroadcastAt) return false;
            if (now - farAt > tuning.requestAgeMs()) return end("连接前的靠近记录已过期");
            if (strongerSamples < tuning.minSamples() || lastBroadcastAt - strongerSince < tuning.nearDwellMs()) {
                return end("连接前的靠近样本不足");
            }
            // Keep the original deadline, but let a verified handoff near its boundary finish a fresh ranging window.
            confirmUntil = Math.max(farAt + tuning.requestAgeMs(), now + tuning.sampleAgeMs());
        } else {
            if (at <= lastConnectionAt) return false;
            if (at - lastConnectionAt > tuning.sampleAgeMs()) return end("连接态测距中断");
            if (now > confirmUntil) return end("连接后确认近场超时");
        }
        lastConnectionAt = at;
        if (!stableNear) return false;
        clear();
        return true;
    }

    void selectPlan(GalaxyUnlockProfiles.Choice choice) {
        if (plan != null && !plan.equals(choice)) end("解锁方案已变化");
    }

    void interruptConnection() {
        if (lastConnectionAt >= 0) end("连接态测距中断");
    }

    String endedReason() { return endedReason; }

    private boolean matches(CarTransport.Sample sample, GalaxyUnlockProfiles.Choice choice) {
        return plan.equals(choice) && address.equals(sample.address());
    }

    private boolean end(String reason) {
        clear();
        endedReason = reason;
        return false;
    }

    void clear() {
        address = null;
        plan = null;
        farAt = -1;
        lastBroadcastAt = -1;
        strongerSince = -1;
        strongerSamples = 0;
        lastConnectionAt = -1;
        confirmUntil = -1;
        endedReason = "";
    }
}
