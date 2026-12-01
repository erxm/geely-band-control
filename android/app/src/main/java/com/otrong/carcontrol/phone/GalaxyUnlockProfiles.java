package com.otrong.carcontrol.phone;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** Local settings for choosing an unlock sensitivity by place and phone-local time. */
final class GalaxyUnlockProfiles {
    static final int DEFAULT_DBM = -75;
    static final int MIN_DBM = -79;
    static final int MAX_DBM = -55;
    static final int EVERY_DAY = 0x7f;
    static final double MAX_ACCURACY_METRES = 2_500;
    private static final double PLACE_RADIUS_METRES = 1_500;
    private static final String PROFILES = "galaxyUnlock.placeProfiles";
    private static final String FALLBACK = "galaxyUnlock.defaultDbm";
    private static final String FALLBACK_ENABLED = "galaxyUnlock.defaultEnabled";

    record Point(double latitude, double longitude, double accuracy) {
        boolean usable() {
            return Math.abs(latitude) <= 90 && Math.abs(longitude) <= 180
                    && accuracy > 0 && accuracy <= MAX_ACCURACY_METRES;
        }

        double metresTo(Point other) {
            double dLat = Math.toRadians(other.latitude - latitude);
            double dLon = Math.toRadians(other.longitude - longitude);
            double sinLat = Math.sin(dLat / 2);
            double sinLon = Math.sin(dLon / 2);
            double a = sinLat * sinLat + Math.cos(Math.toRadians(latitude))
                    * Math.cos(Math.toRadians(other.latitude)) * sinLon * sinLon;
            return 12_742_000 * Math.asin(Math.sqrt(Math.min(1, a)));
        }
    }

    record Period(int days, int startMinute, int endMinute) {
        boolean valid() {
            return days > 0 && days <= EVERY_DAY && startMinute >= 0 && startMinute < 1_440
                    && endMinute >= 0 && endMinute < 1_440 && startMinute != endMinute;
        }

        boolean includes(LocalDateTime time) {
            int minute = time.getHour() * 60 + time.getMinute();
            DayOfWeek today = time.getDayOfWeek();
            if (startMinute < endMinute) return includesDay(today) && minute >= startMinute && minute < endMinute;
            return (includesDay(today) && minute >= startMinute)
                    || (includesDay(today.minus(1)) && minute < endMinute);
        }

        private boolean includesDay(DayOfWeek day) { return (days & (1 << (day.getValue() - 1))) != 0; }
    }

    record Profile(String id, String name, Point point, int dbm, List<Period> periods, String nearbyAddress,
                   boolean enabled) {
        Profile {
            periods = List.copyOf(periods);
            nearbyAddress = nearbyAddress == null ? "" : nearbyAddress.trim();
        }

        boolean matches(Point location) {
            double radius = Math.max(PLACE_RADIUS_METRES, Math.max(point.accuracy(), location.accuracy()));
            return point.metresTo(location) <= radius;
        }

        Choice choice() { return new Choice(name, dbm, periods); }

        Profile withEnabled(boolean enabled) {
            return new Profile(id, name, point, dbm, periods, nearbyAddress, enabled);
        }
    }

    record Choice(String name, int dbm, List<Period> periods, boolean fallback) {
        Choice(String name, int dbm, List<Period> periods) { this(name, dbm, periods, false); }

        boolean activeAt(LocalDateTime time) { return activeDuring(periods, time); }
    }

    private static boolean activeDuring(List<Period> periods, LocalDateTime time) {
        return periods.isEmpty() || periods.stream().anyMatch(period -> period.includes(time));
    }

    private final SharedPreferences prefs;
    private final Map<String, Profile> profiles = new LinkedHashMap<>();
    private int defaultDbm;
    private boolean defaultEnabled;
    private long selectionRevision;

    GalaxyUnlockProfiles(SharedPreferences prefs) {
        this.prefs = prefs;
        defaultDbm = clamp(prefs.getInt(FALLBACK, DEFAULT_DBM));
        defaultEnabled = prefs.getBoolean(FALLBACK_ENABLED, true);
        try {
            JSONArray saved = new JSONArray(prefs.getString(PROFILES, "[]"));
            for (int index = 0; index < saved.length(); index++) {
                JSONObject entry = saved.optJSONObject(index);
                Profile profile = entry == null ? null : decode(entry);
                if (profile != null) profiles.put(profile.id(), profile);
            }
        } catch (JSONException invalid) {
            // Missing or unreadable settings fall back to the standard sensitivity.
        }
    }

    int defaultDbm() { return defaultDbm; }
    boolean defaultEnabled() { return defaultEnabled; }
    boolean canUnlockAt(LocalDateTime time) { return defaultEnabled || hasActivePlaces(time); }

    boolean hasActivePlaces(LocalDateTime time) {
        return hasActivePlaces(profiles.values(), time);
    }

    private static boolean hasActivePlaces(Iterable<Profile> profiles, LocalDateTime time) {
        for (Profile profile : profiles) {
            if (profile.enabled() && activeDuring(profile.periods(), time)) return true;
        }
        return false;
    }

    boolean hasEnabledPlaces() { return profiles.values().stream().anyMatch(Profile::enabled); }
    long selectionRevision() { return selectionRevision; }
    List<Profile> profiles() { return List.copyOf(profiles.values()); }

    void setDefaultEnabled(boolean enabled) {
        if (defaultEnabled == enabled) return;
        defaultEnabled = enabled;
        selectionRevision++;
        prefs.edit().putBoolean(FALLBACK_ENABLED, enabled).apply();
    }

