package com.otrong.carcontrol.installer;

import java.io.IOException;

record AppUpdate(String available, boolean online, Comparison comparison) {
    record Installed(String version, long code) {
        String label() { return version.isEmpty() ? "#" + code : "v" + version; }
    }

    enum Comparison { UPDATE, CURRENT, UNKNOWN, CODE_CONFLICT }

    static AppUpdate compare(BundledPackages.Package bundled, GitHubRelease.Release release,
                             InstallTarget target, Installed installed) {
        GitHubRelease.Asset asset = newerAsset(bundled, release, target);
        boolean newerOnline = asset != null;
        String available = newerOnline ? asset.version() : bundled.version();
        if (installed == null) return new AppUpdate(available, newerOnline, Comparison.UNKNOWN);

        int codeOrder = Long.compare(bundled.versionCode(), installed.code());
        if (GitHubRelease.isVersion(installed.version())) {
            int versionOrder = GitHubRelease.compareVersions(available, installed.version());
            if (versionOrder > 0 && !newerOnline && codeOrder < 0) {
                return new AppUpdate(available, false, Comparison.CODE_CONFLICT);
            }
            if (versionOrder != 0 || newerOnline) {
                return new AppUpdate(available, newerOnline, versionOrder > 0 ? Comparison.UPDATE : Comparison.CURRENT);
            }
        }
        if (!newerOnline) {
            return new AppUpdate(available, false, codeOrder > 0 ? Comparison.UPDATE : Comparison.CURRENT);
        }
        return new AppUpdate(available, true, codeOrder >= 0 ? Comparison.UPDATE : Comparison.UNKNOWN);
    }

    static GitHubRelease.Asset newerAsset(BundledPackages.Package bundled, GitHubRelease.Release release,
                                        InstallTarget target) {
        if (release == null) return null;
        try {
            GitHubRelease.Asset asset = release.asset(target);
            return GitHubRelease.compareVersions(asset.version(), bundled.version()) > 0 ? asset : null;
        } catch (IOException unavailable) {
            return null;
        }
    }

    static String availableInstallerVersion(GitHubRelease.Release release, String currentVersion) {
        if (release == null || !GitHubRelease.isVersion(currentVersion)) {
            return null;
        }
        try {
            String remote = release.installerAsset().version();
            return GitHubRelease.compareVersions(remote, currentVersion) > 0 ? remote : null;
        } catch (IOException unavailable) {
            return null;
        }
    }
}
