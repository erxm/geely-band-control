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

/** Reads RSSI from a verified, already connected vehicle after the official key is ready. */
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

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt source, int status, int newState) {
            if (source != gatt) return;
            if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) connected = true;
            else retryLater(SystemClock.elapsedRealtime());
        }

        @Override public void onReadRemoteRssi(BluetoothGatt source, int rssi, int status) {
            if (source != gatt || !connected || requestedAt < 0) return;
            long sampledAt = requestedAt;
            requestedAt = -1;
            long now = SystemClock.elapsedRealtime();
            if (now - sampledAt > READ_TIMEOUT_MS || status != BluetoothGatt.GATT_SUCCESS || rssi <= -127 || rssi >= 0) {
                retryLater(now);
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
    boolean openingOrReading() { return gatt != null; }

    @SuppressLint("MissingPermission")
    void update(BluetoothAdapter adapter, long now, boolean officialReady, BooleanSupplier stillSameConnectedVehicle) {
        if (!officialReady) {
            stop();
            return;
        }
        if (readySince < 0) readySince = now;
        if (gatt == null) {
            if (now < nextAttemptAt || now - readySince < READY_SETTLE_MS) return;
            nextAttemptAt = now + RETRY_MS;
            if (!stillSameConnectedVehicle.getAsBoolean()) return;
            try {
                connectAt = now;
                gatt = adapter.getRemoteDevice(address).connectGatt(context, false, callback,
                        BluetoothDevice.TRANSPORT_LE, BluetoothDevice.PHY_LE_1M_MASK, main);
            } catch (SecurityException | IllegalArgumentException | IllegalStateException unavailable) {
                retryLater(now);
            }
        } else if (!connected) {
            if (now - connectAt > CONNECT_TIMEOUT_MS) retryLater(now);
        } else if (requestedAt >= 0) {
            if (now - requestedAt > READ_TIMEOUT_MS) retryLater(now);
        } else {
            try {
                requestedAt = now;
                if (!gatt.readRemoteRssi()) retryLater(now);
            } catch (SecurityException | IllegalStateException unavailable) {
                retryLater(now);
            }
        }
    }

    void stop() {
        readySince = -1;
        close();
    }

    private void retryLater(long now) {
        nextAttemptAt = now + RETRY_MS;
        close();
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