    void setDefaultDbm(int dbm) {
        if (defaultDbm == clamp(dbm)) return;
        defaultDbm = clamp(dbm);
        if (defaultEnabled) selectionRevision++;
        prefs.edit().putInt(FALLBACK, defaultDbm).apply();
    }

    void save(Profile profile) {
        Profile previous = profiles.put(profile.id(), profile);
        if (Objects.equals(previous, profile)) return;
        if (profile.enabled() || previous != null && previous.enabled()) selectionRevision++;
        persist();
    }

    void setEnabled(String id, boolean enabled) {
        Profile profile = profiles.get(id);
        if (profile == null || profile.enabled() == enabled) return;
        save(profile.withEnabled(enabled));
    }

    void remove(String id) {
        Profile removed = profiles.remove(id);
        if (removed == null) return;
        persist();
        if (removed.enabled()) selectionRevision++;
    }

    Instant nextWindowChange(ZonedDateTime now) {
        return defaultEnabled ? null : nextWindowChange(profiles(), now);
    }

    static Instant nextWindowChange(List<Profile> profiles, ZonedDateTime now) {
        List<Profile> enabled = profiles.stream().filter(Profile::enabled).collect(Collectors.toList());
        if (enabled.isEmpty() || enabled.stream().anyMatch(profile -> profile.periods().isEmpty())) return null;
        Instant after = now.toInstant();
        ZoneRules zone = now.getZone().getRules();
        TreeSet<Instant> boundaries = new TreeSet<>();
        for (int day = -1; day <= 7; day++) {
            LocalDate date = now.toLocalDate().plusDays(day);
            for (Profile profile : enabled) {
                for (Period period : profile.periods()) {
                    if (!period.includesDay(date.getDayOfWeek())) continue;
                    addBoundary(boundaries, zone, date.atStartOfDay().plusMinutes(period.startMinute()));
                    LocalDate end = period.endMinute() < period.startMinute() ? date.plusDays(1) : date;
                    addBoundary(boundaries, zone, end.atStartOfDay().plusMinutes(period.endMinute()));
                }
            }
        }
        var transition = zone.nextTransition(after);
        if (transition != null && !transition.getDateTimeBefore().toLocalDate().isAfter(now.toLocalDate().plusDays(8))) {
            boundaries.add(transition.getInstant());
        }
        for (Instant boundary : boundaries.tailSet(after, false)) {
            LocalDateTime before = LocalDateTime.ofInstant(boundary.minusNanos(1), now.getZone());
            LocalDateTime at = LocalDateTime.ofInstant(boundary, now.getZone());
            if (hasActivePlaces(enabled, before) != hasActivePlaces(enabled, at)) return boundary;
        }
        return null;
    }

    private static void addBoundary(TreeSet<Instant> boundaries, ZoneRules zone, LocalDateTime time) {
        for (var offset : zone.getValidOffsets(time)) boundaries.add(time.toInstant(offset));
    }

    Choice choose(Point location, LocalDateTime time) {
        return choose(profiles.values(), defaultEnabled ? fallback(defaultDbm) : null, location, time);
    }

    static Choice choose(Iterable<Profile> profiles, Choice fallback, Point location, LocalDateTime time) {
        if (location == null || !location.usable()) return fallback;
        Choice match = null;
        for (Profile profile : profiles) {
            if (!profile.enabled()) continue;
            Choice choice = profile.choice();
            if (!choice.activeAt(time) || !profile.matches(location)) continue;
            if (match != null) return fallback;
            match = choice;
        }
        return match == null ? fallback : match;
    }

    static Choice fallback(int dbm) { return new Choice("其他地点", clamp(dbm), List.of(), true); }

    static int clamp(int dbm) { return Math.max(MIN_DBM, Math.min(MAX_DBM, dbm)); }

    private void persist() {
        JSONArray saved = new JSONArray();
        for (Profile profile : profiles.values()) {
            try {
                saved.put(encode(profile));
            } catch (JSONException invalid) {
                throw new IllegalArgumentException("Invalid unlock profile", invalid);
            }
        }
        prefs.edit().putString(PROFILES, saved.toString()).apply();
    }

    static JSONObject encode(Profile profile) throws JSONException {
        JSONArray periods = new JSONArray();
        for (Period p : profile.periods()) {
            periods.put(new JSONObject().put("days", p.days()).put("start", p.startMinute()).put("end", p.endMinute()));
        }
        return new JSONObject().put("id", profile.id()).put("name", profile.name())
                .put("lat", profile.point().latitude()).put("lon", profile.point().longitude())
                .put("accuracy", profile.point().accuracy()).put("dbm", profile.dbm()).put("periods", periods)
                .put("nearbyAddress", profile.nearbyAddress()).put("enabled", profile.enabled());
    }

    static Profile decode(JSONObject entry) {
        String id = entry.optString("id");
        String name = entry.optString("name").trim();
        Point point = new Point(entry.optDouble("lat"), entry.optDouble("lon"), entry.optDouble("accuracy"));
        if (id.isEmpty() || name.isEmpty() || !point.usable()) return null;
        List<Period> periods = new ArrayList<>();
        JSONArray stored = entry.optJSONArray("periods");
        if (stored != null) {
            for (int index = 0; index < stored.length(); index++) {
                JSONObject item = stored.optJSONObject(index);
                if (item == null) return null;
                Period period = new Period(item.optInt("days", 0), item.optInt("start", -1), item.optInt("end", -1));
                if (!period.valid()) return null;
                periods.add(period);
            }
        }
        return new Profile(id, name, point, clamp(entry.optInt("dbm", DEFAULT_DBM)), periods,
                entry.optString("nearbyAddress", ""), entry.optBoolean("enabled", true));
    }
}
