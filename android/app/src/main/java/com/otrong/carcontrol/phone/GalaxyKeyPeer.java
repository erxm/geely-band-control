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

    GalaxyKeyPeer {
        address = address.toUpperCase(Locale.ROOT);
        name = name == null ? "" : name.trim();
    }

    static List<GalaxyKeyPeer> vehicleCandidates(List<GalaxyKeyPeer> connected) {
        Map<String, GalaxyKeyPeer> vehicles = new LinkedHashMap<>();
        for (GalaxyKeyPeer peer : connected) {
            if (peer.lowEnergy() && VEHICLE_NAME.matcher(peer.name()).matches()) {
                vehicles.putIfAbsent(peer.address(), peer);
            }
        }
        return List.copyOf(vehicles.values());
    }

    static boolean hasConnectedAddress(List<GalaxyKeyPeer> connected, String address) {
        return connected.stream().anyMatch(peer -> peer.address().equalsIgnoreCase(address));
    }

    String label() {
        return name + " · 尾号 " + address.substring(address.length() - 5);
    }
}
