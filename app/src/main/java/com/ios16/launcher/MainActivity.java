package com.ios16.launcher;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {
    private static final String HOST = "launcher.local";
    private static final int REQ_FILE = 77;

    private WebView web;
    private AppIndex index;
    private Controls controls;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile List<AppIndex.App> apps = new ArrayList<>();
    private volatile boolean pageReady;
    private float density = 1f;
    private int insTop, insBottom;
    private ValueCallback<Uri[]> fileCb;
    private BroadcastReceiver pkgRx, batRx, volRx;
    private SharedPreferences prefs;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("launcher", MODE_PRIVATE);
        density = getResources().getDisplayMetrics().density;
        index = new AppIndex(this);
        controls = new Controls(this);

        Window w = getWindow();
        w.setBackgroundDrawable(new ColorDrawable(0xFF1C1B33));
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        View dv = w.getDecorView();
        dv.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        dv.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                insTop = in.getStableInsetTop();
                insBottom = in.getStableInsetBottom();
                pushInsets();
                return in;
            }
        });

        web = new WebView(this);
        web.setBackgroundColor(Color.TRANSPARENT);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setLongClickable(false);
        web.setHapticFeedbackEnabled(false);
        web.setOnLongClickListener(new View.OnLongClickListener() { @Override public boolean onLongClick(View v) { return true; } });
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setTextZoom(100);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        web.addJavascriptInterface(new Bridge(), "Android");
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) { return serve(r.getUrl()); }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; }
            @Override public void onPageFinished(WebView v, String url) { pageReady = true; pushInsets(); pushBattery(); pushNotifs(); }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                try { startActivityForResult(p.createIntent(), REQ_FILE); } catch (Exception e) { fileCb = null; return false; }
                return true;
            }
        });
        setContentView(web);
        reloadApps(null);
        web.loadUrl("https://" + HOST + "/index.html");
        registerReceivers();
        NotifService.listener = new Runnable() { @Override public void run() { ui.removeCallbacks(notifPush); ui.postDelayed(notifPush, 150); } };
    }

    private final Runnable notifPush = new Runnable() { @Override public void run() { pushNotifs(); } };

    // ---------- serving the page and icons ----------
    private WebResourceResponse serve(Uri u) {
        try {
            if (HOST.equals(u.getHost())) {
                String p = u.getPath() == null ? "" : u.getPath();
                if (p.equals("/") || p.equals("/index.html")) {
                    return resp("text/html", getAssets().open("index.html"));
                }
                if (p.startsWith("/icon/") && p.endsWith(".png")) {
                    String pkg = p.substring(6, p.length() - 4);
                    byte[] png = index.iconPng(pkg);
                    if (png != null) return resp("image/png", new ByteArrayInputStream(png));
                }
            }
        } catch (Exception ignored) { }
        WebResourceResponse r = new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
        r.setStatusCodeAndReasonPhrase(404, "Not Found");
        return r;
    }

    private WebResourceResponse resp(String mime, InputStream in) {
        WebResourceResponse r = new WebResourceResponse(mime, "utf-8", in);
        Map<String, String> h = new HashMap<>();
        h.put("Cache-Control", "no-cache");
        r.setResponseHeaders(h);
        return r;
    }

    // ---------- pushing data to the page ----------
    private static String safe(String s) { return s.replace("\u2028", "\\u2028").replace("\u2029", "\\u2029"); }

    private void js(final String code) {
        ui.post(new Runnable() { @Override public void run() { if (web != null && pageReady) web.evaluateJavascript(code, null); } });
    }

    private void pushInsets() { js("window.setInsets&&window.setInsets(" + (insTop / density) + "," + (insBottom / density) + ")"); }

    private void pushNotifs() {
        new Thread(new Runnable() {
            @Override public void run() { js("window.onNotifs&&window.onNotifs(" + safe(NotifService.snapshot(MainActivity.this).toString()) + ")"); }
        }).start();
    }

    private void pushBattery() {
        Intent i = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (i == null) return;
        int lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), sc = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        boolean chg = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL;
        if (lvl >= 0) js("window.onBattery&&window.onBattery(" + Math.round(lvl * 100f / sc) + "," + chg + ")");
    }

    private void reloadApps(final Runnable then) {
        new Thread(new Runnable() {
            @Override public void run() {
                List<AppIndex.App> l = index.load();
                apps = l;
                if (then != null) then.run();
            }
        }).start();
    }

    private final Runnable pkgPush = new Runnable() {
        @Override public void run() {
            reloadApps(new Runnable() {
                @Override public void run() { js("window.onApps&&window.onApps(" + safe(index.toJson(apps).toString()) + ")"); }
            });
        }
    };

    private void registerReceivers() {
        pkgRx = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { ui.removeCallbacks(pkgPush); ui.postDelayed(pkgPush, 600); }
        };
        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_PACKAGE_ADDED);
        pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
        pf.addAction(Intent.ACTION_PACKAGE_CHANGED);
        pf.addDataScheme("package");
        registerReceiver(pkgRx, pf);
        batRx = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) { pushBattery(); } };
        registerReceiver(batRx, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        volRx = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { js("window.onVolume&&window.onVolume(" + controls.volume() + ")"); }
        };
        registerReceiver(volRx, new IntentFilter("android.media.VOLUME_CHANGED_ACTION"));
    }

    // ---------- lifecycle ----------
    @Override protected void onResume() {
        super.onResume();
        js("window.onResume&&window.onResume()");
        pushNotifs();
    }

    @Override protected void onPause() {
        super.onPause();
        controls.releaseWindowBrightness();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (Intent.ACTION_MAIN.equals(i.getAction())) js("window.onHome&&window.onHome()");
    }

    @Override public void onBackPressed() { js("window.onBack&&window.onBack()"); }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_FILE && fileCb != null) {
            fileCb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
            fileCb = null;
        } else {
            super.onActivityResult(req, res, data);
        }
    }

    @Override protected void onDestroy() {
        NotifService.listener = null;
        try { unregisterReceiver(pkgRx); unregisterReceiver(batRx); unregisterReceiver(volRx); } catch (Exception ignored) { }
        if (web != null) { web.removeJavascriptInterface("Android"); web.destroy(); web = null; }
        super.onDestroy();
    }

    // ---------- recents ----------
    private boolean hasUsageAccess() {
        try {
            AppOpsManager ao = (AppOpsManager) getSystemService(Context.APP_OPS_SERVICE);
            return ao.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), getPackageName()) == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    private List<String> mru() {
        List<String> l = new ArrayList<>();
        String s = prefs.getString("mru", "");
        if (!s.isEmpty()) Collections.addAll(l, s.split(","));
        return l;
    }

    private void touchMru(String pkg) {
        List<String> l = mru();
        l.remove(pkg);
        l.add(0, pkg);
        while (l.size() > 12) l.remove(l.size() - 1);
        StringBuilder sb = new StringBuilder();
        for (String x : l) { if (sb.length() > 0) sb.append(','); sb.append(x); }
        prefs.edit().putString("mru", sb.toString()).apply();
    }

    private void forgetMru(String pkg) {
        List<String> l = mru();
        l.remove(pkg);
        StringBuilder sb = new StringBuilder();
        for (String x : l) { if (sb.length() > 0) sb.append(','); sb.append(x); }
        prefs.edit().putString("mru", sb.toString()).apply();
    }

    private JSONObject recents() {
        JSONObject o = new JSONObject();
        JSONArray arr = new JSONArray();
        try {
            Set<String> launchable = new HashSet<>();
            for (AppIndex.App a : apps) launchable.add(a.pkg);
            boolean access = hasUsageAccess();
            List<String> order = new ArrayList<>();
            if (access) {
                UsageStatsManager usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
                long end = System.currentTimeMillis();
                UsageEvents ev = usm.queryEvents(end - 3L * 24 * 3600 * 1000, end);
                UsageEvents.Event e = new UsageEvents.Event();
                final Map<String, Long> last = new HashMap<>();
                while (ev.hasNextEvent()) {
                    ev.getNextEvent(e);
                    if (e.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) last.put(e.getPackageName(), e.getTimeStamp());
                }
                List<String> ks = new ArrayList<>(last.keySet());
                Collections.sort(ks, new Comparator<String>() {
                    @Override public int compare(String x, String y) { return Long.compare(last.get(y), last.get(x)); }
                });
                order.addAll(ks);
            }
            for (String p : mru()) if (!order.contains(p)) order.add(p);
            for (String p : order) {
                if (arr.length() >= 8) break;
                if (launchable.contains(p)) arr.put(p);
            }
            o.put("items", arr);
            o.put("needsUsage", !access);
        } catch (Exception ignored) { }
        return o;
    }

    // ---------- JavaScript bridge ----------
    private final class Bridge {
        @JavascriptInterface public String getApps() {
            List<AppIndex.App> l = apps;
            if (l.isEmpty()) l = index.load();
            apps = l;
            return safe(index.toJson(l).toString());
        }

        @JavascriptInterface public String getInsets() { return (insTop / density) + "," + (insBottom / density); }

        @JavascriptInterface public boolean launch(String pkg) {
            try {
                Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
                if (i == null) return false;
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                Bundle opts = ActivityOptions.makeCustomAnimation(MainActivity.this, R.anim.app_in, R.anim.app_hold).toBundle();
                startActivity(i, opts);
                touchMru(pkg);
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface public String notifs() { return safe(NotifService.snapshot(MainActivity.this).toString()); }
        @JavascriptInterface public void notifOpen(String key) { NotifService.open(key); }
        @JavascriptInterface public void notifDismiss(String key) { NotifService.dismiss(key); }
        @JavascriptInterface public void notifClear() { NotifService.clearAll(); }
        @JavascriptInterface public void openNotifAccess() {
            runOnUiThread(new Runnable() { @Override public void run() {
                try { startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")); } catch (Exception ignored) { }
            } });
        }

        @JavascriptInterface public String ccState() { return controls.state().toString(); }
        @JavascriptInterface public String ccToggle(String id) { return controls.toggle(id).toString(); }
        @JavascriptInterface public void setBrightness(float v, boolean persist) { controls.setBrightness(v, persist); }
        @JavascriptInterface public void setVolume(float v) { controls.setVolume(v); }
        @JavascriptInterface public void media(String what) { controls.media(what); }

        @JavascriptInterface public String recents() { return recents_().toString(); }
        private JSONObject recents_() { return MainActivity.this.recents(); }
        @JavascriptInterface public void kill(String pkg) {
            try { ((ActivityManager) getSystemService(Context.ACTIVITY_SERVICE)).killBackgroundProcesses(pkg); } catch (Exception ignored) { }
            forgetMru(pkg);
        }
        @JavascriptInterface public void openUsageAccess() {
            runOnUiThread(new Runnable() { @Override public void run() {
                try { startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)); } catch (Exception ignored) { }
            } });
        }

        @JavascriptInterface public void toast(final String s) {
            runOnUiThread(new Runnable() { @Override public void run() { Toast.makeText(MainActivity.this, s, Toast.LENGTH_SHORT).show(); } });
        }
    }
}
