package com.otrong.carcontrol.appearance;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public final class ThemeFiles {
    private ThemeFiles() {}

    public static File root(Context context) {
        return new File(context.getFilesDir(), "online-themes");
    }

    public static File directory(Context context, OnlineTheme theme) {
        return new File(new File(root(context), theme.id()), "v" + theme.version());
    }

    public static File asset(Context context, OnlineTheme theme, OnlineTheme.Asset asset) {
        return new File(directory(context, theme), asset.filename);
    }

    public static void write(File target, byte[] bytes) throws IOException {
        var path = target.toPath();
        Files.createDirectories(path.getParent());
        var temporary = Files.createTempFile(path.getParent(), "theme-", ".part");
        try {
            Files.write(temporary, bytes);
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            char[] hex = "0123456789abcdef".toCharArray();
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                result.append(hex[(value & 0xff) >>> 4]).append(hex[value & 15]);
            }
            return result.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
