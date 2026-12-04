package com.otrong.carcontrol.phone;

enum PocketUnlockMode {
    OFF(0, "关闭"),
    OBSERVE(1, "仅记录"),
    ENABLED(2, "自动解锁");

    final int value;
    final String label;

    PocketUnlockMode(int value, String label) {
        this.value = value;
        this.label = label;
    }

    static PocketUnlockMode fromPreference(int value) {
        return switch (value) {
            case 1 -> OBSERVE;
            case 2 -> ENABLED;
            default -> OFF;
        };
    }
}
