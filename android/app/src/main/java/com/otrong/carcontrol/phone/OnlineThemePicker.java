package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.OnlineTheme;
import com.otrong.carcontrol.appearance.OnlineTheme.Asset;
import com.otrong.carcontrol.appearance.ThemeArtwork;
import com.otrong.carcontrol.appearance.ThemeDialogs;
import com.otrong.carcontrol.appearance.ThemeFiles;

import java.util.concurrent.Callable;
import java.util.function.Consumer;

final class OnlineThemePicker {
    private final Activity activity;
    private final ThemeDialogs dialogs;
    private final OnlineThemes library;

    OnlineThemePicker(Activity activity, ThemeDialogs dialogs) {
        this.activity = activity;
        this.dialogs = dialogs;
        library = new OnlineThemes(activity);
    }

    void open(boolean wearable, Consumer<OnlineTheme> apply) {
        load("正在读取主题…", library::list, result -> {
            if (result.options().isEmpty()) {
                dialogs.builder().setTitle("在线主题")
                        .setMessage(result.online() ? "暂无上线主题。" : "暂时无法访问主题库，请稍后重试。")
                        .setPositiveButton("返回", null).show();
                return;
            }
            String[] labels = result.options().stream().map(option -> option.entry().theme().title()
                    + " · v" + option.entry().theme().version()
                    + (option.downloaded() ? " · 已下载" : "")).toArray(String[]::new);
            dialogs.builder().setTitle(result.online() ? "在线主题" : "已下载主题")
                    .setItems(labels, (dialog, index) -> {
                        var option = result.options().get(index);
                        if (option.downloaded()) preview(option.entry().theme(), wearable, apply);
                        else load("正在下载主题…", () -> {
                            library.download(option.entry());
                            return option.entry().theme();
                        }, theme -> preview(theme, wearable, apply));
                    }).setNegativeButton("返回", null).show();
        });
    }

    private void preview(OnlineTheme theme, boolean wearable, Consumer<OnlineTheme> apply) {
        var row = new LinearLayout(dialogs.context());
        int gap = Math.round(8 * activity.getResources().getDisplayMetrics().density);
        row.setPadding(2 * gap, gap, 2 * gap, gap);
        addPreview(row, theme, wearable ? Asset.WATCH_DAY : Asset.PHONE_DAY, "日景", 0);
        addPreview(row, theme, Asset.WATCH_NIGHT, "夜景", gap);
        dialogs.builder().setTitle(theme.title() + " · v" + theme.version())
                .setView(row)
                .setNegativeButton("返回", (dialog, which) -> open(wearable, apply))
                .setPositiveButton("应用", (dialog, which) -> apply.accept(theme)).show();
    }

    private void addPreview(LinearLayout row, OnlineTheme theme, Asset role, String label, int gap) {
        var frame = new FrameLayout(row.getContext());
        var image = new ImageView(row.getContext());
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setContentDescription(theme.title() + " " + label);
        ThemeArtwork.show(image, ThemeFiles.asset(activity, theme, role), Color.TRANSPARENT, 2);
        frame.addView(image, new FrameLayout.LayoutParams(-1, -1));
        var caption = new TextView(row.getContext());
        caption.setGravity(Gravity.CENTER);
        caption.setTextColor(Color.WHITE);
        caption.setBackgroundColor(0xa0131720);
        caption.setText(label);
        frame.addView(caption, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        var params = new LinearLayout.LayoutParams(0,
                Math.round(137 * activity.getResources().getDisplayMetrics().density), 1f);
        params.setMarginStart(gap);
        row.addView(frame, params);
    }

    private <T> void load(String message, Callable<T> operation, Consumer<T> success) {
        AlertDialog loading = dialogs.builder().setMessage(message).setNegativeButton("取消", null).show();
        new Thread(() -> {
            try {
                T result = operation.call();
                activity.runOnUiThread(() -> {
                    if (!loading.isShowing() || activity.isFinishing() || activity.isDestroyed()) return;
                    loading.dismiss();
                    success.accept(result);
                });
            } catch (Exception error) {
                activity.runOnUiThread(() -> {
                    if (!loading.isShowing() || activity.isFinishing() || activity.isDestroyed()) return;
                    loading.dismiss();
                    Toast.makeText(activity, "主题下载失败，请稍后重试", Toast.LENGTH_SHORT).show();
                });
            }
        }, "online-theme").start();
    }
}
