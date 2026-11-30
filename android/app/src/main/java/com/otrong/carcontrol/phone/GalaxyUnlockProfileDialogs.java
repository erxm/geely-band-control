package com.otrong.carcontrol.phone;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.Settings;
import android.text.InputFilter;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

final class GalaxyUnlockProfileDialogs {
    static final int LOCATION_REQUEST = 77;
    private static final String[] DAYS = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    private final Activity activity;
    private final ThemeDialogs dialogs;
    private final GalaxyUnlockProfiles profiles;
    private final Runnable onChanged;
    private Runnable afterLocationPermission;

    GalaxyUnlockProfileDialogs(Activity activity, ThemeDialogs dialogs, GalaxyUnlockProfiles profiles, Runnable onChanged) {
        this.activity = activity;
        this.dialogs = dialogs;
        this.profiles = profiles;
        this.onChanged = onChanged;
    }

    void show() {
        List<GalaxyUnlockProfiles.Profile> saved = profiles.profiles();
        String[] choices = new String[saved.size() + 1];
        choices[0] = "其他地点（默认） · " + profiles.defaultDbm() + " dBm";
        for (int i = 0; i < saved.size(); i++) {
            var profile = saved.get(i);
            String schedule = profile.periods().isEmpty() ? "全天" : profile.periods().size() + " 个启用时段";
            choices[i + 1] = profile.name() + " · " + profile.dbm() + " dBm · " + schedule;
            if (!profile.nearbyAddress().isEmpty()) choices[i + 1] += "\n附近 · " + profile.nearbyAddress();
        }
        dialogs.builder().setTitle("解锁灵敏度配置").setItems(choices, (dialog, index) -> {
            if (index == 0) editDefault();
            else editProfile(saved.get(index - 1));
        }).setNegativeButton("关闭", null).setPositiveButton("新建地点", (dialog, which) -> editProfile(null)).show();
    }

    void locationPermissionResult() {
        Runnable pending = afterLocationPermission;
        afterLocationPermission = null;
        if (pending != null) pending.run();
    }

    private void editDefault() {
        LinearLayout content = column();
        content.addView(label("地点、时段未匹配或位置不可用时使用这档。"));
        SeekBar slider = addSensitivity(content, profiles.defaultDbm());
        dialogs.builder().setTitle("其他地点（默认）").setView(scroll(content))
                .setNegativeButton("返回", (dialog, which) -> show())
                .setPositiveButton("保存", (dialog, which) -> {
                    profiles.setDefaultDbm(readSensitivity(slider));
                    onChanged.run();
                    show();
                }).show();
    }

    private static final class Draft {
        GalaxyUnlockProfiles.Point point;
        String nearbyAddress = "";
        final List<GalaxyUnlockProfiles.Period> periods = new ArrayList<>();
        CancellationSignal capture;

        Draft(GalaxyUnlockProfiles.Profile original) {
            if (original != null) {
                point = original.point();
                nearbyAddress = original.nearbyAddress();
                periods.addAll(original.periods());
            }
        }
    }

