package com.otrong.carcontrol.phone;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import com.otrong.carcontrol.appearance.OnlineTheme;
import com.otrong.carcontrol.appearance.OnlineTheme.Asset;
import com.otrong.carcontrol.appearance.ThemeFiles;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class OnlineThemes {
    private static final int CATALOG_LIMIT = 128 * 1024;
    private static final String INDEX = "theme.json";

    private final Context context;
    private final URI catalog;

    OnlineThemes(Context context) {
        this(context, URI.create(BuildConfig.THEME_CATALOG_URL));
    }

    OnlineThemes(Context context, URI catalog) {
        this.context = context.getApplicationContext();
        this.catalog = catalog;
    }

    record Resource(String path, String sha256, int bytes, int width, int height) {}
    record Entry(OnlineTheme theme, Map<Asset, Resource> assets, JSONObject source) {}
    record Option(Entry entry, boolean downloaded, boolean updateAvailable) {}
    record Library(List<Option> options, boolean online) {}

    Library list() {
        var installed = new LinkedHashMap<OnlineTheme, Entry>();
        var recent = new LinkedHashMap<String, Entry>();
        for (Entry entry : saved()) {
            OnlineTheme theme = entry.theme();
            installed.put(theme, entry);
            Entry prior = recent.get(theme.id());
            if (prior == null || prior.theme().version() < theme.version()) recent.put(theme.id(), entry);
        }
        var options = new ArrayList<Option>();
        boolean online = false;
        try {
            for (Entry remote : readCatalog(fetch(catalog, CATALOG_LIMIT, false))) {
                OnlineTheme theme = remote.theme();
                Entry prior = recent.remove(theme.id());
                boolean downloaded = installed.containsKey(theme);
                options.add(new Option(remote, downloaded,
                        !downloaded && prior != null && prior.theme().version() < theme.version()));
            }
            online = true;
        } catch (IOException | JSONException ignored) {
            // The local library remains available during an outage.
        }
        for (Entry entry : recent.values()) options.add(new Option(entry, true, false));
        return new Library(List.copyOf(options), online);
    }

    Bitmap preview(Entry entry, Asset role) throws IOException {
        var resource = entry.assets().get(role);
        byte[] image = readAsset(entry, role, resource);
        var options = new BitmapFactory.Options();
        int maxDimension = Math.max(resource.width(), resource.height());
        options.inSampleSize = 1;
        while (maxDimension / (2 * options.inSampleSize) >= 360) options.inSampleSize *= 2;
        Bitmap preview = BitmapFactory.decodeByteArray(image, 0, image.length, options);
        if (preview == null) throw new IOException("Unable to decode theme preview");
        return preview;
    }

    void download(Entry entry) throws IOException {
        for (var item : entry.assets().entrySet()) {
            Asset role = item.getKey();
            Resource resource = item.getValue();
            File target = ThemeFiles.asset(context, entry.theme(), role);
            if (verifiedLocal(target, resource) != null) continue;
            ThemeFiles.write(target, fetchAsset(role, resource));
        }
        ThemeFiles.write(index(entry.theme()), entry.source().toString().getBytes(StandardCharsets.UTF_8));
    }

    private byte[] readAsset(Entry entry, Asset role, Resource resource) throws IOException {
        byte[] local = verifiedLocal(ThemeFiles.asset(context, entry.theme(), role), resource);
        return local == null ? fetchAsset(role, resource) : local;
    }

    private byte[] fetchAsset(Asset role, Resource resource) throws IOException {
        byte[] data = fetch(catalog.resolve(resource.path()), resource.bytes(), true);
        if (!matches(data, resource)) throw new IOException("Theme checksum mismatch");
        var options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, options);
        String mime = role.filename.endsWith(".png") ? "image/png" : "image/webp";
        if (options.outWidth != resource.width() || options.outHeight != resource.height()
                || !mime.equals(options.outMimeType)) throw new IOException("Invalid theme image");
        return data;
    }

    Entry installed(OnlineTheme theme) {
        try {
            File index = index(theme);
            if (!index.isFile() || index.length() > CATALOG_LIMIT) return null;
            Entry entry = parseEntry(new JSONObject(new String(Files.readAllBytes(index.toPath()), StandardCharsets.UTF_8)));
            if (!entry.theme().equals(theme)) return null;
            for (var asset : entry.assets().entrySet()) {
                File file = ThemeFiles.asset(context, theme, asset.getKey());
                if (file.length() != asset.getValue().bytes()) return null;
            }
            return entry;
        } catch (IOException | JSONException ignored) {
            return null;
        }
    }

    private List<Entry> saved() {
        var entries = new ArrayList<Entry>();
        File[] themes = ThemeFiles.root(context).listFiles(File::isDirectory);
        if (themes == null) return entries;
        for (File theme : themes) {
            File[] versions = theme.listFiles(File::isDirectory);
            if (versions == null) continue;
            for (File version : versions) {
                try {
                    File index = new File(version, INDEX);
                    if (!index.isFile() || index.length() > CATALOG_LIMIT) continue;
                    Entry entry = installed(OnlineTheme.fromJson(new JSONObject(new String(Files.readAllBytes(index.toPath()), StandardCharsets.UTF_8))));
                    if (entry != null) entries.add(entry);
                } catch (IOException | JSONException ignored) {
                    // Ignore incomplete or invalid downloads.
                }
            }
        }
        return entries;
    }

    List<OnlineTheme> downloaded() {
        var latest = new LinkedHashMap<String, OnlineTheme>();
        for (Entry entry : saved()) {
            OnlineTheme theme = entry.theme();
            latest.merge(theme.id(), theme, (a, b) -> a.version() >= b.version() ? a : b);
        }
        var choices = new ArrayList<>(latest.values());
        choices.sort(java.util.Comparator.comparing(OnlineTheme::title));
        return choices;
    }

    private File index(OnlineTheme theme) {
        return new File(ThemeFiles.directory(context, theme), INDEX);
    }

    static List<Entry> readCatalog(byte[] bytes) throws JSONException {
        var json = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        JSONArray themes = json.getJSONArray("themes");
        if (json.getInt("schema") != 1 || themes.length() > 64) throw new JSONException("Invalid theme catalog");
        var entries = new LinkedHashMap<String, Entry>();
        for (int i = 0; i < themes.length(); i++) {
            Entry entry = parseEntry(themes.getJSONObject(i));
            if (entries.putIfAbsent(entry.theme().id(), entry) != null) {
                throw new JSONException("Duplicate theme ID");
            }
        }
        return List.copyOf(entries.values());
    }

    private static Entry parseEntry(JSONObject json) throws JSONException {
        OnlineTheme theme = OnlineTheme.fromJson(json);
        var assets = new EnumMap<Asset, Resource>(Asset.class);
        JSONObject input = json.getJSONObject("assets");
        for (Asset role : Asset.values()) {
            JSONObject item = input.getJSONObject(role.key());
            Resource asset = new Resource(item.getString("path"), item.getString("sha256"),
                    item.getInt("bytes"), item.getInt("width"), item.getInt("height"));
            String path = "/themes/assets/" + theme.id() + "/v" + theme.version() + "/" + role.filename;
            if (!path.equals(asset.path()) || !asset.sha256().matches("[0-9a-f]{64}")
                    || asset.bytes() < 1 || asset.bytes() > role.maxBytes
                    || asset.width() < 1 || asset.width() > role.maxDimension
                    || asset.height() < 1 || asset.height() > role.maxDimension) {
                throw new JSONException("Invalid theme resource");
            }
            assets.put(role, asset);
        }
        return new Entry(theme, Map.copyOf(assets), json);
    }

    private static byte[] fetch(URI uri, int limit, boolean immutable) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setUseCaches(immutable);
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(6000);
        connection.setInstanceFollowRedirects(false);
        try {
            if (connection.getResponseCode() != 200) throw new IOException("Theme service unavailable");
            try (var input = connection.getInputStream()) {
                var output = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int count; (count = input.read(buffer)) != -1;) {
                    if (output.size() + count > limit) throw new IOException("Theme file is too large");
                    output.write(buffer, 0, count);
                }
                return output.toByteArray();
            }
        } finally {
            connection.disconnect();
        }
    }

    private static byte[] verifiedLocal(File file, Resource resource) throws IOException {
        if (!file.isFile() || file.length() != resource.bytes()) return null;
        byte[] bytes = Files.readAllBytes(file.toPath());
        return matches(bytes, resource) ? bytes : null;
    }

    private static boolean matches(byte[] bytes, Resource resource) {
        return bytes.length == resource.bytes() && ThemeFiles.sha256(bytes).equals(resource.sha256());
    }
}
