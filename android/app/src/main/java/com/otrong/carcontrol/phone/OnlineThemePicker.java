package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.otrong.carcontrol.appearance.OnlineTheme;
import com.otrong.carcontrol.appearance.OnlineTheme.Asset;
import com.otrong.carcontrol.appearance.ThemeDialogs;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BiConsumer;

final class OnlineThemePicker {
    private final Activity activity;
    private final ThemeDialogs dialogs;
    private final OnlineThemes library;
    private final ExecutorService previews = Executors.newFixedThreadPool(3);
    private final LruCache<OnlineTheme, Preview> cached = new LruCache<>(12 * 1024 * 1024) {
        @Override protected int sizeOf(OnlineTheme key, Preview value) {
            return value.day().getAllocationByteCount() + value.night().getAllocationByteCount();
        }
    };
    private AlertDialog gallery;

    private record Preview(Bitmap day, Bitmap night) {}

    OnlineThemePicker(Activity activity, ThemeDialogs dialogs) {
        this.activity = activity;
        this.dialogs = dialogs;
        library = new OnlineThemes(activity);
    }

    void open(boolean wearable, OnlineTheme selected, Runnable back, BiConsumer<OnlineTheme, Boolean> apply) {
        AlertDialog loading = dialogs.builder().setTitle("在线主题").setMessage("正在读取主题…")
                .setNegativeButton("返回", (dialog, which) -> back.run()).show();
        previews.execute(() -> {
            var result = library.list();
            activity.runOnUiThread(() -> {
                if (!visible(loading)) {
                    previews.shutdownNow();
                    return;
                }
                loading.dismiss();
                if (result.options().isEmpty()) {
                    previews.shutdownNow();
                    dialogs.builder().setTitle("在线主题")
                            .setMessage(result.online() ? "暂无上线主题。" : "暂时无法访问主题库，请稍后重试。")
                            .setPositiveButton("返回", (dialog, which) -> back.run()).show();
                    return;
                }
                showGallery(result, wearable, selected, back, apply);
            });
        });
    }

