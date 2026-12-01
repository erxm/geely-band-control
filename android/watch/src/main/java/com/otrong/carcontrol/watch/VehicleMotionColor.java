package com.otrong.carcontrol.watch;

import java.util.regex.Pattern;

final class VehicleMotionColor {
    private static final Pattern ALERT = Pattern.compile("未驻车|未停车|未关|未闭|未锁|异常|故障|告警|警告|(?:车门|车窗|天窗|后备箱).*(?:开启|打开|已开)");
    private static final Pattern CHARGING = Pattern.compile("正在充电|充电中|^充电$");
    private static final Pattern PARKED = Pattern.compile("已驻车|^驻车$|已停车|^停车$|停止行驶|停驶");
    private static final Pattern MOVING = Pattern.compile("行驶中|正在行驶|驾驶中|移动中|^行驶$|^驾驶$|^移动$");

    private VehicleMotionColor() {}

    static int of(String motion, boolean day) {
        String value = motion == null ? "" : motion.trim();
        if (ALERT.matcher(value).find()) return day ? 0xff9f4a13 : 0xffffb16a;
        if (CHARGING.matcher(value).find()) return day ? 0xff683bbc : 0xffc7a7ff;
        if (PARKED.matcher(value).find()) return day ? 0xff17648f : 0xff53b9f5;
        if (MOVING.matcher(value).find()) return day ? 0xff176e63 : 0xff55d8c8;
        return day ? 0xff667787 : 0xff8999a6;
    }
}
