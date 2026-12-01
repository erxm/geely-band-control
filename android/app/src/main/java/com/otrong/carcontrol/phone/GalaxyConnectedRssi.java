package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Handler;
import android.os.SystemClock;

import java.util.function.BooleanSupplier;

/** Attaches RSSI monitoring to the registration's exact address after the system has reported a link. */
final class GalaxyConnectedRssi {
    private static final long READY_SETTLE_MS = 1_500L;
    private static final long CONNECT_TIMEOUT_MS = 3_500L;
    private static final long READ_TIMEOUT_MS = 2_500L;
    private static final long RETRY_MS = 5_000L;

    interface SampleListener { void sample(int rssi, long sampledAt); }

    private final Context context;
    private final Handler main;
    private final String address;
    private final SampleListener samples;
    private BluetoothGatt gatt;
    private boolean connected;
    private long readySince = -1;
    private long connectAt;
    private long nextAttemptAt;
    private long requestedAt = -1;
    private String status = "尚未尝试连接态采样";

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt source, int status, int newState) {
            if (source != gatt) return;
            if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                connected = true;
                GalaxyConnectedRssi.this.status = "测距连接已打开，等待 RSSI";
            } else {
                retryLater(SystemClock.elapsedRealtime(), "测距连接未建立或已断开（" + status + "）");
            }
        }

        @Override public void onReadRemoteRssi(BluetoothGatt source, int rssi, int status) {
            if (source != gatt || !connected || requestedAt < 0) return;
            long sampledAt = requestedAt;
            requestedAt = -1;
            long now = SystemClock.elapsedRealtime();
            if (now - sampledAt > READ_TIMEOUT_MS || status != BluetoothGatt.GATT_SUCCESS || rssi <= -127 || rssi >= 0) {
                retryLater(now, "未收到有效 RSSI（" + status + "）");
                return;
            }
            samples.sample(rssi, sampledAt);
        }
    };

    GalaxyConnectedRssi(Context context, Handler main, String address, SampleListener samples) {
        this.context = context;
        this.main = main;
        this.address = address;
        this.samples = samples;
    }

    boolean connected() { return connected; }
    boolean measuring() { return gatt != null; }
    String status() { return status; }

    @SuppressLint("MissingPermission")
    void update(BluetoothAdapter adapter, long now, boolean maySample, BooleanSupplier stillSameConnectedVehicle) {
        if (!maySample) {
            stop();
            return;
        }
        if (readySince < 0) readySince = now;
        if (gatt == null) {
            if (now < nextAttemptAt || now - readySince < READY_SETTLE_MS) return;
            nextAttemptAt = now + RETRY_MS;
            if (!stillSameConnectedVehicle.getAsBoolean()) {
                status = "待确认绑定地址在线";
                return;
            }
            try {
                connectAt = now;
                gatt = adapter.getRemoteDevice(address).connectGatt(context, false, callback,
                        BluetoothDevice.TRANSPORT_LE, BluetoothDevice.PHY_LE_1M_MASK, main);
                status = gatt == null ? "系统未打开测距连接" : "正在打开连接态测距";
            } catch (SecurityException | IllegalArgumentException | IllegalStateException unavailable) {
                retryLater(now, "系统拒绝打开测距连接");
            }
        } else if (!connected) {
            if (now - connectAt > CONNECT_TIMEOUT_MS) retryLater(now, "等待测距连接超时");
        } else if (requestedAt >= 0) {
            if (now - requestedAt > READ_TIMEOUT_MS) retryLater(now, "等待 RSSI 回调超时");
        } else {
            try {
                requestedAt = now;
                if (!gatt.readRemoteRssi()) retryLater(now, "系统拒绝读取 RSSI");
            } catch (SecurityException | IllegalStateException unavailable) {
                retryLater(now, "系统拒绝读取 RSSI");
            }
        }
    }

    void stop() {
        readySince = -1;
        close();
        status = "尚未尝试连接态采样";
    }

    private void retryLater(long now, String reason) {
        nextAttemptAt = now + RETRY_MS;
        close();
        status = reason;
    }

    @SuppressLint("MissingPermission")
    private void close() {
        BluetoothGatt old = gatt;
        gatt = null;
        connected = false;
        requestedAt = -1;
        if (old != null) {
            try {
                old.close();
            } catch (SecurityException | IllegalStateException unavailable) {
                // The OS can already have closed the client after permission or Bluetooth changes.
            }
        }
    }
}
