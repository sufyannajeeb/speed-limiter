package com.example.speed;

import android.content.Context;
import android.content.SharedPreferences;

/** Small typed wrapper around the app's SharedPreferences. */
public final class AppPrefs {

    private static final String PREFS_NAME = "speed_alert_prefs";

    public static final String KEY_LIMIT = "speed_limit_kmh";
    public static final String KEY_AUDIO_URI = "audio_uri";
    public static final String KEY_AUDIO_LABEL = "audio_label";
    public static final String KEY_VIBRATE = "vibrate";
    public static final String KEY_FULLSCREEN_ALERT = "fullscreen_alert";
    public static final String KEY_REPEAT_INTERVAL_SEC = "repeat_interval_sec";
    public static final String KEY_SERVICE_RUNNING = "service_running";
    public static final String KEY_LAST_SPEED = "last_speed";
    public static final String KEY_LAST_ACCURACY = "last_accuracy";
    public static final String KEY_LAST_GPS_STATUS = "last_gps_status";

    public static final int DEFAULT_LIMIT_KMH = 60;
    public static final int MIN_LIMIT_KMH = 5;
    public static final int MAX_LIMIT_KMH = 300;

    public static final int DEFAULT_REPEAT_INTERVAL_SEC = 10;
    public static final int MIN_REPEAT_INTERVAL_SEC = 5;
    public static final int MAX_REPEAT_INTERVAL_SEC = 60;

    private AppPrefs() {
    }

    public static SharedPreferences get(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static int getSpeedLimit(Context context) {
        int value = get(context).getInt(KEY_LIMIT, DEFAULT_LIMIT_KMH);
        return Math.max(MIN_LIMIT_KMH, Math.min(MAX_LIMIT_KMH, value));
    }

    public static void setSpeedLimit(Context context, int kmh) {
        int value = Math.max(MIN_LIMIT_KMH, Math.min(MAX_LIMIT_KMH, kmh));
        get(context).edit().putInt(KEY_LIMIT, value).apply();
    }

    /** @return custom audio content URI, or {@code null} when the bundled sound is used. */
    public static String getAudioUri(Context context) {
        String value = get(context).getString(KEY_AUDIO_URI, null);
        return value == null || value.isEmpty() ? null : value;
    }

    public static String getAudioLabel(Context context, String fallback) {
        String value = get(context).getString(KEY_AUDIO_LABEL, null);
        return value == null || value.isEmpty() ? fallback : value;
    }

    public static void setCustomAudio(Context context, String uri, String label) {
        get(context).edit()
                .putString(KEY_AUDIO_URI, uri)
                .putString(KEY_AUDIO_LABEL, label)
                .apply();
    }

    public static void clearCustomAudio(Context context, String defaultLabel) {
        get(context).edit()
                .remove(KEY_AUDIO_URI)
                .putString(KEY_AUDIO_LABEL, defaultLabel)
                .apply();
    }

    /**
     * @return seconds between repeated alerts while over the limit, or 0 when
     * repeating is disabled (the alert then sounds once per crossing).
     */
    public static int getRepeatIntervalSec(Context context) {
        int value = get(context).getInt(KEY_REPEAT_INTERVAL_SEC, DEFAULT_REPEAT_INTERVAL_SEC);
        if (value <= 0) {
            return 0;
        }
        return Math.max(MIN_REPEAT_INTERVAL_SEC, Math.min(MAX_REPEAT_INTERVAL_SEC, value));
    }

    public static void setRepeatIntervalSec(Context context, int seconds) {
        int value = seconds <= 0
                ? 0
                : Math.max(MIN_REPEAT_INTERVAL_SEC, Math.min(MAX_REPEAT_INTERVAL_SEC, seconds));
        get(context).edit().putInt(KEY_REPEAT_INTERVAL_SEC, value).apply();
    }

    public static boolean isVibrateEnabled(Context context) {
        return get(context).getBoolean(KEY_VIBRATE, true);
    }

    public static void setVibrateEnabled(Context context, boolean enabled) {
        get(context).edit().putBoolean(KEY_VIBRATE, enabled).apply();
    }

    /** Full-screen red warning over other apps while over the limit. */
    public static boolean isFullScreenAlertEnabled(Context context) {
        return get(context).getBoolean(KEY_FULLSCREEN_ALERT, true);
    }

    public static void setFullScreenAlertEnabled(Context context, boolean enabled) {
        get(context).edit().putBoolean(KEY_FULLSCREEN_ALERT, enabled).apply();
    }

    public static boolean wasServiceRunning(Context context) {
        return get(context).getBoolean(KEY_SERVICE_RUNNING, false);
    }

    public static void setServiceRunning(Context context, boolean running) {
        get(context).edit().putBoolean(KEY_SERVICE_RUNNING, running).apply();
    }
}
