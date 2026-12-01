package com.otrong.carcontrol.appearance;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PorterDuff;
import android.widget.ImageView;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;

public final class ThemeArtwork {
    private ThemeArtwork() {}

    public static boolean show(ImageView view, String asset, int shade) {
        return show(view, asset, shade, 2);
    }

    public static boolean show(ImageView view, String asset, int shade, int sampleSize) {
        if (!asset.equals(view.getTag())) {
            Bitmap bitmap = decode(view.getContext().getAssets(), asset, sampleSize);
            if (bitmap == null) view.setImageDrawable(null);
            else view.setImageBitmap(bitmap);
            view.setTag(asset);
        }
        view.setColorFilter(shade, PorterDuff.Mode.SRC_ATOP);
        return view.getDrawable() != null;
    }

    public static boolean show(ImageView view, File file, int shade, int sampleSize) {
        if (!file.equals(view.getTag())) {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sampleSize;
            Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
            view.setImageBitmap(bitmap);
            view.setTag(bitmap == null ? null : file);
        }
        view.setColorFilter(shade, PorterDuff.Mode.SRC_ATOP);
        return view.getDrawable() != null;
    }

    static Bitmap decode(AssetManager assets, String asset, int sampleSize) {
        if (asset.isEmpty()) return null;
        try (InputStream image = assets.open(asset)) {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sampleSize;
            return BitmapFactory.decodeStream(image, null, options);
        } catch (IOException ignored) {
            return null;
        }
    }
}
