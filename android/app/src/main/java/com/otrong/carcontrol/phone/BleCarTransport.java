package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

/** Default BLE + ACL implementation of {@link CarTransport} filtered to a single bound address. */
final class BleCarTransport implements CarTransport {
    private BluetoothAdapter adapter;
    private BluetoothLeScanner scanner;
    private ScanCallback scanCallback;
    private BroadcastReceiver aclReceiver;
    private boolean aclConnected;

    @Override public boolean supported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
    }

    @SuppressLint("MissingPermission")
    @Override public List<Peer> connectedPeers(Context context) {
        List<Peer> result = new ArrayList<>();
        if (!supported() || GalaxyKeyScan.missingPermissions(context).length != 0) return result;
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        if (manager == null) return result;
        try {
            for (BluetoothDevice device : manager.getConnectedDevices(BluetoothProfile.GATT)) {
                if (device.getBondState() != BluetoothDevice.BOND_BONDED) continue;
                String address = device.getAddress();
                if (!BluetoothAdapter.checkBluetoothAddress(address)) continue;
                String name = device.getName();
                String label = name == null || name.trim().isEmpty() ? "未命名的已配对设备" : name;
                result.add(new Peer(address, label + " · 尾号 " + address.substring(address.length() - 5)));
            }
        } catch (SecurityException | IllegalStateException unavailable) {
            result.clear();
        }
        return result;
    }

    @SuppressLint("MissingPermission")
    static Set<String> connectedAddresses(Context context) {
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        if (manager == null) return null;
        HashSet<String> addresses = new HashSet<>();
        try {
            BluetoothAdapter adapter = manager.getAdapter();
            if (adapter == null || !adapter.isEnabled()) return null;
            for (BluetoothDevice device : manager.getConnectedDevices(BluetoothProfile.GATT)) {
                if (BluetoothAdapter.checkBluetoothAddress(device.getAddress())) addresses.add(device.getAddress());
            }
        } catch (IllegalArgumentException | IllegalStateException | SecurityException unavailable) {
            return null;
        }
        try {
            for (BluetoothDevice device : manager.getConnectedDevices(BluetoothProfile.GATT_SERVER)) {
                if (BluetoothAdapter.checkBluetoothAddress(device.getAddress())) addresses.add(device.getAddress());
            }
        } catch (IllegalArgumentException | IllegalStateException | SecurityException unavailable) {
            // Some Android builds only expose the GATT client list.
        }
        return addresses;
    }

    @SuppressLint("MissingPermission")
    @Override public boolean isConnected(Context context, String address) {
        if (!BluetoothAdapter.checkBluetoothAddress(address)) return false;
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        if (manager == null) return false;
        try {
            BluetoothAdapter current = manager.getAdapter();
            if (current == null || !current.isEnabled()) return false;
            BluetoothDevice device = current.getRemoteDevice(address);
            return profileConnected(manager, device, BluetoothProfile.GATT)
                    || profileConnected(manager, device, BluetoothProfile.GATT_SERVER);
        } catch (SecurityException | IllegalArgumentException | IllegalStateException unavailable) {
            return false;
        }
    }

    @SuppressLint("MissingPermission")
    private static boolean profileConnected(BluetoothManager manager, BluetoothDevice device, int profile) {
        try {
            if (manager.getConnectionState(device, profile) == BluetoothProfile.STATE_CONNECTED) return true;
        } catch (SecurityException | IllegalArgumentException | IllegalStateException unavailable) {
            // Some phones expose only the connected device list for this profile.
        }
        try {
            return manager.getConnectedDevices(profile).contains(device);
        } catch (SecurityException | IllegalArgumentException | IllegalStateException unavailable) {
            return false;
        }
    }

    @SuppressLint("MissingPermission")
    @Override public void start(Context context, String address, Listener listener) {
        stop(context);
        if (GalaxyKeyScan.missingPermissions(context).length != 0) {
            listener.onError("缺少附近设备权限");
            return;
        }
        try {
            BluetoothManager manager = context.getSystemService(BluetoothManager.class);
            adapter = manager == null ? null : manager.getAdapter();
            scanner = adapter == null ? null : adapter.getBluetoothLeScanner();
            if (scanner == null) {
                listener.onError("蓝牙未开启或扫描不可用");
                return;
            }
            observeConnection(context, address, connected -> listener.onAclStateChanged(address, connected));
            scanCallback = new ScanCallback() {
                @Override public void onScanResult(int type, ScanResult result) {
                    if (scanCallback != this || result.getDevice() == null) return;
                    String seen = result.getDevice().getAddress();
                    if (!address.equals(seen)) return;
                    long at = result.getTimestampNanos() / 1_000_000;
                    Sample sample = new Sample(seen, result.getRssi(), at, SystemClock.elapsedRealtime(), "ble_scan");
                    listener.onAdvertisement(result, sample);
                    listener.onSample(sample);
                }

                @Override public void onScanFailed(int errorCode) {
                    if (scanCallback == this) listener.onError("蓝牙扫描失败（系统错误 " + errorCode + "）");
                }
            };
            ScanFilter filter = new ScanFilter.Builder().setDeviceAddress(address).build();
            ScanSettings settings = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
            scanner.startScan(List.of(filter), settings, scanCallback);
        } catch (SecurityException | IllegalStateException | IllegalArgumentException unavailable) {
            stop(context);
            listener.onError("蓝牙扫描不可用，请核对权限和蓝牙状态");
        }
    }

    void observeConnection(Context context, String address, Consumer<Boolean> onConnection) {
        aclConnected = isConnected(context, address);
        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        aclReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent intent) {
                if (aclReceiver != this || intent == null) return;
                BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (device == null || !address.equals(device.getAddress())) return;
                String action = intent.getAction();
                if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) {
                    aclConnected = true;
                    onConnection.accept(true);
                } else if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action)) {
                    aclConnected = false;
                    onConnection.accept(false);
                }
            }
        };
        context.registerReceiver(aclReceiver, filter);
    }

    boolean aclConnected() { return aclConnected; }

    @SuppressLint("MissingPermission")
    private static BluetoothDevice bondedLeDevice(Context context, String address) {
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter bluetooth = manager == null ? null : manager.getAdapter();
        if (bluetooth == null || !BluetoothAdapter.checkBluetoothAddress(address)) return null;
        try {
            BluetoothDevice device = bluetooth.getRemoteDevice(address);
            int type = device.getType();
            return device.getBondState() == BluetoothDevice.BOND_BONDED
                    && (type == BluetoothDevice.DEVICE_TYPE_LE || type == BluetoothDevice.DEVICE_TYPE_DUAL) ? device : null;
        } catch (IllegalArgumentException | IllegalStateException | SecurityException unavailable) {
            return null;
        }
    }

    static boolean bondedLe(Context context, String address) { return bondedLeDevice(context, address) != null; }

    @SuppressLint("MissingPermission")
    static String bondedLeName(Context context, String address) {
        BluetoothDevice device = bondedLeDevice(context, address);
        try {
            String name = device == null ? null : device.getName();
            return name == null ? "" : name.trim();
        } catch (IllegalStateException | SecurityException unavailable) {
            return "";
        }
    }

    @SuppressLint("MissingPermission")
    @Override public void stop(Context context) {
        if (aclReceiver != null) {
            try {
                context.unregisterReceiver(aclReceiver);
            } catch (IllegalArgumentException ignored) {
                // Already unregistered.
            }
            aclReceiver = null;
        }
        ScanCallback old = scanCallback;
        scanCallback = null;
        if (scanner != null && old != null) {
            try {
                scanner.stopScan(old);
            } catch (SecurityException | IllegalStateException unavailable) {
                // Revocation and Bluetooth shutdown also end the scan in the system.
            }
        }
        scanner = null;
        adapter = null;
        aclConnected = false;
    }
}
