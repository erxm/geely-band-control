package com.otrong.carcontrol.phone;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** A system-reported GATT peer. Only recognizable LE car peers are candidates for a new binding. */
record GalaxyKeyPeer(String address, String name, boolean lowEnergy) {
    enum Names {
        GALAXY("Geely_?Auto|GeelyVehicle[A-Z0-9]{2,3}", "GeelyVehicle[A-Z0-9]{2,3}", "GeelyVehicle[A-Z0-9]{3}"),
        LYNK("Lynk&CoVehicle[0-9]+");

        private final Pattern vehicle;
        private final Pattern specific;
        private final Pattern full;

        Names(String exactName) {
            this(exactName, exactName, exactName);
        }

        Names(String vehicle, String specific, String full) {
            this.vehicle = Pattern.compile(vehicle, Pattern.CASE_INSENSITIVE);
            this.specific = Pattern.compile(specific, Pattern.CASE_INSENSITIVE);
            this.full = Pattern.compile(full, Pattern.CASE_INSENSITIVE);
        }

        boolean isFullName(String name) {
            return name != null && full.matcher(name).matches();
        }

        boolean fullMatch(String saved, GalaxyKeyPeer peer) {
            return peer.lowEnergy && peer.name.equalsIgnoreCase(saved) && isFullName(peer.name);
        }

        boolean conflicts(String saved, String observed) {
            return saved != null && observed != null && !saved.equalsIgnoreCase(observed)
                    && specific.matcher(saved).matches() && specific.matcher(observed).matches();
        }

        List<GalaxyKeyPeer> candidates(List<GalaxyKeyPeer> connected) {
            Map<String, GalaxyKeyPeer> matches = new LinkedHashMap<>();
            for (var peer : connected) {
                if (!peer.lowEnergy || !vehicle.matcher(peer.name).matches()) continue;
                var previous = matches.putIfAbsent(peer.address, peer);
                if (previous != null && conflicts(previous.name, peer.name)) return List.of(previous, peer);
                if (previous != null && specific.matcher(peer.name).matches()) matches.put(peer.address, peer);
            }
            return List.copyOf(matches.values());
        }
    }

    GalaxyKeyPeer {
        address = address.toUpperCase(Locale.ROOT);
        name = name == null ? "" : name.trim();
    }

    static List<GalaxyKeyPeer> vehicleCandidates(List<GalaxyKeyPeer> connected) {
        return Names.GALAXY.candidates(connected);
    }

    boolean hasVehicleSuffix() { return Names.GALAXY.specific.matcher(name).matches(); }

    boolean matchesFullVehicleName(String savedName) { return Names.GALAXY.fullMatch(savedName, this); }

    static boolean namesConflict(String saved, String observed) { return Names.GALAXY.conflicts(saved, observed); }

    String label() {
        return name + " · 尾号 " + address.substring(address.length() - 5);
    }
}
