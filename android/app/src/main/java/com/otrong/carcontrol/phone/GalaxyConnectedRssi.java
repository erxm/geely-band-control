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

/** Measures only the enrolled device. Android can resolve a paired LE identity across radio addresses. */
final class GalaxyConnectedRssi {
    private static final long READY_SETTLE_MS = 1_500L;
    private static final long CONNECT_TIMEOUT_MS = 3_500L;
    private static final long READ_TIMEOUT_MS = 2_500L;
    private static final long RETRY_MS = 5_000L;
    private static final long BOND_CHECK_TIMEOUT_MS = 8_000L;

    interface SampleListener { void sample(int rssi, long sampledAt); }

    private final Context context;
    private final Handler main;
    private final String address;
    private final SampleListener samples;
    private final GalaxyKeyBondProbe bondProbe = new GalaxyKeyBondProbe();
    private BluetoothGatt gatt;
    private boolean connected;
    private boolean checkingOriginalBond;
    private long readySince = -1;
    private long connectAt;
    private long nextAttemptAt;
    private long requestedAt = -1;
    private long lastReadAt = -1;
    private long pollIntervalMs = GalaxyKeyPowerSavePolicy.NORMAL_CONNECTED_RSSI_INTERVAL_MS;
    private String status = "尚未尝试连接态采样";

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt source, int status, int newState) {
            if (source != gatt) return;
            if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                if (checkingOriginalBond && !isOriginalBond(source)) {
                    retryLater(SystemClock.elapsedRealtime(), "原配对车机未通过核对");
                    return;
                }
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
            if (!checkingOriginalBond || recoveredOriginalBond()) samples.sample(rssi, sampledAt);
        }
    };

    GalaxyConnectedRssi(Context context, Handler main, String address, SampleListener samples) {
        this.context = context;
        this.main = main;
        this.address = address;
        this.samples = samples;
    }

    void setPollIntervalMs(long intervalMs) {
        pollIntervalMs = Math.max(GalaxyKeyPowerSavePolicy.NORMAL_CONNECTED_RSSI_INTERVAL_MS,
                Math.min(5_000L, intervalMs));
    }

    boolean connected() { return connected; }
    boolean measuring() { return gatt != null; }
    String status() { return status; }
    void observeRotationCandidate(String address) { bondProbe.observe(address); }
    boolean hasRotationCandidate() { return bondProbe.present(); }
    boolean triedOriginalBond() { return bondProbe.attempted(); }
    boolean checkingOriginalBond() { return checkingOriginalBond && gatt != null; }
    boolean recoveredOriginalBond() { return checkingOriginalBond && connected && bondProbe.verified() && isOriginalBond(gatt); }

    void encryptionChanged(boolean enabled) {
        if (!checkingOriginalBond()) return;
        bondProbe.encryptionChanged(enabled);
        if (!enabled) stop();
    }

    @SuppressLint("MissingPermission")
    private boolean isOriginalBond(BluetoothGatt source) {
        if (source == null) return false;
        try {
            BluetoothDevice device = source.getDevice();
            return address.equalsIgnoreCase(device.getAddress()) && device.getBondState() == BluetoothDevice.BOND_BONDED;
        } catch (SecurityException | IllegalStateException unavailable) {
            return false;
        }
    }

    @SuppressLint("MissingPermission")
    void update(BluetoothAdapter adapter, long now, boolean maySample, BooleanSupplier stillSameConnectedVehicle) {
        if (!maySample) {
            stop();
            return;
        }
        if (adapter == null) return;
        if (readySince < 0) readySince = now;
        if (gatt == null) {
            if (now < nextAttemptAt || now - readySince < READY_SETTLE_MS) return;
            nextAttemptAt = now + RETRY_MS;
            try {
                BluetoothDevice enrolled = adapter.getRemoteDevice(address);
                checkingOriginalBond = !stillSameConnectedVehicle.getAsBoolean();
                if (checkingOriginalBond && (!bondProbe.claim(now) || enrolled.getBondState() != BluetoothDevice.BOND_BONDED)) {
                    checkingOriginalBond = false;
                    status = "待确认绑定地址在线";
                    return;
                }
                bondProbe.encryptionChanged(false);
                connectAt = now;
                gatt = enrolled.connectGatt(context, false, callback,
                        BluetoothDevice.TRANSPORT_LE, BluetoothDevice.PHY_LE_1M_MASK, main);
                status = gatt == null ? "系统未打开测距连接" : "正在打开连接态测距";
            } catch (SecurityException | IllegalArgumentException | IllegalStateException unavailable) {
                retryLater(now, "系统拒绝打开测距连接");
            }
        } else if (!connected) {
            if (now - connectAt > CONNECT_TIMEOUT_MS) retryLater(now, "等待测距连接超时");
        } else if (checkingOriginalBond && !bondProbe.verified()) {
            if (now - connectAt >= BOND_CHECK_TIMEOUT_MS) retryLater(now, "原车机加密连接未获系统确认");
        } else if (requestedAt >= 0) {
            if (now - requestedAt > READ_TIMEOUT_MS) retryLater(now, "等待 RSSI 回调超时");
        } else if (lastReadAt < 0 || now - lastReadAt >= pollIntervalMs) {
            try {
                requestedAt = now;
                lastReadAt = now;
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
        checkingOriginalBond = false;
        bondProbe.encryptionChanged(false);
        requestedAt = -1;
        lastReadAt = -1;
        if (old != null) {
            try {
                old.close();
            } catch (SecurityException | IllegalStateException unavailable) {
                // The OS can already have closed the client after permission or Bluetooth changes.
            }
        }
    }
}
