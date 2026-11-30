package com.otrong.carcontrol.installer;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Discovers devices in the foreground and returns a device only after a user selection. */
@SuppressLint("MissingPermission")
final class NearbyBandPicker {
    private static final long DISCOVERY_LIMIT_MS = 16000;
    private static final long LE_LIMIT_MS = 7000;
    private static final long RENDER_INTERVAL_MS = 250;

    record Entry(String address, String name, boolean paired, int signal) {
        String label() {
            return (name.isEmpty() ? "未广播名称的设备" : name)
                    + "\n" + address + (paired ? "  ·  已配对" : "");
        }
    }

    private final Activity activity;
    private final BluetoothAdapter bluetooth;
    private final String expectedAddress;
    private final Predicate<String> hasLogAddress;
    private final boolean reconnect;
    private final Consumer<Entry> select;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, Entry> devices = new HashMap<>();
    private final List<Entry> displayed = new ArrayList<>();
    private final TextView help;
    private final CheckBox filterXiaomi;
    private final ArrayAdapter<String> rows;
    private final AlertDialog dialog;
    private final Runnable endDiscovery = this::startLeFallback;
    private final Runnable endLe = this::finish;
    private final Runnable updateRows = this::render;
    private boolean discovering;
    private boolean ownsDiscovery;
    private boolean receiverRegistered;
    private boolean closed;
    private boolean renderScheduled;
    private BluetoothLeScanner leScanner;
    private ScanCallback leCallback;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!discovering) return;
            if (BluetoothDevice.ACTION_FOUND.equals(intent.getAction())) {
                BluetoothDevice device = discoveredDevice(intent);
                if (device != null) {
                    add(device, intent.getStringExtra(BluetoothDevice.EXTRA_NAME),
                            intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE));
                }
            } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(intent.getAction())) {
                startLeFallback();
            }
        }
    };

    NearbyBandPicker(Activity activity, BluetoothAdapter bluetooth, String expectedAddress,
                     Predicate<String> hasLogAddress, Consumer<Entry> select, Runnable choosePaired) {
        this.activity = activity;
        this.bluetooth = bluetooth;
        this.expectedAddress = expectedAddress;
        this.reconnect = !expectedAddress.isEmpty();
        this.hasLogAddress = hasLogAddress;
        this.select = select;

        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(10), dp(20), 0);
        help = new TextView(activity);
        panel.addView(help);
        filterXiaomi = new CheckBox(activity);
        filterXiaomi.setText(R.string.band_scan_filter);
        filterXiaomi.setChecked(true);
        filterXiaomi.setOnCheckedChangeListener((button, checked) -> {
            render();
            if (!discovering && leCallback == null) showResultHelp();
        });
        panel.addView(filterXiaomi);
        ListView list = new ListView(activity);
        rows = new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1);
        list.setAdapter(rows);
        panel.addView(list, new LinearLayout.LayoutParams(-1, dp(156)));
        list.setOnItemClickListener((parent, view, index, id) -> {
            Entry entry = displayed.get(index);
            close();
            select.accept(entry);
        });
        dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.band_nearby)
                .setView(panel)
                .setPositiveButton(R.string.band_paired_devices, (ignored, which) -> {
                    close();
                    choosePaired.run();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.band_scan_again, null)
                .create();
        dialog.setOnDismissListener(ignored -> {
            closed = true;
            stopScanning();
        });
    }

    void show() {
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> start());
        start();
    }

    void close() {
        closed = true;
        stopScanning();
        if (dialog.isShowing()) dialog.dismiss();
    }

    private void start() {
        if (closed) return;
        stopScanning();
        devices.clear();
        render();
        help.setText(R.string.band_scan_running);
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(false);
        discovering = true;
        IntentFilter actions = new IntentFilter(BluetoothDevice.ACTION_FOUND);
        actions.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        try {
            if (Build.VERSION.SDK_INT >= 33) activity.registerReceiver(receiver, actions, Context.RECEIVER_EXPORTED);
            else activity.registerReceiver(receiver, actions);
            receiverRegistered = true;
            if (!bluetooth.isDiscovering()) ownsDiscovery = bluetooth.startDiscovery();
            if (ownsDiscovery || bluetooth.isDiscovering()) handler.postDelayed(endDiscovery, DISCOVERY_LIMIT_MS);
            else startLeFallback();
        } catch (SecurityException denied) {
            finish();
            help.setText("请允许附近设备权限后再搜索。");
        }
    }

    private void startLeFallback() {
        stopDiscovery();
        if (closed || devices.values().stream().anyMatch(entry -> rank(entry) < 2)) {
            finish();
            return;
        }
        try {
            leScanner = bluetooth.getBluetoothLeScanner();
            if (leScanner == null) {
                finish();
                return;
            }
            leCallback = new ScanCallback() {
                @Override public void onScanResult(int type, ScanResult result) {
                    if (leCallback != this || closed) return;
                    String name = result.getScanRecord() == null ? null : result.getScanRecord().getDeviceName();
                    add(result.getDevice(), name, result.getRssi());
                }

                @Override public void onScanFailed(int error) {
                    if (leCallback == this) finish();
                }
            };
            leScanner.startScan(leCallback);
            handler.postDelayed(endLe, LE_LIMIT_MS);
        } catch (SecurityException | IllegalStateException unavailable) {
            finish();
        }
    }

    private void finish() {
        stopScanning();
        if (closed) return;
        render();
        showResultHelp();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(true);
    }

    private void showResultHelp() {
        if (!displayed.isEmpty()) {
            help.setText(R.string.band_scan_found);
        } else if (filterXiaomi.isChecked() && !devices.isEmpty()) {
            help.setText(R.string.band_scan_filtered);
        } else {
            help.setText(reconnect ? R.string.band_scan_reconnect_empty : R.string.band_scan_empty);
        }
    }

    private void stopScanning() {
        cancelPendingRender();
        stopDiscovery();
        handler.removeCallbacks(endLe);
        ScanCallback active = leCallback;
        leCallback = null;
        if (active != null && leScanner != null) {
            try { leScanner.stopScan(active); }
            catch (SecurityException | IllegalStateException ignored) { /* Bluetooth was turned off. */ }
        }
        leScanner = null;
    }

    private void stopDiscovery() {
        handler.removeCallbacks(endDiscovery);
        discovering = false;
        if (receiverRegistered) {
            activity.unregisterReceiver(receiver);
            receiverRegistered = false;
        }
        if (ownsDiscovery) {
            ownsDiscovery = false;
            try { bluetooth.cancelDiscovery(); }
            catch (SecurityException ignored) { /* Permission may have been revoked. */ }
        }
    }

    private void add(BluetoothDevice device, String advertisedName, int signal) {
        try {
            String address = WearableLog.address(device.getAddress());
            if (address.isEmpty()) return;
            if (WearableProfile.isVehicleBluetooth(device, advertisedName)) {
                if (devices.remove(address) != null) render();
                return;
            }
            Entry previous = devices.get(address);
            String name = advertisedName;
            if (name == null || name.trim().isEmpty()) name = device.getName();
            if (name == null || name.trim().isEmpty()) name = previous == null ? "" : previous.name();
            Entry entry = new Entry(address, name.trim(), device.getBondState() == BluetoothDevice.BOND_BONDED,
                    signal == Short.MIN_VALUE && previous != null ? previous.signal() : signal);
            if (!entry.equals(previous)) {
                devices.put(address, entry);
                scheduleRender();
            }
        } catch (SecurityException denied) {
            finish();
        }
    }

    private void scheduleRender() {
        if (renderScheduled) return;
        renderScheduled = true;
        handler.postDelayed(updateRows, RENDER_INTERVAL_MS);
    }

    private void cancelPendingRender() {
        if (!renderScheduled) return;
        handler.removeCallbacks(updateRows);
        renderScheduled = false;
    }

    private void render() {
        cancelPendingRender();
        displayed.clear();
        boolean onlyWearables = filterXiaomi.isChecked();
        for (Entry entry : devices.values()) {
            if (!onlyWearables || matchesFilter(entry)) displayed.add(entry);
        }
        displayed.sort(Comparator.comparingInt(this::rank)
                .thenComparing(Comparator.comparingInt(Entry::signal).reversed())
                .thenComparing(Entry::address));

        List<String> labels = new ArrayList<>(displayed.size());
        boolean changed = displayed.size() != rows.getCount();
        for (int index = 0; index < displayed.size(); index++) {
            String label = displayed.get(index).label();
            labels.add(label);
            if (!changed && !label.equals(rows.getItem(index))) changed = true;
        }
        if (!changed) return;
        rows.setNotifyOnChange(false);
        rows.clear();
        rows.addAll(labels);
        rows.notifyDataSetChanged();
    }

    private boolean matchesFilter(Entry entry) {
        return rank(entry) < 3;
    }

    private int rank(Entry entry) {
        if (entry.address().equals(expectedAddress)) return 0;
        if (hasLogAddress.test(entry.address()) || WearableProfile.fromBluetoothName(entry.name()) != null) return 1;
        return WearableProfile.isLikelyXiaomiWearable(entry.name()) ? 2 : 3;
    }

    @SuppressWarnings("deprecation")
    private static BluetoothDevice discoveredDevice(Intent intent) {
        return Build.VERSION.SDK_INT >= 33
                ? intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class)
                : intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
