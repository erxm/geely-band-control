package com.otrong.carcontrol.watch;

import android.content.Context;
import android.graphics.BitmapFactory;

import com.otrong.carcontrol.appearance.OnlineTheme;
import com.otrong.carcontrol.appearance.OnlineTheme.Asset;
import com.otrong.carcontrol.appearance.ThemeConfig;
import com.otrong.carcontrol.appearance.ThemeFiles;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Base64;
import java.util.List;

final class WatchThemeTransfer {
    static final String REQUEST = "theme_asset";
    private static final int CHUNK_CHARS = 1400;

    private final Context context;
    private ThemeConfig target;
    private StringBuilder chunks;
    private Asset role;
    private int index;
    private String hash;
    private int expectedLength;

    WatchThemeTransfer(Context context) {
        this.context = context;
    }

    boolean ready(OnlineTheme theme) {
        return nextMissing(theme) == null;
    }

    private Asset nextMissing(OnlineTheme theme) {
        for (Asset file : List.of(Asset.WATCH_DAY, Asset.WATCH_NIGHT)) {
            long length = ThemeFiles.asset(context, theme, file).length();
            if (length <= 0 || length > file.maxBytes) return file;
        }
        return null;
    }

    void offer(ThemeConfig received) {
        if (target == null || !target.online().equals(received.online())) {
            target = received;
            nextAsset();
        } else {
            target = received;
        }
    }

    private void nextAsset() {
        role = nextMissing(target.online());
        chunks = new StringBuilder();
        index = 0;
        hash = null;
        expectedLength = 0;
    }

    boolean pending() { return target != null && role != null; }

    void clear() {
        target = null;
        role = null;
        chunks = null;
    }

    JSONObject request(String id) throws JSONException {
        return new JSONObject().put("v", WatchProtocol.PROTOCOL).put("id", id).put("type", REQUEST)
                .put("themeId", target.online().id()).put("version", target.online().version())
                .put("role", role.key()).put("index", index);
    }

    ThemeConfig accept(JSONObject reply) throws IOException {
        if (!pending() || reply.optInt("v") != WatchProtocol.PROTOCOL
                || !"theme_asset_reply".equals(reply.optString("type")) || reply.optInt("index", -1) != index) {
            throw new IOException("Unexpected theme response");
        }
        int bytes = reply.optInt("bytes");
        String digest = reply.optString("sha256");
        if (bytes < 1 || bytes > role.maxBytes || !digest.matches("[0-9a-f]{64}")) {
            throw new IOException("Invalid theme descriptor");
        }
        if (index == 0) {
            expectedLength = bytes;
            hash = digest;
        }
        int chars = 4 * ((bytes + 2) / 3);
        int total = (chars + CHUNK_CHARS - 1) / CHUNK_CHARS;
        String slice = reply.optString("data");
        if (bytes != expectedLength || !digest.equals(hash) || reply.optInt("total") != total
                || slice.length() != Math.min(CHUNK_CHARS, chars - index * CHUNK_CHARS)) {
            throw new IOException("Invalid theme chunk");
        }
        chunks.append(slice);
        index++;
        if (index != total) return null;

        byte[] image = Base64.getDecoder().decode(chunks.toString());
        if (image.length != expectedLength || !ThemeFiles.sha256(image).equals(hash)) {
            throw new IOException("Theme checksum mismatch");
        }
        var imageInfo = new BitmapFactory.Options();
        imageInfo.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(image, 0, image.length, imageInfo);
        if (!"image/webp".equals(imageInfo.outMimeType) || imageInfo.outWidth < 1 || imageInfo.outHeight < 1
                || imageInfo.outWidth > role.maxDimension || imageInfo.outHeight > role.maxDimension) {
            throw new IOException("Invalid watch theme image");
        }
        ThemeFiles.write(ThemeFiles.asset(context, target.online(), role), image);
        nextAsset();
        return pending() ? null : target;
    }
}
