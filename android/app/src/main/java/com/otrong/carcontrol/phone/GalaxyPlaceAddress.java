package com.otrong.carcontrol.phone;

import android.content.Context;
import android.location.Address;
import android.location.Geocoder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Best-effort address lookup for a location already available to the editor. */
final class GalaxyPlaceAddress {
    private static final long TIMEOUT_MS = 5_000;
    private static final ThreadPoolExecutor LEGACY_LOOKUP = new ThreadPoolExecutor(
            0, 1, 15, TimeUnit.SECONDS, new SynchronousQueue<>());

    private GalaxyPlaceAddress() {}

    static void lookup(Context context, GalaxyUnlockProfiles.Point point, Consumer<String> result) {
        Handler main = new Handler(Looper.getMainLooper());
        AtomicBoolean completed = new AtomicBoolean();
        Runnable timeout = () -> {
            if (completed.compareAndSet(false, true)) result.accept("");
        };
        Consumer<String> finish = address -> main.post(() -> {
            if (completed.compareAndSet(false, true)) {
                main.removeCallbacks(timeout);
                result.accept(address);
            }
        });
        main.postDelayed(timeout, TIMEOUT_MS);
        try {
            if (!Geocoder.isPresent()) {
                finish.accept("");
                return;
            }
            Geocoder geocoder = new Geocoder(context.getApplicationContext());
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                geocoder.getFromLocation(point.latitude(), point.longitude(), 1, new Geocoder.GeocodeListener() {
                    @Override public void onGeocode(List<Address> addresses) {
                        finish.accept(format(addresses));
                    }

                    @Override public void onError(String error) { finish.accept(""); }
                });
            } else {
                LEGACY_LOOKUP.execute(() -> lookupLegacy(geocoder, point, finish));
            }
        } catch (RuntimeException unavailable) {
            finish.accept("");
        }
    }

    @SuppressWarnings("deprecation")
    private static void lookupLegacy(Geocoder geocoder, GalaxyUnlockProfiles.Point point, Consumer<String> finish) {
        try {
            finish.accept(format(geocoder.getFromLocation(point.latitude(), point.longitude(), 1)));
        } catch (IOException | RuntimeException unavailable) {
            finish.accept("");
        }
    }

    private static String format(List<Address> addresses) {
        if (addresses == null || addresses.isEmpty()) return "";
        Address address = addresses.get(0);
        if (address == null) return "";
        String line = address.getAddressLine(0);
        if (line != null && !line.trim().isEmpty()) return line.trim();

        Set<String> parts = new LinkedHashSet<>();
        for (String part : new String[]{address.getLocality(), address.getSubLocality(),
                address.getThoroughfare(), address.getFeatureName()}) {
            if (part != null && !part.trim().isEmpty()) parts.add(part.trim());
        }
        return String.join(" ", parts);
    }
}
