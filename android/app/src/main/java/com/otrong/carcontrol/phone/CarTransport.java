package com.otrong.carcontrol.phone;

import android.bluetooth.le.ScanResult;
import android.content.Context;

import java.util.List;

/**
 * Vehicle-side wireless transport abstraction for paired key discovery, filtered BLE ranging,
 * and ACL connection observation. Implementations only emit observations and never dispatch actions.
 */
interface CarTransport {
    record Peer(String address, String label) {}

    record Sample(String address, int rssi, long atElapsedMs, long nowElapsedMs, String source) {}

    interface Listener {
        default void onAdvertisement(ScanResult result, Sample sample) {}
        void onSample(Sample sample);

        void onAclStateChanged(String address, boolean connected);

        void onError(String reason);
    }

    boolean supported();

    List<Peer> connectedPeers(Context context);

    boolean isConnected(Context context, String address);

    void start(Context context, String address, Listener listener);

    void stop(Context context);
}