    private void showGallery(OnlineThemes.Library result, boolean wearable, OnlineTheme selected,
                             Runnable back, BiConsumer<OnlineTheme, Boolean> apply) {
        List<OnlineThemes.Option> options = result.options();
        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return options.size(); }
            @Override public OnlineThemes.Option getItem(int position) { return options.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                PreviewRow row = recycled instanceof PreviewRow prior ? prior : new PreviewRow(wearable);
                var option = getItem(position);
                row.bind(option, selected, () -> choose(option, wearable, apply));
                return row;
            }
        };
        String scope = wearable ? "穿戴在线主题" : "手机在线主题";
        gallery = dialogs.builder().setTitle(result.online() ? scope : "已下载主题")
                .setAdapter(adapter, null)
                .setNegativeButton("返回", (dialog, which) -> back.run()).show();
        gallery.setOnDismissListener(ignored -> previews.shutdownNow());
    }

    private void choose(OnlineThemes.Option option, boolean wearable, BiConsumer<OnlineTheme, Boolean> apply) {
        OnlineTheme theme = option.entry().theme();
        if (wearable) {
            download(option, true, apply);
            return;
        }
        dialogs.builder().setTitle(theme.title())
                .setItems(new String[]{"仅应用到手机", "同时应用到手机和穿戴"},
                        (dialog, index) -> download(option, index == 1, apply))
                .setNegativeButton("返回", null).show();
    }

    private void download(OnlineThemes.Option option, boolean syncWearable, BiConsumer<OnlineTheme, Boolean> apply) {
        String message = option.downloaded() ? "正在应用主题…" : "正在下载主题…";
        AlertDialog downloading = dialogs.builder().setMessage(message).setNegativeButton("取消", null).show();
        new Thread(() -> {
            try {
                library.download(option.entry());
                activity.runOnUiThread(() -> {
                    if (!visible(downloading)) return;
                    downloading.dismiss();
                    if (!visible(gallery)) return;
                    gallery.dismiss();
                    apply.accept(option.entry().theme(), syncWearable);
                });
            } catch (IOException error) {
                activity.runOnUiThread(() -> {
                    if (!visible(downloading)) return;
                    downloading.dismiss();
                    dialogs.builder().setTitle("主题下载失败")
                            .setMessage("请检查网络后重试，当前主题仍可使用。")
                            .setPositiveButton("重试", (dialog, which) -> download(option, syncWearable, apply))
                            .setNegativeButton("返回", null).show();
                });
            }
        }, "online-theme-download").start();
    }

    private boolean visible(AlertDialog dialog) {
        return dialog != null && dialog.isShowing() && !activity.isFinishing() && !activity.isDestroyed();
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private final class PreviewRow extends LinearLayout {
        private final boolean wearable;
        private final TextView title;
        private final TextView subtitle;
        private final Button action;
        private final ImageView day;
        private final ImageView night;
        private OnlineThemes.Option bound;
        private Future<?> task;

        PreviewRow(boolean wearable) {
            super(dialogs.context());
            this.wearable = wearable;
            var palette = dialogs.palette();
            setOrientation(VERTICAL);
            setPadding(dp(18), dp(12), dp(18), dp(13));
            var header = new LinearLayout(getContext());
            header.setGravity(Gravity.CENTER_VERTICAL);
            var heading = new LinearLayout(getContext());
            heading.setOrientation(VERTICAL);
            title = new TextView(getContext());
            title.setTextSize(17);
            title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            title.setTextColor(palette.ink());
            subtitle = new TextView(getContext());
            subtitle.setTextSize(12);
            subtitle.setTextColor(palette.muted());
            heading.addView(title);
            heading.addView(subtitle);
            header.addView(heading, new LayoutParams(0, -2, 1));
            action = new Button(getContext());
            dialogs.styleField(action);
            action.setAllCaps(false);
            action.setGravity(Gravity.CENTER);
            header.addView(action, new LayoutParams(-2, -2));
            addView(header, new LayoutParams(-1, -2));

            var pair = new LinearLayout(getContext());
            var spacing = new LayoutParams(-1, -2);
            spacing.topMargin = dp(8);
            day = imagePane(pair, "日景", 0);
            night = imagePane(pair, "夜景", 8);
            addView(pair, spacing);
        }

        private ImageView imagePane(LinearLayout pair, String label, int gap) {
            var frame = new FrameLayout(getContext());
            frame.setBackgroundColor(dialogs.palette().control());
            var image = new ImageView(getContext());
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            frame.addView(image, new FrameLayout.LayoutParams(-1, -1));
            var caption = new TextView(getContext());
            caption.setGravity(Gravity.CENTER);
            caption.setTextColor(Color.WHITE);
            caption.setBackgroundColor(0xbb131720);
            caption.setText(label);
            caption.setTextSize(12);
            caption.setPadding(0, dp(4), 0, dp(4));
            frame.addView(caption, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
            var layout = new LayoutParams(0, dp(wearable ? 127 : 156), 1f);
            layout.setMarginStart(dp(gap));
            pair.addView(frame, layout);
            return image;
        }

        void bind(OnlineThemes.Option option, OnlineTheme selected, Runnable onApply) {
            if (option.equals(bound)) return;
            if (task != null) task.cancel(true);
            bound = option;
            OnlineTheme theme = option.entry().theme();
            title.setText(theme.title());
            day.setContentDescription(theme.title() + " 日景");
            night.setContentDescription(theme.title() + " 夜景");
            day.setImageDrawable(null);
            night.setImageDrawable(null);
            loadPreview(option, selected, onApply);
        }

        private void loadPreview(OnlineThemes.Option option, OnlineTheme selected, Runnable onApply) {
            var entry = option.entry();
            Preview memory = cached.get(entry.theme());
            if (memory != null) {
                showPreview(option, selected, onApply, memory);
                return;
            }
            subtitle.setText("正在加载日夜预览…");
            action.setText("应用");
            action.setEnabled(false);
            action.setAlpha(0.5f);
            task = previews.submit(() -> {
                Preview result;
                try {
                    Bitmap dayBitmap = library.preview(entry, wearable ? Asset.WATCH_DAY : Asset.PHONE_DAY);
                    if (Thread.currentThread().isInterrupted()) return;
                    result = new Preview(dayBitmap, library.preview(entry, Asset.WATCH_NIGHT));
                    cached.put(entry.theme(), result);
                } catch (IOException error) {
                    result = null;
                }
                Preview completed = result;
                if (Thread.currentThread().isInterrupted()) return;
                activity.runOnUiThread(() -> {
                    if (bound != option || !visible(gallery)) return;
                    if (completed != null) {
                        showPreview(option, selected, onApply, completed);
                        return;
                    }
                    subtitle.setText("预览加载失败");
                    setAction("重试", () -> loadPreview(option, selected, onApply));
                });
            });
        }

        private void showPreview(OnlineThemes.Option option, OnlineTheme selected, Runnable onApply, Preview preview) {
            day.setImageBitmap(preview.day());
            night.setImageBitmap(preview.night());
            boolean active = option.entry().theme().equals(selected);
            subtitle.setText(active ? "当前主题" : option.updateAvailable() ? "可更新" : option.downloaded() ? "已下载" : "");
            setAction(option.updateAvailable() ? "更新并应用" : option.downloaded() ? "应用" : "下载并应用", onApply);
        }

        private void setAction(String text, Runnable click) {
            action.setText(text);
            action.setContentDescription(text + " " + bound.entry().theme().title());
            action.setEnabled(true);
            action.setAlpha(1f);
            action.setOnClickListener(v -> click.run());
        }
    }
}
