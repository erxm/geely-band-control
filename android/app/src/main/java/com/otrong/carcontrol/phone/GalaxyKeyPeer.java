package com.otrong.carcontrol.phone;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** A system-reported GATT peer. Only recognizable LE car peers are candidates for a new binding. */
record GalaxyKeyPeer(String address, String name, boolean lowEnergy) {
    private static final Pattern VEHICLE_NAME = Pattern.compile("Geely_?Auto|GeelyVehicle[A-Z0-9]{2,3}",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SPECIFIC_NAME = Pattern.compile("GeelyVehicle[A-Z0-9]{2,3}", Pattern.CASE_INSENSITIVE);
    private static final Pattern FULL_NAME = Pattern.compile("GeelyVehicle[A-Z0-9]{3}", Pattern.CASE_INSENSITIVE);

    GalaxyKeyPeer {
        address = address.toUpperCase(Locale.ROOT);
        name = name == null ? "" : name.trim();
    }

    static List<GalaxyKeyPeer> vehicleCandidates(List<GalaxyKeyPeer> connected) {
        Map<String, GalaxyKeyPeer> vehicles = new LinkedHashMap<>();
        for (GalaxyKeyPeer peer : connected) {
            if (peer.lowEnergy() && VEHICLE_NAME.matcher(peer.name()).matches()) {
                GalaxyKeyPeer previous = vehicles.putIfAbsent(peer.address(), peer);
                if (previous != null && namesConflict(previous.name(), peer.name())) return List.of(previous, peer);
                if (previous != null && peer.hasVehicleSuffix()) vehicles.put(peer.address(), peer);
            }
        }
        return List.copyOf(vehicles.values());
    }

    boolean hasVehicleSuffix() { return SPECIFIC_NAME.matcher(name).matches(); }

    boolean matchesFullVehicleName(String savedName) {
        return lowEnergy && name.equalsIgnoreCase(savedName) && FULL_NAME.matcher(name).matches();
    }

    static boolean namesConflict(String saved, String observed) {
        return observed != null && !observed.isEmpty() && !saved.equalsIgnoreCase(observed)
                && SPECIFIC_NAME.matcher(saved).matches() && SPECIFIC_NAME.matcher(observed).matches();
    }

    String label() {
        return name + " · 尾号 " + address.substring(address.length() - 5);
    }
}
