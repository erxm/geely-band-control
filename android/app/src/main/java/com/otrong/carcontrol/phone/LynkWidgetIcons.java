package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.BitSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Identifies icon categories and matches the exact official lock-state artwork. */
final class LynkWidgetIcons {
    enum Kind {
        LOCK("车锁", ""),
        CLOSED_LOCK("车锁", "闭锁图标"),
        OPEN_LOCK("车锁", "开锁图标"),
        WINDOW("车窗", ""),
        WINDOW_VENT("车窗", "微开"),
        WINDOW_OPEN("车窗", "全开"),
        TRUNK("后备箱", ""),
        FIND("寻车", ""),
        ENGINE("发动机", ""),
        SUNROOF("天窗", ""),
        HEAT("快速升温", ""),
        COOL("快速降温", ""),
        CHARGE_PORT("充电口", "");

        final String category;
        final String detail;

        Kind(String category, String detail) {
            this.category = category;
            this.detail = detail;
        }

        String label() { return detail.isEmpty() ? category : category + "（" + detail + "）"; }
    }

    private static final int SIDE = 96;
    private static final String PACKAGE = "com.lynkco.customer";
    enum IconStatus { NO_DRAWABLE, NO_CURRENT, UNREADABLE_BITMAP, UNSUPPORTED_DRAWABLE, UNMATCHED, MATCHED, CONFLICT }
    enum Source { NONE, DESCRIPTION, SILHOUETTE, BOTH, CONFLICT }
    enum LockAppearance { UNKNOWN, LOCKED, UNLOCKED }

    record Icon(BitSet silhouette, Kind kind, String resource) {}
    record LockRaster(int[] pixels, LockAppearance appearance) {}
    record IconMatch(Kind kind, IconStatus status, List<String> resources) {}
    record Evidence(Kind kind, Kind descriptionKind, IconMatch icon, Source source,
                    String drawableType, String currentType, String silhouetteFingerprint, LockAppearance lockAppearance) {
        boolean conflict() { return source == Source.CONFLICT; }
    }

    private record Catalog(String version, int density, List<Icon> icons, List<LockRaster> lockRasters) {}

    private final Map<Resources, Catalog> catalogs = new WeakHashMap<>();

    Evidence inspect(ImageView image, String description, String providerVersion) {
        Drawable drawable = image == null ? null : image.getDrawable();
        Drawable current = current(drawable);
        int[] pixels = current instanceof BitmapDrawable bitmap ? normalizedPixels(bitmap.getBitmap()) : null;
        BitSet silhouette = pixels == null ? null : silhouette(pixels);
        IconStatus unavailable = drawable == null ? IconStatus.NO_DRAWABLE
                : current == null ? IconStatus.NO_CURRENT
                : current instanceof BitmapDrawable ? IconStatus.UNREADABLE_BITMAP : IconStatus.UNSUPPORTED_DRAWABLE;
        Catalog references = silhouette == null ? null : catalog(image.getResources(), providerVersion);
        IconMatch match = references == null ? new IconMatch(null, unavailable, List.of())
                : matchSilhouette(silhouette, references.icons());
        LockAppearance lockAppearance = references == null || match.kind() == null || !Kind.LOCK.category.equals(match.kind().category)
                ? LockAppearance.UNKNOWN : matchLockAppearance(pixels, references.lockRasters());
        return resolve(fromDescription(description), match, type(drawable), type(current),
                silhouette == null ? "" : shapeFingerprint(silhouette), lockAppearance);
    }

    private static Drawable current(Drawable drawable) {
        // Selector delegates can themselves be selectors. An empty selector has no current child.
        for (Drawable candidate = drawable; candidate != null; ) {
            try {
                Drawable child = candidate.getCurrent();
                if (child == candidate) return candidate;
                candidate = child;
            } catch (RuntimeException unavailable) {
                return null;
            }
        }
        return null;
    }

    private static String type(Drawable drawable) {
        return drawable == null ? "" : drawable.getClass().getName();
    }

    static Evidence resolve(Kind described, IconMatch icon, String drawableType, String currentType, String fingerprint) {
        return resolve(described, icon, drawableType, currentType, fingerprint, LockAppearance.UNKNOWN);
    }