    private void editProfile(GalaxyUnlockProfiles.Profile original) {
        Draft draft = new Draft(original);
        LinearLayout content = column();
        EditText name = new EditText(dialogs.context());
        name.setSingleLine(true);
        name.setHint("地点名称，如家里或公司");
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
        if (original != null) name.setText(original.name());
        content.addView(name);
        TextView pointLabel = label(draft.point == null ? "待标记地点" : locationSummary("已保存位置", draft.point));
        content.addView(pointLabel);
        TextView address = label(draft.nearbyAddress.isEmpty() ? "" : "附近 · " + draft.nearbyAddress);
        address.setVisibility(draft.nearbyAddress.isEmpty() ? View.GONE : View.VISIBLE);
        content.addView(address);
        Button mark = button("用当前位置标记", null);
        content.addView(mark);
        Button locationHelp = button("", null);
        locationHelp.setVisibility(View.GONE);
        content.addView(locationHelp);
        SeekBar slider = addSensitivity(content, original == null ? profiles.defaultDbm() : original.dbm());
        content.addView(label("启用时段 · 未设置时全天生效"));
        LinearLayout periods = new LinearLayout(dialogs.context());
        periods.setOrientation(LinearLayout.VERTICAL);
        content.addView(periods);
        Runnable refreshPeriods = () -> showPeriods(periods, draft);
        refreshPeriods.run();
        content.addView(button("添加启用时段", () -> editPeriod(null, period -> {
            draft.periods.add(period);
            refreshPeriods.run();
        }, null)));

        AlertDialog.Builder builder = dialogs.builder().setTitle(original == null ? "新建地点配置" : "编辑地点配置")
                .setView(scroll(content)).setNegativeButton("返回", (dialog, which) -> show()).setPositiveButton("保存", null);
        if (original != null) builder.setNeutralButton("删除配置", null);
        AlertDialog editor = builder.show();
        editor.setOnDismissListener(dialog -> {
            afterLocationPermission = null;
            if (draft.capture != null) draft.capture.cancel();
        });
        Runnable capture = () -> capturePoint(editor, draft, mark, pointLabel, locationHelp, address);
        mark.setOnClickListener(view -> {
            if (GalaxyUnlockLocation.allowed(activity)) capture.run();
            else {
                afterLocationPermission = capture;
                activity.requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION}, LOCATION_REQUEST);
            }
        });
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (draft.capture != null) {
                message("请等当前位置标记完成");
                return;
            }
            String label = name.getText().toString().trim();
            if (label.isEmpty()) {
                name.setError("请填写地点名称");
                return;
            }
            if (draft.point == null) {
                message("请先用当前位置标记地点");
                return;
            }
            String id = original == null ? UUID.randomUUID().toString() : original.id();
            profiles.save(new GalaxyUnlockProfiles.Profile(id, label, draft.point, readSensitivity(slider),
                    draft.periods, draft.nearbyAddress));
            editor.dismiss();
            onChanged.run();
            show();
        });
        if (original != null) editor.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> dialogs.builder()
                .setTitle("删除地点配置").setMessage("删除「" + original.name() + "」的地点、灵敏度和启用时段？")
                .setNegativeButton("取消", null).setPositiveButton("删除", (dialog, which) -> {
                    profiles.remove(original.id());
                    editor.dismiss();
                    onChanged.run();
                    show();
                }).show());
        if (draft.point != null && draft.nearbyAddress.isEmpty()) lookupAddress(editor, draft, address);
    }

    private void capturePoint(AlertDialog editor, Draft draft, Button mark, TextView status, Button help, TextView address) {
        if (!editor.isShowing() || draft.capture != null) return;
        CancellationSignal capture = new CancellationSignal();
        draft.capture = capture;
        mark.setEnabled(false);
        help.setVisibility(View.GONE);
        status.setText("正在获取当前位置…");
        GalaxyUnlockLocation.capture(activity, capture, result -> {
            if (!editor.isShowing() || draft.capture != capture) return;
            draft.capture = null;
            mark.setEnabled(true);
            if (result.reading() != null) {
                draft.point = result.reading().point();
                draft.nearbyAddress = "";
                status.setText(locationSummary("已标记当前位置", draft.point));
                lookupAddress(editor, draft, address);
                return;
            }
            String detail = switch (result.failure()) {
                case PERMISSION -> "请允许口袋车控访问位置。";
                case LOCATION_DISABLED -> "系统定位已关闭。";
                case NO_PROVIDER -> "当前没有可用的系统定位来源。";
                case NO_FIX -> "暂未获取到可用位置。可开启 Wi-Fi，或到空旷处重试。";
            };
            status.setText(draft.point == null ? detail : detail + "已保存的地点仍可使用。");
            updateLocationHelp(result.failure(), help, () -> capturePoint(editor, draft, mark, status, help, address));
        });
    }

    private void lookupAddress(AlertDialog editor, Draft draft, TextView address) {
        GalaxyUnlockProfiles.Point point = draft.point;
        address.setText("正在查询附近地址…");
        address.setVisibility(View.VISIBLE);
        GalaxyPlaceAddress.lookup(activity, point, nearby -> {
            if (!editor.isShowing() || activity.isDestroyed() || draft.point != point) return;
            draft.nearbyAddress = nearby;
            address.setText(nearby.isEmpty() ? "系统未返回附近地址，可填写地点名称。" : "附近 · " + nearby);
        });
    }

    private static String locationSummary(String status, GalaxyUnlockProfiles.Point point) {
        return status + " · 精度约 " + Math.round(point.accuracy()) + " 米";
    }

    private void updateLocationHelp(GalaxyUnlockLocation.Failure failure, Button help, Runnable retry) {
        switch (failure) {
            case PERMISSION -> {
                help.setText("打开应用权限设置");
                help.setOnClickListener(view -> openSettings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", activity.getPackageName(), null))));
            }
            case LOCATION_DISABLED -> {
                help.setText("打开系统定位设置");
                help.setOnClickListener(view -> openSettings(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)));
            }
            case NO_PROVIDER, NO_FIX -> {
                if (GalaxyUnlockLocation.preciseAllowed(activity)) return;
                help.setText("允许精确位置并重试");
                help.setOnClickListener(view -> {
                    afterLocationPermission = retry;
                    activity.requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION}, LOCATION_REQUEST);
                });
            }
        }
        help.setVisibility(View.VISIBLE);
    }

    private void openSettings(Intent intent) {
        try {
            activity.startActivity(intent);
        } catch (ActivityNotFoundException unavailable) {
            message("请在系统设置中打开定位或检查口袋车控的位置权限");
        }
    }

    private void showPeriods(LinearLayout container, Draft draft) {
        container.removeAllViews();
        for (int i = 0; i < draft.periods.size(); i++) {
            int index = i;
            GalaxyUnlockProfiles.Period period = draft.periods.get(index);
            container.addView(button(periodLabel(period), () -> editPeriod(period, updated -> {
                draft.periods.set(index, updated);
                showPeriods(container, draft);
            }, () -> {
                draft.periods.remove(index);
                showPeriods(container, draft);
            })));
        }
    }

    private void editPeriod(GalaxyUnlockProfiles.Period initial, Consumer<GalaxyUnlockProfiles.Period> save, Runnable remove) {
        int[] days = {initial == null ? GalaxyUnlockProfiles.EVERY_DAY : initial.days()};
        int[] start = {initial == null ? 8 * 60 : initial.startMinute()};
        int[] end = {initial == null ? 18 * 60 : initial.endMinute()};
        LinearLayout fields = column();
        Button weekdays = button(dayLabel(days[0]), null);
        weekdays.setOnClickListener(view -> chooseDays(days[0], selected -> {
            days[0] = selected;
            weekdays.setText(dayLabel(selected));
        }));
        fields.addView(weekdays);
        addTime(fields, "开始", start);
        addTime(fields, "结束", end);
        fields.addView(label("结束早于开始时，时段延续到次日。"));
        AlertDialog.Builder builder = dialogs.builder().setTitle("配置启用时段").setView(fields)
                .setNegativeButton("取消", null).setPositiveButton("确定", null);
        if (remove != null) builder.setNeutralButton("移除此时段", (dialog, which) -> remove.run());
        AlertDialog editor = builder.show();
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            var period = new GalaxyUnlockProfiles.Period(days[0], start[0], end[0]);
            if (!period.valid()) {
                message(days[0] == 0 ? "请至少选一天" : "开始和结束时间需不同，全天可移除时段");
                return;
            }
            editor.dismiss();
            save.accept(period);
        });
    }

    private void chooseDays(int days, Consumer<Integer> selected) {
        boolean[] checked = new boolean[DAYS.length];
        for (int i = 0; i < checked.length; i++) checked[i] = (days & (1 << i)) != 0;
        dialogs.builder().setTitle("选择开始日期")
                .setMultiChoiceItems(DAYS, checked, (dialog, which, state) -> checked[which] = state)
                .setNegativeButton("取消", null).setPositiveButton("确定", (dialog, which) -> {
                    int mask = 0;
                    for (int i = 0; i < checked.length; i++) if (checked[i]) mask |= 1 << i;
                    selected.accept(mask);
                }).show();
    }

    private void addTime(LinearLayout fields, String name, int[] value) {
        Button button = button(name + " " + clock(value[0]), null);
        button.setOnClickListener(view -> new TimePickerDialog(dialogs.context(), (picker, hour, minute) -> {
            value[0] = hour * 60 + minute;
            button.setText(name + " " + clock(value[0]));
        }, value[0] / 60, value[0] % 60, true).show());
        fields.addView(button);
    }

    private SeekBar addSensitivity(LinearLayout content, int initial) {
        TextView current = label("解锁灵敏度 · " + initial + " dBm");
        content.addView(current);
        SeekBar slider = new SeekBar(dialogs.context());
        slider.setContentDescription("解锁灵敏度，更早至更贴近");
        slider.setMax(GalaxyUnlockProfiles.MAX_DBM - GalaxyUnlockProfiles.MIN_DBM);
        slider.setProgress(initial - GalaxyUnlockProfiles.MIN_DBM);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar view, int progress, boolean fromUser) {
                current.setText("解锁灵敏度 · " + readSensitivity(view) + " dBm");
            }
            @Override public void onStartTrackingTouch(SeekBar view) {}
            @Override public void onStopTrackingTouch(SeekBar view) {}
        });
        content.addView(slider);
        content.addView(label("更早 ← 滑动调节 → 更贴近"));
        return slider;
    }

    private static int readSensitivity(SeekBar slider) { return GalaxyUnlockProfiles.MIN_DBM + slider.getProgress(); }

    private static String periodLabel(GalaxyUnlockProfiles.Period period) {
        return dayLabel(period.days()) + " · " + clock(period.startMinute()) + "–"
                + (period.endMinute() < period.startMinute() ? "次日 " : "") + clock(period.endMinute());
    }

    private static String dayLabel(int days) {
        if (days == GalaxyUnlockProfiles.EVERY_DAY) return "每天";
        List<String> names = new ArrayList<>();
        for (int i = 0; i < DAYS.length; i++) if ((days & (1 << i)) != 0) names.add(DAYS[i]);
        return names.isEmpty() ? "选择日期" : String.join("、", names);
    }

    private static String clock(int minute) { return String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60); }

    private LinearLayout column() {
        LinearLayout content = new LinearLayout(dialogs.context());
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
        content.setPadding(padding, 0, padding, padding / 2);
        return content;
    }

    private ScrollView scroll(LinearLayout content) {
        ScrollView scroll = new ScrollView(dialogs.context());
        scroll.addView(content);
        return scroll;
    }

    private TextView label(String value) {
        TextView text = new TextView(dialogs.context());
        text.setText(value);
        text.setTextSize(14);
        return text;
    }

    private Button button(String title, Runnable click) {
        Button button = new Button(dialogs.context());
        button.setAllCaps(false);
        button.setText(title);
        if (click != null) button.setOnClickListener(view -> click.run());
        return button;
    }

    private void message(String text) { Toast.makeText(activity, text, Toast.LENGTH_SHORT).show(); }
}
