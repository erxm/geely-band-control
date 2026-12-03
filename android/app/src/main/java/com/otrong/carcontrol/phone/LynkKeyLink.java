package com.otrong.carcontrol.phone;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

/** Enrolls one bonded LE device across two owner-initiated connections with ranging stopped. */
final class LynkKeyLink {
    enum Step { CONNECT, DISCONNECT, RECONNECT, CONFIRM, INVALID }
    static final long WINDOW_MS = 120_000L;

    private Set<String> baseline;
    private String candidate = "";
    private Step step = Step.CONNECT;
    private long deadline;

    LynkKeyLink(Set<String> before, long now) {
        baseline = Set.copyOf(before);
        deadline = now + WINDOW_MS;
    }

    Step step() { return step; }
    String candidate() { return candidate; }
    boolean expired(long now) { return now >= deadline; }

    Step observe(Set<String> connected, Predicate<String> bonded, long now) {
        if (expired(now) || connected == null || step == Step.INVALID) return step = Step.INVALID;
        if (step == Step.DISCONNECT) {
            if (!connected.contains(candidate)) {
                baseline = Set.copyOf(connected);
                step = Step.RECONNECT;
                deadline = now + WINDOW_MS;
            }
            return step;
        }
        var added = new HashSet<>(connected);
        added.removeAll(baseline);
        if (added.isEmpty() && step != Step.CONFIRM) return step;
        if (added.size() != 1) return step = Step.INVALID;
        String peer = added.iterator().next();
        if (!bonded.test(peer) || !candidate.isEmpty() && !candidate.equals(peer)) return step = Step.INVALID;
        if (step == Step.CONNECT) {
            candidate = peer;
            deadline = now + WINDOW_MS;
            return step = Step.DISCONNECT;
        }
        return step = Step.CONFIRM;
    }

    // Older versions also saved automatically recovered aliases in this set without their provenance.
    static boolean hasReviewedAddress(String active, Set<String> history) {
        return !active.isEmpty() && history.size() == 1 && history.contains(active);
    }
}