    private static Evidence resolve(Kind described, IconMatch icon, String drawableType, String currentType, String fingerprint,
                                    LockAppearance lockAppearance) {
        Kind drawn = icon.kind();
        boolean conflict = icon.status() == IconStatus.CONFLICT
                || described != null && drawn != null && !described.category.equals(drawn.category);
        Source source = conflict ? Source.CONFLICT : described == null
                ? (drawn == null ? Source.NONE : Source.SILHOUETTE)
                : (drawn == null ? Source.DESCRIPTION : Source.BOTH);
        Kind kind = conflict ? null : described != null && (drawn == null || !described.detail.isEmpty())
                ? described : drawn;
        return new Evidence(kind, described, icon, source, drawableType, currentType, fingerprint,
                conflict ? LockAppearance.UNKNOWN : lockAppearance);
    }

    static Kind fromDescription(String value) {
        return switch (value) {
            case "车锁", "锁车", "上锁", "解锁", "闭锁", "锁定车辆", "上锁车辆", "解锁车辆", "解锁车门",
                    "上锁车门", "车门已解锁", "车门已上锁", "车门未锁", "车辆已解锁", "车辆已上锁",
                    "车门已锁", "车辆已锁", "车门已闭锁", "车辆已闭锁", "车辆未锁" -> Kind.LOCK;
            case "车窗", "开窗", "打开车窗", "开启车窗", "关窗", "关闭车窗" -> Kind.WINDOW;
            case "车窗微开", "微开车窗" -> Kind.WINDOW_VENT;
            case "车窗全开", "全开车窗" -> Kind.WINDOW_OPEN;
            case "后备箱", "打开后备箱", "开启后备箱", "关闭后备箱",
                    "尾门", "打开尾门", "开启尾门", "关闭尾门", "电动尾门" -> Kind.TRUNK;
            case "寻车" -> Kind.FIND;
            case "发动机", "启动发动机", "关闭发动机" -> Kind.ENGINE;
            case "天窗", "打开天窗", "开启天窗", "关闭天窗" -> Kind.SUNROOF;
            case "快速升温", "极速升温" -> Kind.HEAT;
            case "快速降温", "极速降温" -> Kind.COOL;
            case "充电口", "充电口盖", "打开充电口", "关闭充电口", "打开充电口盖", "关闭充电口盖" -> Kind.CHARGE_PORT;
            default -> null;
        };
    }

    private Catalog catalog(Resources resources, String providerVersion) {
        int density = resources.getDisplayMetrics().densityDpi;
        Catalog catalog = catalogs.get(resources);
        if (catalog == null || !catalog.version().equals(providerVersion) || catalog.density() != density) {
            List<Icon> icons = new ArrayList<>();
            List<LockRaster> lockRasters = new ArrayList<>();
            add(resources, icons, lockRasters, Kind.CLOSED_LOCK, "ic_ck_js_off", "ic_ck_js_off2", "ic_ck_js_offs", "ic_ck_js_off3");
            add(resources, icons, lockRasters, Kind.OPEN_LOCK, "ic_ck_js_on", "ic_ck_js_on2", "ic_ck_js_ons", "ic_ck_js_on3");
            add(resources, icons, lockRasters, Kind.CLOSED_LOCK, "ic_kjck_js_off");
            add(resources, icons, lockRasters, Kind.OPEN_LOCK, "ic_kjck_js_on");
            add(resources, icons, Kind.WINDOW, "ic_ck_cc_off", "ic_ck_cc_off2", "ic_ck_cc_offs",
                    "ic_ck_cc_on", "ic_ck_cc_on2", "ic_ck_cc_ons", "ic_kjck_ccqk_off", "ic_kjck_ccqk_on");
            add(resources, icons, Kind.TRUNK, "ic_ck_hbx_off", "ic_ck_hbx_off2", "ic_ck_hbx_off3",
                    "ic_ck_hbx_on", "ic_ck_hbx_on2", "ic_ck_hbx_on3");
            add(resources, icons, Kind.FIND, "ic_kjck_cx");
            add(resources, icons, Kind.ENGINE, "ic_ck_yq_off", "ic_ck_yq_off2", "ic_ck_yq_offs",
                    "ic_ck_yq_on", "ic_ck_yq_on2", "ic_ck_yq_ons");
            add(resources, icons, Kind.SUNROOF, "ic_ck_tc_off", "ic_ck_tc_off2", "ic_ck_tc_on", "ic_ck_tc_on2");
            // The 4.2.9 and 4.3.1 widget selectors use _off/_on for the temperature controls.
            add(resources, icons, Kind.HEAT, "ic_hj_jssw_off", "ic_hj_jssw_off2", "ic_hj_jssw_on", "ic_hj_jssw_on2");
            add(resources, icons, Kind.COOL, "ic_hj_jsjw_off", "ic_hj_jsjw_off2", "ic_hj_jsjw_on", "ic_hj_jsjw_on2");
            add(resources, icons, Kind.CHARGE_PORT, "icon_vehicle_widget_charging_port_close", "icon_vehicle_widget_charging_port_close2",
                    "icon_vehicle_widget_charging_port_open", "icon_vehicle_widget_charging_port_open2");
            catalog = new Catalog(providerVersion, density, icons, lockRasters);
            catalogs.put(resources, catalog);
        }
        return catalog;
    }

