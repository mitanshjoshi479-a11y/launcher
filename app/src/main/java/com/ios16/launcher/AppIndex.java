package com.ios16.launcher;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.provider.AlarmClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reads the installed, launchable apps and renders their icons. */
final class AppIndex {
    static final class App {
        String pkg, cls, label, role = "", cat = "Other";
        long installed;
        int color = 0xFFF2F2F7;
    }

    private static final String[][] CANDIDATES = {
        {"store", "com.android.vending"},
        {"files", "com.android.documentsui", "com.google.android.documentsui", "com.google.android.apps.nbu.files", "com.sec.android.app.myfiles", "com.mi.android.globalFileexplorer"},
        {"notes", "com.google.android.keep", "com.samsung.android.app.notes", "com.miui.notes", "com.google.android.apps.docs.editors.docs"},
        {"memo", "org.lineageos.recorder", "com.google.android.apps.recorder", "com.sec.android.app.voicenote", "com.android.soundrecorder", "com.miui.soundrecorder"},
        {"tr", "com.google.android.apps.translate"},
        {"pod", "com.google.android.apps.podcasts"},
        {"books", "com.google.android.apps.books"},
        {"health", "com.sec.android.app.shealth", "com.samsung.android.shealth", "com.google.android.apps.healthdata"},
        {"fit", "com.google.android.apps.fitness"},
        {"wallet", "com.google.android.apps.walletnfcrel", "com.samsung.android.spay"},
        {"tv", "com.google.android.videos", "com.google.android.youtube.tv"},
        {"rem", "com.google.android.apps.tasks", "com.samsung.android.app.reminder"},
        {"stocks", "com.google.android.apps.finance"},
        {"meas", "com.google.android.apps.measure"},
    };

    private static final Map<String, String> ROLE_CAT = new HashMap<>();
    static {
        String[][] m = {
            {"phone", "Social"}, {"msg", "Social"}, {"mail", "Social"},
            {"safari", "Reading & Info"}, {"books", "Reading & Info"}, {"stocks", "Reading & Info"},
            {"maps", "Travel"}, {"music", "Entertainment"}, {"pod", "Entertainment"}, {"tv", "Entertainment"},
            {"cal", "Productivity"}, {"notes", "Productivity"}, {"rem", "Productivity"}, {"files", "Productivity"},
            {"photos", "Creativity"}, {"cam", "Creativity"}, {"health", "Health & Fitness"}, {"fit", "Health & Fitness"},
            {"calc", "Utilities"}, {"clock", "Utilities"}, {"set", "Utilities"}, {"memo", "Utilities"},
            {"tr", "Utilities"}, {"meas", "Utilities"}, {"wallet", "Utilities"}, {"store", "Utilities"},
        };
        for (String[] r : m) ROLE_CAT.put(r[0], r[1]);
    }

    private final Context ctx;
    private final PackageManager pm;
    private final LruCache<String, byte[]> iconCache = new LruCache<>(160);
    private final Map<String, String> clsByPkg = new java.util.concurrent.ConcurrentHashMap<>();

    AppIndex(Context c) {
        ctx = c.getApplicationContext();
        pm = ctx.getPackageManager();
    }

    synchronized List<App> load() {
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> ris = pm.queryIntentActivities(main, 0);
        Map<String, App> byPkg = new LinkedHashMap<>();
        for (ResolveInfo ri : ris) {
            if (ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(ctx.getPackageName()) || byPkg.containsKey(pkg)) continue;
            App a = new App();
            a.pkg = pkg;
            a.cls = ri.activityInfo.name;
            CharSequence l = ri.loadLabel(pm);
            a.label = l == null ? pkg : l.toString();
            if ("com.android.vending".equals(pkg)) a.label = "App Store";
            ApplicationInfo ai = ri.activityInfo.applicationInfo;
            a.cat = categoryOf(ai);
            try {
                PackageInfo pi = pm.getPackageInfo(pkg, 0);
                a.installed = pi.firstInstallTime;
            } catch (Exception ignored) { }
            byPkg.put(pkg, a);
            clsByPkg.put(pkg, a.cls);
        }
        Map<String, String> roles = resolveRoles(byPkg.keySet());
        for (Map.Entry<String, String> e : roles.entrySet()) {
            App a = byPkg.get(e.getValue());
            if (a != null) {
                a.role = e.getKey();
                String c = ROLE_CAT.get(a.role);
                if (c != null) a.cat = c;
            }
        }
        List<App> out = new ArrayList<>(byPkg.values());
        Collections.sort(out, new Comparator<App>() {
            @Override public int compare(App x, App y) { return x.label.compareToIgnoreCase(y.label); }
        });
        for (App a : out) if (a.role.isEmpty()) a.color = averageColor(a.pkg);
        return out;
    }

