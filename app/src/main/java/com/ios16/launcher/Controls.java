package com.ios16.launcher;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.bluetooth.BluetoothAdapter;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.List;

/** Real quick-settings actions behind the Control Center. */
final class Controls {
    private final Activity act;
    private final Context app;
    private final AudioManager audio;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private CameraManager camera;
    private String torchId;
    private volatile boolean torchOn;
    private long lastPersist;
    private boolean askedWrite;

    Controls(Activity a) {
        act = a;
        app = a.getApplicationContext();
        audio = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        try {
            camera = (CameraManager) app.getSystemService(Context.CAMERA_SERVICE);
            for (String id : camera.getCameraIdList()) {
                CameraCharacteristics cc = camera.getCameraCharacteristics(id);
                Boolean flash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                if (flash != null && flash && facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) { torchId = id; break; }
            }
            if (torchId != null) {
                camera.registerTorchCallback(new CameraManager.TorchCallback() {
                    @Override public void onTorchModeChanged(String id, boolean enabled) { if (id.equals(torchId)) torchOn = enabled; }
                }, ui);
            }
        } catch (Exception e) {
            torchId = null;
        }
    }

    private void toast(final String s) {
        act.runOnUiThread(new Runnable() { @Override public void run() { Toast.makeText(act, s, Toast.LENGTH_SHORT).show(); } });
    }

