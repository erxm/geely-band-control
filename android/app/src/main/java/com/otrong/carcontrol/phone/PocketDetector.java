package com.otrong.carcontrol.phone;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;

/** Watches phone-side proximity only while the existing key service has a ranging opportunity. */
final class PocketDetector {
    private static final long IDLE_MS = 60_000L;
    private static final long RETRY_MS = 60_000L;
    private final SensorManager sensors;
    private final Sensor proximity;
    private final PowerManager power;
    private final Handler handler;
    private final Runnable changed;
    private SensorEventListener listener;
    private long activityAt = -1;
    private long retryAt;
    private long coveredAt = -1;
    private long lastEventAt = -1;
    private boolean received;

    PocketDetector(Context context, Handler handler, Runnable changed) {
        sensors = context.getSystemService(SensorManager.class);
        proximity = sensors == null ? null : sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY);
        power = context.getSystemService(PowerManager.class);
        this.handler = handler;
        this.changed = changed;
    }

    static boolean supported(Context context) {
        SensorManager manager = context.getSystemService(SensorManager.class);
        return manager != null && manager.getDefaultSensor(Sensor.TYPE_PROXIMITY) != null;
    }

    void observe(boolean allowed, long sampleAt, long now, boolean nearby) {
        if (allowed && isScreenOff() && sampleAt <= now && now - sampleAt <= GalaxyProximityPolicy.SAMPLE_AGE_MS
                && (activityAt < 0 || nearby)) {
            activityAt = Math.max(activityAt, sampleAt);
        }
        update(allowed, now);
    }

    void update(boolean allowed, long now) {
        if (!allowed || !isScreenOff()) {
            reset();
        } else if (activityAt >= 0 && now - activityAt < IDLE_MS) {
            if (listener == null && proximity != null && now >= retryAt) start(now);
        } else {
            unregister();
        }
    }

    long coveredSince() {
        return isScreenOff() && listener != null ? coveredAt : -1;
    }

    String status(long now) {
        if (proximity == null) return "无接近传感器";
        if (!isScreenOff()) return "等待息屏";
        if (retryAt > now) return "传感器暂不可用";
        if (listener == null) return "等待本车靠近信号";
        if (!received) return "等待传感器首帧";
        if (coveredAt < 0) return "未遮挡";
        return now - coveredAt >= PocketApproach.COVER_DWELL_MS ? "已稳定遮挡" : "正在确认遮挡";
    }

    void reset() {
        activityAt = -1;
        unregister();
    }

    private boolean isScreenOff() {
        return power != null && !power.isInteractive();
    }

    private void start(long now) {
        SensorEventListener registration = new SensorEventListener() {
            @Override public void onSensorChanged(SensorEvent event) {
                if (listener != this || event.sensor != proximity || event.timestamp <= lastEventAt) return;
                lastEventAt = event.timestamp;
                long previous = coveredAt;
                boolean hadReading = received;
                received = event.values.length > 0 && Float.isFinite(event.values[0]) && event.values[0] >= 0f;
                if (!received || event.values[0] >= Math.min(3f, proximity.getMaximumRange())) coveredAt = -1;
                else if (coveredAt < 0) coveredAt = SystemClock.elapsedRealtime();
                if (previous != coveredAt || hadReading != received) changed.run();
            }

            @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
        };
        try {
            if (sensors.registerListener(registration, proximity, SensorManager.SENSOR_DELAY_NORMAL, handler)) {
                listener = registration;
                return;
            }
        } catch (IllegalArgumentException | SecurityException unavailable) {
            // Some devices expose a proximity sensor but cannot register it in this session.
        }
        retryAt = now + RETRY_MS;
    }

    private void unregister() {
        if (listener != null) {
            SensorEventListener old = listener;
            listener = null;
            sensors.unregisterListener(old);
        }
        coveredAt = -1;
        lastEventAt = -1;
        received = false;
    }
}