    private String categoryOf(ApplicationInfo ai) {
        if (Build.VERSION.SDK_INT >= 26) {
            switch (ai.category) {
                case 0: return "Games";
                case 1: case 2: return "Entertainment";
                case 3: return "Creativity";
                case 4: return "Social";
                case 5: return "Reading & Info";
                case 6: return "Travel";
                case 7: return "Productivity";
                default: break;
            }
        }
        return "Other";
    }

    private Map<String, String> resolveRoles(Set<String> installed) {
        Map<String, String> roles = new LinkedHashMap<>();
        Set<String> used = new HashSet<>();
        put(roles, used, installed, "phone", firstOf(new Intent(Intent.ACTION_DIAL)));
        put(roles, used, installed, "msg", mainCat("android.intent.category.APP_MESSAGING"));
        put(roles, used, installed, "safari", mainCat("android.intent.category.APP_BROWSER"));
        put(roles, used, installed, "mail", mainCat("android.intent.category.APP_EMAIL"));
        put(roles, used, installed, "maps", mainCat("android.intent.category.APP_MAPS"));
        put(roles, used, installed, "music", mainCat("android.intent.category.APP_MUSIC"));
        put(roles, used, installed, "cal", mainCat("android.intent.category.APP_CALENDAR"));
        put(roles, used, installed, "photos", mainCat("android.intent.category.APP_GALLERY"));
        put(roles, used, installed, "calc", mainCat("android.intent.category.APP_CALCULATOR"));
        put(roles, used, installed, "cam", firstOf(new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)));
        put(roles, used, installed, "clock", firstOf(new Intent(AlarmClock.ACTION_SHOW_ALARMS)));
        put(roles, used, installed, "set", firstOf(new Intent(Settings.ACTION_SETTINGS)));
        for (String[] c : CANDIDATES) {
            for (int i = 1; i < c.length; i++) {
                if (installed.contains(c[i]) && !used.contains(c[i])) { put(roles, used, installed, c[0], c[i]); break; }
            }
        }
        return roles;
    }

    private void put(Map<String, String> roles, Set<String> used, Set<String> installed, String role, String pkg) {
        if (pkg == null || roles.containsKey(role) || used.contains(pkg) || !installed.contains(pkg)) return;
        roles.put(role, pkg);
        used.add(pkg);
    }

    private String mainCat(String category) {
        try {
            Intent i = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, category);
            return firstOf(i);
        } catch (Exception e) {
            return null;
        }
    }

    private String firstOf(Intent i) {
        try {
            ResolveInfo r = pm.resolveActivity(i, 0);
            if (r != null && r.activityInfo != null && !"android".equals(r.activityInfo.packageName)) {
                return r.activityInfo.packageName;
            }
            List<ResolveInfo> l = pm.queryIntentActivities(i, 0);
            for (ResolveInfo x : l) {
                if (x.activityInfo != null && !"android".equals(x.activityInfo.packageName)) return x.activityInfo.packageName;
            }
        } catch (Exception ignored) { }
        return null;
    }

    JSONArray toJson(List<App> apps) {
        JSONArray arr = new JSONArray();
        for (App a : apps) {
            try {
                JSONObject o = new JSONObject();
                o.put("pkg", a.pkg);
                o.put("label", a.label);
                o.put("role", a.role);
                o.put("cat", a.cat);
                o.put("t", a.installed);
                o.put("c", String.format("#%06x", a.color & 0xFFFFFF));
                arr.put(o);
            } catch (Exception ignored) { }
        }
        return arr;
    }

    ComponentName component(String pkg) {
        String cls = clsByPkg.get(pkg);
        return cls == null ? null : new ComponentName(pkg, cls);
    }

    /** PNG bytes for an app icon, full-bleed like an iOS tile. */
    byte[] iconPng(String pkg) {
        byte[] cached = iconCache.get(pkg);
        if (cached != null) return cached;
        Bitmap b = render(pkg, 128);
        if (b == null) return null;
        ByteArrayOutputStream bos = new ByteArrayOutputStream(16384);
        b.compress(Bitmap.CompressFormat.PNG, 100, bos);
        b.recycle();
        byte[] out = bos.toByteArray();
        iconCache.put(pkg, out);
        return out;
    }

    private Drawable load(String pkg) {
        try {
            ComponentName cn = component(pkg);
            Drawable d = cn != null ? pm.getActivityIcon(cn) : pm.getApplicationIcon(pkg);
            Drawable.ConstantState cs = d.getConstantState();
            return cs != null ? cs.newDrawable().mutate() : d;
        } catch (Exception e) {
            return null;
        }
    }

    private Bitmap render(String pkg, int size) {
        Drawable d = load(pkg);
        if (d == null) return null;
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        if (Build.VERSION.SDK_INT >= 26 && d instanceof AdaptiveIconDrawable) {
            AdaptiveIconDrawable ad = (AdaptiveIconDrawable) d;
            int pad = Math.round(size * 0.1667f);
            Rect r = new Rect(-pad, -pad, size + pad, size + pad);
            Drawable bg = ad.getBackground(), fg = ad.getForeground();
            c.drawColor(Color.WHITE);
            if (bg != null) { bg.setBounds(r); bg.draw(c); }
            if (fg != null) { fg.setBounds(r); fg.draw(c); }
        } else {
            d.setBounds(0, 0, size, size);
            d.draw(c);
            if (needsBackdrop(b)) {
                Bitmap flat = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
                Canvas fc = new Canvas(flat);
                fc.drawColor(isLight(b) ? 0xFF2C2C2E : Color.WHITE);
                fc.drawBitmap(b, 0, 0, null);
                b.recycle();
                b = flat;
            }
        }
        return b;
    }

    private boolean needsBackdrop(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight(), opaque = 0, n = 0;
        for (int y = 0; y < h; y += 4) for (int x = 0; x < w; x += 4) {
            n++;
            if (Color.alpha(b.getPixel(x, y)) > 240) opaque++;
        }
        return opaque < n * 0.92;
    }

    private boolean isLight(Bitmap b) {
        long sum = 0; int n = 0;
        for (int y = 0; y < b.getHeight(); y += 4) for (int x = 0; x < b.getWidth(); x += 4) {
            int p = b.getPixel(x, y);
            if (Color.alpha(p) > 200) { sum += (299 * Color.red(p) + 587 * Color.green(p) + 114 * Color.blue(p)) / 1000; n++; }
        }
        return n > 0 && sum / n > 150;
    }

    private int averageColor(String pkg) {
        try {
            Bitmap b = render(pkg, 32);
            if (b == null) return 0xFFF2F2F7;
            double r = 0, g = 0, bl = 0, wsum = 0;
            for (int y = 0; y < 32; y++) for (int x = 0; x < 32; x++) {
                int p = b.getPixel(x, y);
                if (Color.alpha(p) < 200) continue;
                int pr = Color.red(p), pg = Color.green(p), pb = Color.blue(p);
                double w = Math.max(pr, Math.max(pg, pb)) - Math.min(pr, Math.min(pg, pb)) + 16;
                r += pr * w; g += pg * w; bl += pb * w; wsum += w;
            }
            b.recycle();
            if (wsum == 0) return 0xFFF2F2F7;
            return Color.rgb((int) (r / wsum), (int) (g / wsum), (int) (bl / wsum));
        } catch (Exception e) {
            return 0xFFF2F2F7;
        }
    }
}
