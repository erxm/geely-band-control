package com.otrong.carcontrol.phone;

import android.content.Context;

import com.otrong.carcontrol.appearance.OnlineTheme.Asset;
import com.otrong.carcontrol.appearance.ThemeConfig;
import com.otrong.carcontrol.appearance.ThemeFiles;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Exercises the installed phone app against a live theme preview from a fixed APK. */
final class OnlineThemeSmoke {
    private OnlineThemeSmoke() {}

    static String exercise(Context context, String themeId, int count) throws Exception {
        var library = new OnlineThemes(context);
        var catalog = library.list();
        if (!catalog.online() || catalog.options().size() != count) throw new AssertionError("Unexpected theme catalog");
        var entry = catalog.options().stream().map(OnlineThemes.Option::entry)
                .filter(item -> item.theme().id().equals(themeId)).findFirst().orElseThrow();
        boolean downloadedBeforePreview = library.installed(entry.theme()) != null;
        for (Asset role : new Asset[]{Asset.PHONE_DAY, Asset.WATCH_DAY, Asset.WATCH_NIGHT}) {
            var image = library.preview(entry, role);
            if (image.getWidth() == 0 || image.getHeight() == 0) throw new AssertionError("Missing preview " + role);
            image.recycle();
        }
        if (downloadedBeforePreview != (library.installed(entry.theme()) != null)) {
            throw new AssertionError("Preview changed the downloaded library");
        }
        library.download(entry);
        if (library.installed(entry.theme()) == null) throw new AssertionError("Theme was not committed");
        var picker = ThemeConfig.CLASSIC.withOnline(entry.theme());
        var fixture = new JSONObject().put("theme", picker.json()).put("assets", new JSONObject());
        var replyService = new ThemeAssetReplies(context);
        for (Asset role : new Asset[]{Asset.WATCH_DAY, Asset.WATCH_NIGHT, Asset.VELA_DAY, Asset.VELA_NIGHT}) {
            var frames = new JSONArray();
            int total = 1;
            for (int index = 0; index < total; index++) {
                var request = new JSONObject().put("v", 1).put("type", "theme_asset").put("id", "qa_" + String.format(java.util.Locale.ROOT, "%04d", index))
                        .put("themeId", themeId).put("version", entry.theme().version())
                        .put("role", role.key()).put("index", index);
                BandMessage decoded = Objects.requireNonNull(BandMessage.decode(request.toString().getBytes(StandardCharsets.UTF_8)));
                JSONObject reply = replyService.reply(decoded, entry.theme(), role == Asset.VELA_DAY || role == Asset.VELA_NIGHT);
                total = reply.getInt("total");
                if (total < 1 || reply.toString().getBytes(StandardCharsets.UTF_8).length > BandMessage.MAX_BYTES
                        || !reply.getString("sha256").equals(entry.assets().get(role).sha256())) {
                    throw new AssertionError("Invalid phone chunks for " + role);
                }
                frames.put(reply);
            }
            fixture.getJSONObject("assets").put(role.key(), frames);
        }
        ThemeFiles.write(new File(context.getFilesDir(), "theme-qa-wire.json"),
                fixture.toString().getBytes(StandardCharsets.UTF_8));
        return "PASS catalog " + count + ", downloaded " + themeId + ", generated Watch and Vela theme frames";
    }
}
