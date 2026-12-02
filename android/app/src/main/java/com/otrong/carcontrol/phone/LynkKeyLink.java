package com.otrong.carcontrol.phone;

import java.util.HashSet;
import java.util.Set;

/** Correlates the enrolled Android BLE identity with the official key's connection. */
final class LynkKeyLink {
    private static final long CONNECTION_WINDOW_MS = 8_000L;
    private static final long NAMED_RECOVERY_MAX_AGE_MS = 12_000L;
    private final String address;
    private Set<String> baseline;
    private long deviceSince = -1;
    private long noticeSince = -1;
    private String notificationKey;
    private boolean verified;
    private String namedCandidate = "";
    private long namedCandidateSince = -1;

    LynkKeyLink(String address) { this.address = address; }

    static String newPeer(Set<String> before, Set<String> after) {
        HashSet<String> added = new HashSet<>(after);
        added.removeAll(before);
        return added.size() == 1 ? added.iterator().next() : null;
    }

    static boolean matchesWidgetConnection(String address, Set<String> connected, boolean bonded, String reportedAddress) {
        return bonded && connected.contains(address)
                && (reportedAddress.isEmpty() || address.equalsIgnoreCase(reportedAddress));
    }

    static boolean enrollmentStillMatches(String candidate, Set<String> baseline, Set<String> connected,
                                          String officialAddress) {
        return connected.contains(candidate) && (!officialAddress.isEmpty()
                ? candidate.equalsIgnoreCase(officialAddress)
                : baseline != null && candidate.equals(newPeer(baseline, connected)));
    }

    static String restorableAddress(String active, Set<String> confirmed, Set<String> connected) {
        if (!confirmed.contains(active) || connected.contains(active)) return null;
        var known = new HashSet<>(confirmed);
        known.retainAll(connected);
        return known.size() == 1 ? known.iterator().next() : null;
    }

    static boolean hasRecoveryProof(String candidate, boolean bonded, String reportedAddress, boolean freshOfficial) {
        return reportedAddress.isEmpty() ? bonded : freshOfficial && candidate.equalsIgnoreCase(reportedAddress);
    }

    boolean observeNamedRecovery(String candidate, Set<String> connected, String savedName, String candidateName,
                                 boolean uniqueNamedPeer, boolean freshOfficial, long now) {
        if (candidate.isEmpty() || connected.contains(address) || !connected.contains(candidate)
                || !freshOfficial || !uniqueNamedPeer || savedName.isEmpty() || !savedName.equalsIgnoreCase(candidateName)) {
            clearNamedRecovery();
            return false;
        }
        if (!candidate.equals(namedCandidate) || now < namedCandidateSince
                || now - namedCandidateSince > NAMED_RECOVERY_MAX_AGE_MS) {
            namedCandidate = candidate;
            namedCandidateSince = now;
            return false;
        }
        return now - namedCandidateSince >= GalaxyProximity.NAME_RECHECK_MS;
    }

    void clearNamedRecovery() {
        namedCandidate = "";
        namedCandidateSince = -1;
    }

    boolean observe(Set<String> connected, String readyKey, String reportedAddress, long now) {
        boolean device = connected.contains(address);
        if (!device && readyKey == null) {
            baseline = Set.copyOf(connected);
            deviceSince = -1;
            noticeSince = -1;
        } else {
            if (!device) deviceSince = -1;
            else if (deviceSince < 0) deviceSince = now;
            if (readyKey == null) noticeSince = -1;
            else if (!readyKey.equals(notificationKey)) noticeSince = now;
        }
        if (!device || readyKey == null || !readyKey.equals(notificationKey)) verified = false;
        notificationKey = readyKey;
        if (!device || readyKey == null) return false;
        if (!reportedAddress.isEmpty()) {
            verified = address.equalsIgnoreCase(reportedAddress);
            if (!verified) baseline = null;
            return verified;
        }
        if (baseline == null || !address.equals(newPeer(baseline, connected))) {
            baseline = null;
            verified = false;
            return false;
        }
        if (deviceSince >= 0 && noticeSince >= 0 && Math.abs(deviceSince - noticeSince) <= CONNECTION_WINDOW_MS
                && now - Math.max(deviceSince, noticeSince) <= CONNECTION_WINDOW_MS) verified = true;
        return verified;
    }
}