    private void start(final Intent i) {
        act.runOnUiThread(new Runnable() {
            @Override public void run() {
                try { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); act.startActivity(i); } catch (Exception e) { toast("Not available on this device"); }
            }
        });
    }

    // ----- state -----
    private boolean airplane() { return Settings.Global.getInt(app.getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) == 1; }
    private boolean mobileData() { return Settings.Global.getInt(app.getContentResolver(), "mobile_data", 1) == 1; }
    private boolean wifi() {
        try { WifiManager w = (WifiManager) app.getSystemService(Context.WIFI_SERVICE); return w != null && w.isWifiEnabled(); } catch (Exception e) { return false; }
    }
    private boolean bluetooth() {
        try { BluetoothAdapter b = BluetoothAdapter.getDefaultAdapter(); return b != null && b.isEnabled(); } catch (Exception e) { return false; }
    }
    private boolean rotationLocked() { return Settings.System.getInt(app.getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 1) == 0; }
    private boolean dnd() {
        NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        int f = nm.getCurrentInterruptionFilter();
        return f != NotificationManager.INTERRUPTION_FILTER_ALL && f != NotificationManager.INTERRUPTION_FILTER_UNKNOWN;
    }
    float brightness() {
        try { return Settings.System.getInt(app.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS) / 255f; } catch (Exception e) { return 0.5f; }
    }
    float volume() {
        int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        return max == 0 ? 0 : audio.getStreamVolume(AudioManager.STREAM_MUSIC) / (float) max;
    }

    JSONObject state() {
        JSONObject o = new JSONObject();
        try {
            o.put("air", airplane());
            o.put("data", mobileData());
            o.put("wifi", wifi());
            o.put("bt", bluetooth());
            o.put("lock", rotationLocked());
            o.put("dnd", dnd());
            o.put("torch", torchOn);
            o.put("bright", brightness());
            o.put("vol", volume());
            o.put("playing", audio.isMusicActive());
            String[] mi = mediaInfo();
            o.put("title", mi[0]);
            o.put("artist", mi[1]);
        } catch (Exception ignored) { }
        return o;
    }

    private String[] mediaInfo() {
        try {
            if (!NotifService.granted(app)) return new String[]{"", ""};
            MediaSessionManager m = (MediaSessionManager) app.getSystemService(Context.MEDIA_SESSION_SERVICE);
            List<MediaController> l = m.getActiveSessions(new ComponentName(app, NotifService.class));
            if (l != null && !l.isEmpty()) {
                MediaMetadata md = l.get(0).getMetadata();
                if (md != null) {
                    CharSequence t = md.getText(MediaMetadata.METADATA_KEY_TITLE);
                    CharSequence a = md.getText(MediaMetadata.METADATA_KEY_ARTIST);
                    return new String[]{t == null ? "" : t.toString(), a == null ? "" : a.toString()};
                }
            }
        } catch (Exception ignored) { }
        return new String[]{"", ""};
    }

    // ----- actions -----
    /** Returns {"on":bool,"momentary":bool}. */
    JSONObject toggle(String id) {
        boolean on = false, momentary = false;
        try {
            switch (id) {
                case "air":
                    start(new Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS));
                    on = airplane(); break;
                case "data":
                    start(Build.VERSION.SDK_INT >= 29 ? new Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY) : new Intent(Settings.ACTION_WIRELESS_SETTINGS));
                    on = mobileData(); break;
                case "wifi": on = toggleWifi(); break;
                case "bt": on = toggleBluetooth(); break;
                case "lock": on = toggleRotation(); break;
                case "dnd": on = toggleDnd(); break;
                case "torch": on = toggleTorch(); break;
                case "cast": start(new Intent(Settings.ACTION_CAST_SETTINGS)); momentary = true; break;
                case "timer": start(new Intent(android.provider.AlarmClock.ACTION_SHOW_TIMERS)); momentary = true; break;
                case "cam": start(new Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)); momentary = true; break;
                default: momentary = true;
            }
        } catch (Exception e) {
            toast("Not available on this device");
        }
        JSONObject o = new JSONObject();
        try { o.put("on", on); o.put("momentary", momentary); } catch (Exception ignored) { }
        return o;
    }

    private boolean toggleWifi() {
        WifiManager w = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
        boolean now = w != null && w.isWifiEnabled();
        if (Build.VERSION.SDK_INT < 29 && w != null) {
            w.setWifiEnabled(!now);
            return !now;
        }
        start(new Intent(Build.VERSION.SDK_INT >= 30 ? Settings.Panel.ACTION_WIFI : Settings.Panel.ACTION_INTERNET_CONNECTIVITY));
        return now;
    }

    private boolean toggleBluetooth() {
        BluetoothAdapter b = BluetoothAdapter.getDefaultAdapter();
        if (b == null) { toast("No Bluetooth on this device"); return false; }
        boolean now = b.isEnabled();
        if (Build.VERSION.SDK_INT >= 31 && act.checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) {
            act.requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT"}, 21);
            return now;
        }
        try {
            if (now) b.disable(); else b.enable();
            return !now;
        } catch (SecurityException e) {
            start(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
            return now;
        }
    }

    private boolean ensureWrite() {
        if (Settings.System.canWrite(app)) return true;
        if (!askedWrite) {
            askedWrite = true;
            toast("Allow \"Modify system settings\" for Launcher");
            start(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + app.getPackageName())));
        }
        return false;
    }

    private boolean toggleRotation() {
        boolean locked = rotationLocked();
        if (!ensureWrite()) return locked;
        Settings.System.putInt(app.getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, locked ? 1 : 0);
        return !locked;
    }

    private boolean toggleDnd() {
        NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        boolean now = dnd();
        if (!nm.isNotificationPolicyAccessGranted()) {
            toast("Allow Do Not Disturb access for Launcher");
            start(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS));
            return now;
        }
        nm.setInterruptionFilter(now ? NotificationManager.INTERRUPTION_FILTER_ALL : NotificationManager.INTERRUPTION_FILTER_PRIORITY);
        return !now;
    }

    private boolean toggleTorch() {
        if (camera == null || torchId == null) { toast("No flashlight on this device"); return false; }
        try {
            boolean want = !torchOn;
            camera.setTorchMode(torchId, want);
            torchOn = want;
            return want;
        } catch (Exception e) {
            toast("Flashlight is busy");
            return torchOn;
        }
    }

    void setBrightness(final float v, boolean persist) {
        final float c = Math.max(0.02f, Math.min(1f, v));
        act.runOnUiThread(new Runnable() {
            @Override public void run() {
                WindowManager.LayoutParams lp = act.getWindow().getAttributes();
                lp.screenBrightness = c;
                act.getWindow().setAttributes(lp);
            }
        });
        long now = System.currentTimeMillis();
        if (persist || now - lastPersist > 120) {
            lastPersist = now;
            if (ensureWrite()) {
                try {
                    Settings.System.putInt(app.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                    Settings.System.putInt(app.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, Math.round(c * 255f));
                } catch (Exception ignored) { }
            }
        }
    }

    /** Hand brightness back to the system once the user leaves the launcher. */
    void releaseWindowBrightness() {
        WindowManager.LayoutParams lp = act.getWindow().getAttributes();
        if (lp.screenBrightness != WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE && Settings.System.canWrite(app)) {
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
            act.getWindow().setAttributes(lp);
        }
    }

    void setVolume(float v) {
        int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        try { audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(Math.max(0f, Math.min(1f, v)) * max), 0); } catch (Exception ignored) { }
    }

    void media(String what) {
        int code = "prev".equals(what) ? KeyEvent.KEYCODE_MEDIA_PREVIOUS : "next".equals(what) ? KeyEvent.KEYCODE_MEDIA_NEXT : KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
    }
}
