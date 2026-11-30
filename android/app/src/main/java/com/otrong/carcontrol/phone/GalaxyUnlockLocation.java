package com.otrong.carcontrol.phone;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.location.LocationRequest;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.SystemClock;

import java.util.List;
import java.util.function.Consumer;

/** Uses approximate Android location only to choose an unlock profile. */
final class GalaxyUnlockLocation {
    private static final long MAX_AGE_MS = 3 * 60_000L;
    private static final long UPDATE_MS = 45_000;

    private final Context context;
    private final LocationManager manager;
    private final LocationListener listener = new LocationListener() {
        @Override public void onLocationChanged(Location location) { latest = location; }
        @Override public void onProviderDisabled(String provider) { latest = null; }
    };
    private Location latest;
    private boolean listening;
    private long nextStartAt;

    GalaxyUnlockLocation(Context context) {
        this.context = context;
        manager = context.getSystemService(LocationManager.class);
    }

    static boolean allowed(Context context) {
        return context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressLint("MissingPermission")
    void startIfAvailable() {
        long now = SystemClock.elapsedRealtime();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || listening || now < nextStartAt || !allowed(context)) return;
        nextStartAt = now + UPDATE_MS;
        String provider = provider(manager);
        if (provider == null) return;
        try {
            latest = manager.getLastKnownLocation(provider);
            LocationRequest request = new LocationRequest.Builder(UPDATE_MS)
                    .setQuality(LocationRequest.QUALITY_LOW_POWER).build();
            manager.requestLocationUpdates(provider, request, context.getMainExecutor(), listener);
            listening = true;
        } catch (SecurityException | IllegalArgumentException | IllegalStateException unavailable) {
            latest = null;
        }
    }

    void stop() {
        if (listening) {
            try {
                manager.removeUpdates(listener);
            } catch (SecurityException revoked) {
                // The system can also remove updates when the permission is revoked.
            }
        }
        listening = false;
        latest = null;
        nextStartAt = 0;
    }

    GalaxyUnlockProfiles.Point current() { return allowed(context) ? usablePoint(latest, MAX_AGE_MS) : null; }

    @SuppressLint("MissingPermission")
    static void capture(Context context, CancellationSignal signal, Consumer<GalaxyUnlockProfiles.Point> result) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !allowed(context)) {
            result.accept(null);
            return;
        }
        LocationManager manager = context.getSystemService(LocationManager.class);
        String provider = provider(manager);
        if (provider == null) {
            result.accept(null);
            return;
        }
        try {
            GalaxyUnlockProfiles.Point cached = usablePoint(manager.getLastKnownLocation(provider), 30_000);
            if (cached != null) {
                result.accept(cached);
            } else {
                manager.getCurrentLocation(provider, signal, context.getMainExecutor(),
                        location -> result.accept(usablePoint(location, 30_000)));
            }
        } catch (SecurityException | IllegalArgumentException | IllegalStateException unavailable) {
            result.accept(null);
        }
    }

    private static String provider(LocationManager manager) {
        if (manager == null) return null;
        List<String> enabled = manager.getProviders(true);
        if (enabled.contains(LocationManager.FUSED_PROVIDER)) return LocationManager.FUSED_PROVIDER;
        if (enabled.contains(LocationManager.NETWORK_PROVIDER)) return LocationManager.NETWORK_PROVIDER;
        return null;
    }

    private static GalaxyUnlockProfiles.Point usablePoint(Location location, long maxAge) {
        if (location == null || !location.hasAccuracy()) return null;
        long age = SystemClock.elapsedRealtime() - location.getElapsedRealtimeNanos() / 1_000_000L;
        if (age < 0 || age > maxAge) return null;
        GalaxyUnlockProfiles.Point point = new GalaxyUnlockProfiles.Point(location.getLatitude(), location.getLongitude(), location.getAccuracy());
        return point.usable() ? point : null;
    }
}
