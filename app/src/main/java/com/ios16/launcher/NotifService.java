package com.ios16.launcher;

import android.app.Notification;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import org.json.JSONArray;
import org.json.JSONObject;

/** Feeds real notifications to the launcher's notification shade. */
public class NotifService extends NotificationListenerService {
    static volatile NotifService inst;
    static volatile Runnable listener;

    @Override public void onListenerConnected() { inst = this; fire(); }
    @Override public void onListenerDisconnected() { if (inst == this) inst = null; fire(); }
    @Override public void onNotificationPosted(StatusBarNotification sbn) { fire(); }
    @Override public void onNotificationRemoved(StatusBarNotification sbn) { fire(); }

    private static void fire() {
        Runnable r = listener;
        if (r != null) r.run();
    }

    static boolean granted(Context c) {
        String flat = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
        return flat != null && flat.contains(c.getPackageName() + "/");
    }

    static JSONObject snapshot(Context c) {
        JSONObject out = new JSONObject();
        JSONArray items = new JSONArray();
        try {
            out.put("granted", granted(c));
            NotifService s = inst;
            if (s != null) {
                PackageManager pm = c.getPackageManager();
                StatusBarNotification[] list = s.getActiveNotifications();
                if (list != null) {
                    for (StatusBarNotification n : list) {
                        if (n.getPackageName().equals(c.getPackageName())) continue;
                        Notification no = n.getNotification();
                        if ((no.flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
                        Bundle ex = no.extras;
                        CharSequence title = ex.getCharSequence(Notification.EXTRA_TITLE);
                        CharSequence text = ex.getCharSequence(Notification.EXTRA_TEXT);
                        if (text == null) text = ex.getCharSequence(Notification.EXTRA_BIG_TEXT);
                        if (title == null && text == null) continue;
                        String label = n.getPackageName();
                        try { label = pm.getApplicationLabel(pm.getApplicationInfo(n.getPackageName(), 0)).toString(); } catch (Exception ignored) { }
                        JSONObject o = new JSONObject();
                        o.put("key", n.getKey());
                        o.put("pkg", n.getPackageName());
                        o.put("label", label);
                        o.put("title", title == null ? "" : title.toString());
                        o.put("text", text == null ? "" : text.toString());
                        o.put("when", n.getPostTime());
                        items.put(o);
                    }
                }
            }
            out.put("items", items);
        } catch (Exception e) {
            try { out.put("items", items); } catch (Exception ignored) { }
        }
        return out;
    }

    static void open(String key) {
        NotifService s = inst;
        if (s == null) return;
        try {
            for (StatusBarNotification n : s.getActiveNotifications()) {
                if (n.getKey().equals(key)) {
                    Notification no = n.getNotification();
                    if (no.contentIntent != null) no.contentIntent.send();
                    if ((no.flags & Notification.FLAG_AUTO_CANCEL) != 0) s.cancelNotification(key);
                    return;
                }
            }
        } catch (Exception ignored) { }
    }

    static void dismiss(String key) {
        NotifService s = inst;
        if (s != null) try { s.cancelNotification(key); } catch (Exception ignored) { }
    }

    static void clearAll() {
        NotifService s = inst;
        if (s != null) try { s.cancelAllNotifications(); } catch (Exception ignored) { }
    }
}
