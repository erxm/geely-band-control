package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import java.util.List;

/** Retains the v0.3.8 storage and scopes the new voice opt-in to a brand. */
final class ModuleSettings {
    private static final String BRAND = "brand";
    private static final String MI_HOME_ENABLED = "miHomeVoiceEnabled";
    private static final String WEAR_ENABLED = "wearServiceEnabled";
    private static final String WEAR_MODE = "wearCommunicationMode";

    enum WearMode {
        VELA("小米运动健康（Vela）", ModuleRegistry.Wear.VELA),
        WATCH("Watch 蓝牙直连", ModuleRegistry.Wear.SPP),
        BOTH("两种设备都用", ModuleRegistry.Wear.VELA, ModuleRegistry.Wear.SPP);

        final String label;
        final List<ModuleRegistry.Wear> transports;

        WearMode(String label, ModuleRegistry.Wear... transports) {
            this.label = label;
            this.transports = List.of(transports);
        }
    }
    private final SharedPreferences prefs;

    ModuleSettings(SharedPreferences prefs) {
        this.prefs = prefs;
        if (!prefs.contains(BRAND) && prefs.contains(BrandConfig.GALAXY.cardsKey)) {
            prefs.edit().putString(BRAND, BrandConfig.Brand.GALAXY.name()).apply();
        }
    }

    BrandConfig brand() { return BrandConfig.fromId(prefs.getString(BRAND, "")); }
    boolean hasBrand() { return prefs.contains(BRAND); }

    void selectBrand(BrandConfig brand, boolean switching) {
        var change = prefs.edit().putString(BRAND, brand.brand.name());
        if (switching) change.putBoolean(MI_HOME_ENABLED, false);
        change.apply();
    }

    private static String voiceKey(ModuleRegistry.Voice source, BrandConfig brand) {
        // The legacy switch is always for the selected brand and resets on a switch.
        return source == ModuleRegistry.Voice.MI_HOME ? MI_HOME_ENABLED : "voice.oppo." + brand.brand.name();
    }

    boolean voiceEnabled(ModuleRegistry.Voice source, BrandConfig brand) {
        return hasBrand() && brand == brand() && prefs.getBoolean(voiceKey(source, brand), false);
    }

    void setVoiceEnabled(ModuleRegistry.Voice source, BrandConfig brand, boolean enabled) {
        if (hasBrand() && brand == brand()) prefs.edit().putBoolean(voiceKey(source, brand), enabled).apply();
    }

    boolean hasWearMode() { return prefs.contains(WEAR_MODE); }

    WearMode wearMode() {
        String saved = prefs.getString(WEAR_MODE, "");
        for (WearMode mode : WearMode.values()) {
            if (mode.name().equals(saved)) return mode;
        }
        // A service already enabled before this setting existed covered both device types.
        return WearMode.BOTH;
    }

    void setWearMode(WearMode mode) { prefs.edit().putString(WEAR_MODE, mode.name()).apply(); }

    boolean wearEnabled() { return prefs.getBoolean(WEAR_ENABLED, false); }

    void setWearEnabled(boolean enabled) {
        if (wearEnabled() != enabled) prefs.edit().putBoolean(WEAR_ENABLED, enabled).apply();
    }
}
