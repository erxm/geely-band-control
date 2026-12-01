package com.otrong.carcontrol.appearance;

import org.json.JSONArray;

import java.util.regex.Pattern;

public final class WearThemeSync {
    public static final String FEATURE = "theme_sync_status";
    public static final String FIELD = "themeSync";
    public static final String RETRY_TOKEN = "syncToken";
    public static final int CHUNK_RETRIES = 2;
    private static final Pattern TOKEN = Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");

    private WearThemeSync() {}

    public enum Phase {
        SYNCING("syncing"), APPLIED("applied"), PALETTE("palette"), FAILED("failed"), LOCAL("local");

        final String wire;

        Phase(String wire) { this.wire = wire; }
    }

    public record Report(String token, Phase phase) {
        public JSONArray json() {
            return phase == null ? new JSONArray() : new JSONArray().put(token).put(phase.wire);
        }
    }

    public static boolean validToken(String token) {
        return TOKEN.matcher(token).matches();
    }

    public static Report parse(JSONArray wire) {
        if (wire == null) return null;
        if (wire.length() == 0) return new Report("", null);
        if (wire.length() != 2 || !(wire.opt(0) instanceof String token) || !validToken(token)) return null;
        for (Phase phase : Phase.values()) {
            if (phase.wire.equals(wire.opt(1))) return new Report(token, phase);
        }
        return null;
    }
}