    static IconMatch matchSilhouette(BitSet silhouette, List<Icon> icons) {
        Kind match = null;
        boolean conflict = false;
        LinkedHashSet<String> resources = new LinkedHashSet<>();
        for (Icon icon : icons) {
            if (!silhouette.equals(icon.silhouette())) continue;
            resources.add(icon.resource());
            if (match != null && match != icon.kind()) {
                if (!match.category.equals(icon.kind().category)) conflict = true;
                else match = Kind.LOCK;
            } else {
                match = icon.kind();
            }
        }
        if (conflict) return new IconMatch(null, IconStatus.CONFLICT, new ArrayList<>(resources));
        return new IconMatch(match, match == null ? IconStatus.UNMATCHED : IconStatus.MATCHED, new ArrayList<>(resources));
    }

    private static void add(Resources resources, List<Icon> icons, Kind kind, String... names) {
        add(resources, icons, null, kind, names);
    }

    @SuppressLint("DiscouragedApi")
    private static void add(Resources resources, List<Icon> icons, List<LockRaster> lockRasters, Kind kind, String... names) {
        BitmapFactory.Options unscaled = new BitmapFactory.Options();
        unscaled.inScaled = false;
        for (String name : names) {
            int id = resources.getIdentifier(name, "mipmap", PACKAGE);
            if (id == 0) continue;
            try {
                addBitmap(icons, lockRasters, kind, name, BitmapFactory.decodeResource(resources, id, unscaled));
                addBitmap(icons, lockRasters, kind, name, BitmapFactory.decodeResource(resources, id));
            } catch (Resources.NotFoundException unavailable) {
                // The provider can update its resources while the host still displays an older card.
            }
        }
    }

    private static void addBitmap(List<Icon> icons, List<LockRaster> lockRasters, Kind kind, String resource, Bitmap bitmap) {
        if (bitmap == null) return;
        try {
            int[] pixels = normalizedPixels(bitmap);
            BitSet shape = pixels == null ? null : silhouette(pixels);
            if (shape == null) return;
            icons.add(new Icon(shape, kind, resource));
            if (lockRasters != null) {
                lockRasters.add(new LockRaster(pixels, kind == Kind.CLOSED_LOCK ? LockAppearance.LOCKED : LockAppearance.UNLOCKED));
            }
        } finally {
            bitmap.recycle();
        }
    }

    static LockAppearance matchLockAppearance(int[] pixels, List<LockRaster> references) {
        LockAppearance matched = LockAppearance.UNKNOWN;
        for (LockRaster reference : references) {
            if (!Arrays.equals(pixels, reference.pixels())) continue;
            if (matched != LockAppearance.UNKNOWN && matched != reference.appearance()) return LockAppearance.UNKNOWN;
            matched = reference.appearance();
        }
        return matched;
    }

    private static int[] normalizedPixels(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled() || !bitmap.hasAlpha()) return null;
        if (bitmap.getConfig() == Bitmap.Config.HARDWARE) return null;
        Bitmap scaled = null;
        try {
            scaled = Bitmap.createScaledBitmap(bitmap, SIDE, SIDE, true);
            int[] pixels = new int[SIDE * SIDE];
            scaled.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE);
            return pixels;
        } catch (RuntimeException unreadable) {
            return null;
        } finally {
            if (scaled != null && scaled != bitmap) scaled.recycle();
        }
    }

    static BitSet silhouette(int[] pixels) {
        BitSet shape = new BitSet(pixels.length);
        for (int i = 0; i < pixels.length; i++) {
            if ((pixels[i] >>> 24) >= 128) shape.set(i);
        }
        return shape.isEmpty() || shape.cardinality() == pixels.length ? null : shape;
    }

    private static String shapeFingerprint(BitSet silhouette) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(silhouette.toByteArray());
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
