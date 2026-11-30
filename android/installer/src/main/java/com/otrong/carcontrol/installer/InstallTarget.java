package com.otrong.carcontrol.installer;

enum InstallTarget {
    PHONE("pocket-car-control.apk", "galaxy-phone.apk", "com.otrong.carcontrol.phone"),
    BAND("wrist-car-control.rpk", "galaxy-vela-band.rpk", PHONE.packageName),
    BAND_LITE("wrist-car-control-lite.rpk", "galaxy-vela-band-lite.rpk", PHONE.packageName),
    WATCH("wrist-car-control-watch.apk", "galaxy-watch.apk", "com.otrong.carcontrol.watch");

    final String asset;
    final String previousAsset;
    final String packageName;

    InstallTarget(String asset, String previousAsset, String packageName) {
        this.asset = asset;
        this.previousAsset = previousAsset;
        this.packageName = packageName;
    }

    BundledPackages.Package bundled(BundledPackages packages) {
        return switch (this) {
            case PHONE -> packages.phone;
            case BAND -> packages.band;
            case BAND_LITE -> packages.lite;
            case WATCH -> packages.watch;
        };
    }

    boolean isRpk() {
        return this == BAND || this == BAND_LITE;
    }
}
