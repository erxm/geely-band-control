package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public final class ModuleSettingsTest {
    private final Map<String, Object> saved = new HashMap<>();

    @Test public void migratesGalaxySelectionAndKeepsExistingVoiceAndWearOptions() {
        saved.put("widgetCards", "existing card IDs");
        saved.put("miHomeVoiceEnabled", true);
        saved.put("wearServiceEnabled", true);
        saved.put("confirm.GALAXY.lock.wearable", false);
        ModuleSettings settings = new ModuleSettings(preferences());
        assertEquals("GALAXY", saved.get("brand"));
        assertSame(BrandConfig.GALAXY, settings.brand());
        assertEquals("existing card IDs", saved.get("widgetCards"));
        assertEquals(false, saved.get("confirm.GALAXY.lock.wearable"));
        assertTrue(settings.voiceEnabled(ModuleRegistry.Voice.MI_HOME, settings.brand()));
        assertFalse(settings.voiceEnabled(ModuleRegistry.Voice.OPPO, settings.brand()));
        assertTrue(settings.wearEnabled());

        settings.setWearEnabled(false);
        assertFalse(new ModuleSettings(preferences()).wearEnabled());
    }

    @Test public void selectingAnotherBrandClearsMiHomeAndUsesThatBrandsOppoConsent() {
        ModuleSettings settings = new ModuleSettings(preferences());
        assertFalse(settings.hasBrand());
        settings.setVoiceEnabled(ModuleRegistry.Voice.OPPO, BrandConfig.GALAXY, true);
        settings.selectBrand(BrandConfig.GALAXY, false);
        assertFalse(settings.voiceEnabled(ModuleRegistry.Voice.OPPO, BrandConfig.GALAXY));
        settings.setVoiceEnabled(ModuleRegistry.Voice.OPPO, BrandConfig.GALAXY, true);
        settings.setVoiceEnabled(ModuleRegistry.Voice.MI_HOME, BrandConfig.GALAXY, true);
        assertFalse(settings.voiceEnabled(ModuleRegistry.Voice.MI_HOME, BrandConfig.GEELY));
        settings.selectBrand(BrandConfig.GEELY, true);
        assertFalse(settings.voiceEnabled(ModuleRegistry.Voice.MI_HOME, settings.brand()));
        assertFalse(settings.voiceEnabled(ModuleRegistry.Voice.OPPO, settings.brand()));
        settings.selectBrand(BrandConfig.GALAXY, true);
        assertTrue(settings.voiceEnabled(ModuleRegistry.Voice.OPPO, settings.brand()));
    }

    private SharedPreferences preferences() {
        return (SharedPreferences) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "contains" -> saved.containsKey(args[0]);
                    case "getString", "getBoolean" -> saved.getOrDefault(args[0], args[1]);
                    case "edit" -> editor();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private SharedPreferences.Editor editor() {
        Map<String, Object> changes = new HashMap<>();
        return (SharedPreferences.Editor) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "putString", "putBoolean" -> {
                        changes.put((String) args[0], args[1]);
                        yield proxy;
                    }
                    case "apply" -> {
                        saved.putAll(changes);
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
