package com.otrong.carcontrol.phone;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Active verified address scoped to one vehicle card. */
final class GalaxyKeyAddresses {
    private static final Pattern ADDRESS = Pattern.compile("[0-9A-F]{2}(:[0-9A-F]{2}){5}");
    private final String active;

    GalaxyKeyAddresses(String active, String ignoredSaved) {
        String normalized = active == null ? "" : active.toUpperCase(Locale.ROOT);
        this.active = ADDRESS.matcher(normalized).matches() ? normalized : "";
    }

    boolean canRestore(GalaxyKeyPeer live, String savedName, boolean officialConfirmsAddress) {
        if (GalaxyKeyPeer.namesConflict(savedName, live.name())) return false;
        return active.equals(live.address()) || officialConfirmsAddress && live.hasVehicleSuffix()
                && live.name().equalsIgnoreCase(savedName);
    }

    String encode() { return active; }
}
