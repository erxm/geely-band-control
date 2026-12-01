package com.otrong.carcontrol.appearance;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;
import java.util.Set;

public record OnlineTheme(String id, int version, String title) {
    public OnlineTheme {
        if (id == null || !id.matches("[a-z0-9][a-z0-9-]{0,31}") || id.equals("classic")
                || version < 1 || title == null || title.trim().isEmpty() || title.length() > 40) {
            throw new IllegalArgumentException("Invalid online theme");
        }
    }

    public static OnlineTheme fromJson(JSONObject json) throws JSONException {
        try {
            return new OnlineTheme(json.getString("id"), json.getInt("version"), json.getString("title"));
        } catch (IllegalArgumentException error) {
            throw new JSONException("Invalid online theme");
        }
    }

    public JSONObject json() throws JSONException {
        return new JSONObject().put("id", id).put("version", version).put("title", title);
    }

    public enum Asset {
        PHONE_DAY("phone-day.webp", 256 * 1024, 1600),
        WATCH_DAY("watch-day.webp", 256 * 1024, 1600),
        WATCH_NIGHT("watch-night.webp", 256 * 1024, 1600),
        VELA_DAY("vela-day.png", 48 * 1024, 512),
        VELA_NIGHT("vela-night.png", 48 * 1024, 512);

        public final String filename;
        public final int maxBytes;
        public final int maxDimension;

        Asset(String filename, int maxBytes, int maxDimension) {
            this.filename = filename;
            this.maxBytes = maxBytes;
            this.maxDimension = maxDimension;
        }

        public String key() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }

        public static Asset fromKey(String key) {
            for (Asset asset : values()) if (asset.key().equals(key)) return asset;
            return null;
        }

        public static Asset phone(ThemeConfig.Variant variant) {
            return variant == ThemeConfig.Variant.DAY ? PHONE_DAY : WATCH_NIGHT;
        }

        public static Asset watch(ThemeConfig.Variant variant) {
            return variant == ThemeConfig.Variant.DAY ? WATCH_DAY : WATCH_NIGHT;
        }

        public static Set<Asset> watchPair() { return Set.of(WATCH_DAY, WATCH_NIGHT); }

        public static Set<Asset> velaPair() { return Set.of(VELA_DAY, VELA_NIGHT); }
    }
}
