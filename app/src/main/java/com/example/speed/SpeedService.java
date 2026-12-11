package com.example.speed;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

/**
 * Foreground service that listens to GPS, displays the live speed in an ongoing
 * notification and plays the alert sound when the configured limit is reached.
 */
public class SpeedService extends Service implements LocationListener {

    private static final String TAG = "SpeedService";

    public static final String ACTION_START = "com.example.speed.action.START";
    public static final String ACTION_STOP = "com.example.speed.action.STOP";
    public static final String ACTION_RELOAD = "com.example.speed.action.RELOAD";

    public static final String ACTION_SPEED_UPDATE = "com.example.speed.action.SPEED_UPDATE";
    public static final String EXTRA_SPEED = "extra_speed";
    public static final String EXTRA_LIMIT = "extra_limit";
    public static final String EXTRA_OVER = "extra_over";
    public static final String EXTRA_ACCURACY = "extra_accuracy";
    public static final String EXTRA_GPS_STATUS = "extra_gps_status";

    public static final String GPS_FIX = "fix";
    public static final String GPS_SEARCHING = "searching";
    public static final String GPS_DISABLED = "disabled";
    public static final String GPS_STOPPED = "stopped";

    private static final String CHANNEL_ID = "speed_alert_service";
    private static final String ALERT_CHANNEL_ID = "speed_alert_alerts";
    private static final int NOTIFICATION_ID = 4210;
    private static final int ALERT_NOTIFICATION_ID = 4211;
    private static final long MIN_ALERT_GAP_MS = 3_000L;
    private static final float REARM_HYSTERESIS_KMH = 5f;
    private static final float MAX_PLAUSIBLE_SPEED_KMH = 500f;
    private static final float MAX_ALERT_ACCURACY_METERS = 70f;

    private static volatile boolean running;

    private LocationManager locationManager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock wakeLock;

    private boolean tracking;
    private float smoothedSpeedKmh;
    private float lastAccuracy = -1f;
    private Location lastLocation;
    private long lastFixAt;
    private long lastAlertAt;
    private boolean alertArmed = true;

    private String lastStatus;
    private long lastNotificationAt;
    private int lastNotifiedSpeed = -1;
    private int lastNotifiedLimit = -1;
    private String lastNotifiedStatus;
    private boolean lastNotifiedOver;

    private OverspeedOverlay overspeedOverlay;
    private long overlaySuppressUntil;

    public static boolean isRunning() {
        return running;
    }

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!tracking) {
                return;
            }
            String status = currentGpsStatus();
            if (!status.equals(lastStatus)) {
                lastStatus = status;
                broadcastState(status);
                maybeUpdateNotification(true);
            } else {
                maybeUpdateNotification(false);
            }
            handler.postDelayed(this, 1000L);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
        createNotificationChannel();
        overspeedOverlay = new OverspeedOverlay(this, this::onOverlayDismissed);
        AppPrefs.setServiceRunning(this, true);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null && intent.getAction() != null
                ? intent.getAction()
                : ACTION_START;

        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }

        try {
            startForegroundCompat(buildNotification(
                    Math.round(smoothedSpeedKmh),
                    AppPrefs.getSpeedLimit(this),
                    currentGpsStatus(),
                    false));
        } catch (Exception e) {
            Log.e(TAG, "Unable to start foreground service", e);
            stopSelf();
            return START_NOT_STICKY;
        }

        if (ACTION_RELOAD.equals(action)) {
            alertArmed = true;
            lastAlertAt = 0L;
            cancelAlertNotification();
            if (overspeedOverlay != null && !AppPrefs.isFullScreenAlertEnabled(this)) {
                overspeedOverlay.hide();
            }
            maybeUpdateNotification(true);
            broadcastState(currentGpsStatus());
            return START_STICKY;
        }

        startTracking();
        return START_STICKY;
    }

    private void startForegroundCompat(Notification notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void startTracking() {
        if (tracking) {
            return;
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "Location permission missing, stopping service");
            stopSelf();
            return;
        }
        try {
            locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper());
        } catch (SecurityException e) {
            Log.e(TAG, "Location permission rejected", e);
            stopSelf();
            return;
        } catch (Exception e) {
            Log.e(TAG, "GPS provider unavailable", e);
        }

        tracking = true;
        acquireWakeLock();
        handler.removeCallbacks(ticker);
        handler.post(ticker);
        lastStatus = currentGpsStatus();
        broadcastState(lastStatus);
        maybeUpdateNotification(true);
    }

    @SuppressLint("MissingPermission")
    private void acquireWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            return;
        }
        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        if (powerManager == null) {
            return;
        }
        wakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK, "SpeedAlert::GpsWakeLock");
        wakeLock.setReferenceCounted(false);
        wakeLock.acquire();
    }

    private void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        wakeLock = null;
    }

    @Override
    public void onLocationChanged(Location location) {
        if (location == null) {
            return;
        }

        float rawKmh;
        if (location.hasSpeed()) {
            rawKmh = location.getSpeed() * 3.6f;
        } else if (lastLocation != null && location.getTime() > lastLocation.getTime()) {
            float meters = lastLocation.distanceTo(location);
            long seconds = location.getTime() - lastLocation.getTime();
            rawKmh = (meters / (seconds / 1000f)) * 3.6f;
        } else {
            rawKmh = 0f;
        }

        if (!Float.isFinite(rawKmh) || rawKmh < 0f || rawKmh > MAX_PLAUSIBLE_SPEED_KMH) {
            rawKmh = 0f;
        }

        if (smoothedSpeedKmh == 0f) {
            smoothedSpeedKmh = rawKmh;
        } else {
            smoothedSpeedKmh += 0.4f * (rawKmh - smoothedSpeedKmh);
        }

        lastLocation = location;
        lastFixAt = SystemClock.elapsedRealtime();
        lastAccuracy = location.hasAccuracy() ? location.getAccuracy() : -1f;
        lastStatus = GPS_FIX;

        int limit = AppPrefs.getSpeedLimit(this);
        boolean over = smoothedSpeedKmh >= limit;
        boolean accuracyOk = lastAccuracy < 0f || lastAccuracy <= MAX_ALERT_ACCURACY_METERS;

        long now = SystemClock.elapsedRealtime();

        if (!over) {
            cancelAlertNotification();
        }

        updateOverspeedOverlay(Math.round(smoothedSpeedKmh), limit, over && accuracyOk);

        if (over && accuracyOk) {
            int repeatSec = AppPrefs.getRepeatIntervalSec(this);
            boolean firstAlert = alertArmed;
            boolean repeatDue = !firstAlert && repeatSec > 0
                    && now - lastAlertAt >= repeatSec * 1000L;
            boolean gapOk = lastAlertAt == 0L || now - lastAlertAt >= MIN_ALERT_GAP_MS;
            if ((firstAlert || repeatDue) && gapOk) {
                triggerAlert(Math.round(smoothedSpeedKmh), limit);
                alertArmed = false;
                lastAlertAt = now;
            }
        }
        if (smoothedSpeedKmh < limit - REARM_HYSTERESIS_KMH) {
            alertArmed = true;
        }

        AppPrefs.get(this).edit()
                .putFloat(AppPrefs.KEY_LAST_SPEED, smoothedSpeedKmh)
                .putFloat(AppPrefs.KEY_LAST_ACCURACY, lastAccuracy)
                .putString(AppPrefs.KEY_LAST_GPS_STATUS, GPS_FIX)
                .apply();

        broadcastState(GPS_FIX);
        maybeUpdateNotification(false);
    }

    /**
     * Shows the full-screen red warning while over the limit (and allowed), or
     * hides it once the speed is back within the limit.
     */
    private void updateOverspeedOverlay(int speed, int limit, boolean over) {
        if (overspeedOverlay == null) {
            return;
        }
        if (!over) {
            overlaySuppressUntil = 0L;
            overspeedOverlay.hide();
            return;
        }
        if (!AppPrefs.isFullScreenAlertEnabled(this) || !OverspeedOverlay.canDraw(this)) {
            overspeedOverlay.hide();
            return;
        }
        if (SystemClock.elapsedRealtime() < overlaySuppressUntil) {
            return;
        }
        overspeedOverlay.show(speed, limit);
    }

    private void onOverlayDismissed() {
        int repeatSec = AppPrefs.getRepeatIntervalSec(this);
        long hold = repeatSec > 0 ? repeatSec * 1000L : Long.MAX_VALUE / 4;
        overlaySuppressUntil = SystemClock.elapsedRealtime() + Math.max(5_000L, hold);
    }

    private void triggerAlert(int speed, int limit) {
        AudioPlayer.playAlert(this);
        if (AppPrefs.isVibrateEnabled(this)) {
            vibrate();
        }
        maybeUpdateNotification(true);
        showAlertNotification(speed, limit);
    }

    private void showAlertNotification(int speed, int limit) {
        if (!canPostNotifications()) {
            return;
        }
        int diff = Math.max(1, speed - limit);

        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPending = PendingIntent.getActivity(
                this, 3, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_speed)
                .setContentTitle(getString(R.string.alert_notification_title))
                .setContentText(getString(R.string.alert_notification_text, speed, limit))
                .setStyle(new NotificationCompat.BigTextStyle()
                        .bigText(getString(R.string.alert_notification_big, diff)))
                .setContentIntent(openPending)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setOnlyAlertOnce(false)
                .build();
        try {
            NotificationManagerCompat.from(this).notify(ALERT_NOTIFICATION_ID, notification);
        } catch (SecurityException e) {
            Log.w(TAG, "Alert notification not permitted", e);
        }
    }

    private void cancelAlertNotification() {
        try {
            NotificationManagerCompat.from(this).cancel(ALERT_NOTIFICATION_ID);
        } catch (Exception ignored) {
            // Notification manager unavailable.
        }
    }

    private boolean canPostNotifications() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                || ContextCompat.checkSelfPermission(this,
                Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    private void vibrate() {
        try {
            Vibrator vibrator;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                VibratorManager manager =
                        (VibratorManager) getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                vibrator = manager != null ? manager.getDefaultVibrator() : null;
            } else {
                vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (vibrator != null && vibrator.hasVibrator()) {
                long[] pattern = {0L, 350L, 180L, 350L};
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1));
                } else {
                    vibrator.vibrate(pattern, -1);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Vibration failed", e);
        }
    }

    private String currentGpsStatus() {
        if (locationManager == null) {
            return GPS_DISABLED;
        }
        if (!locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            return GPS_DISABLED;
        }
        if (lastFixAt == 0L
                || SystemClock.elapsedRealtime() - lastFixAt > 5000L) {
            return GPS_SEARCHING;
        }
        return GPS_FIX;
    }

    private void broadcastState(String status) {
        int limit = AppPrefs.getSpeedLimit(this);
        boolean over = smoothedSpeedKmh >= limit;

        Intent intent = new Intent(ACTION_SPEED_UPDATE);
        intent.setPackage(getPackageName());
        intent.putExtra(EXTRA_SPEED, smoothedSpeedKmh);
        intent.putExtra(EXTRA_LIMIT, limit);
        intent.putExtra(EXTRA_OVER, over);
        intent.putExtra(EXTRA_ACCURACY, lastAccuracy);
        intent.putExtra(EXTRA_GPS_STATUS, status);
        sendBroadcast(intent);
    }

    private void maybeUpdateNotification(boolean force) {
        long now = SystemClock.elapsedRealtime();
        int speed = Math.round(smoothedSpeedKmh);
        int limit = AppPrefs.getSpeedLimit(this);
        String status = lastStatus != null ? lastStatus : GPS_SEARCHING;
        boolean over = smoothedSpeedKmh >= limit;

        boolean unchanged = speed == lastNotifiedSpeed
                && limit == lastNotifiedLimit
                && status.equals(lastNotifiedStatus)
                && over == lastNotifiedOver;

        if (!force && unchanged && now - lastNotificationAt < 2000L) {
            return;
        }
        if (!force && now - lastNotificationAt < 1000L) {
            return;
        }

        lastNotificationAt = now;
        lastNotifiedSpeed = speed;
        lastNotifiedLimit = limit;
        lastNotifiedStatus = status;
        lastNotifiedOver = over;

        Notification notification = buildNotification(speed, limit, status, over);
        try {
            if (canPostNotifications()) {
                NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification);
            }
        } catch (SecurityException e) {
            Log.w(TAG, "Notification update not permitted", e);
        }
    }

    private Notification buildNotification(int speed, int limit, String status, boolean over) {
        String text;
        if (GPS_DISABLED.equals(status)) {
            text = getString(R.string.notification_gps_off);
        } else if (over) {
            text = getString(R.string.notification_over_limit, speed, limit);
        } else if (GPS_SEARCHING.equals(status)) {
            text = getString(R.string.notification_searching, limit);
        } else {
            text = getString(R.string.notification_speed, speed, limit);
        }

        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPending = PendingIntent.getActivity(
                this, 1, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(this, SpeedService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(
                this, 2, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_speed)
                .setContentTitle(getString(R.string.notification_title))
                .setContentText(text)
                .setContentIntent(openPending)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .addAction(0, getString(R.string.action_stop), stopPending)
                .build();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.notification_channel_description));
        channel.setSound(null, null);
        channel.enableVibration(false);
        channel.setShowBadge(false);
        manager.createNotificationChannel(channel);

        NotificationChannel alertChannel = new NotificationChannel(
                ALERT_CHANNEL_ID,
                getString(R.string.notification_channel_alert_name),
                NotificationManager.IMPORTANCE_HIGH);
        alertChannel.setDescription(getString(R.string.notification_channel_alert_description));
        // The alert audio is played by the app itself; the channel only provides the banner.
        alertChannel.setSound(null, null);
        alertChannel.enableVibration(false);
        alertChannel.setShowBadge(true);
        manager.createNotificationChannel(alertChannel);
    }

    @Override
    public void onDestroy() {
        tracking = false;
        handler.removeCallbacksAndMessages(null);

        if (locationManager != null) {
            try {
                locationManager.removeUpdates(this);
            } catch (Exception ignored) {
                // permission revoked
            }
        }
        releaseWakeLock();
        AudioPlayer.stop();
        cancelAlertNotification();
        if (overspeedOverlay != null) {
            overspeedOverlay.hide();
            overspeedOverlay = null;
        }

        running = false;
        AppPrefs.setServiceRunning(this, false);
        AppPrefs.get(this).edit()
                .putFloat(AppPrefs.KEY_LAST_SPEED, 0f)
                .putString(AppPrefs.KEY_LAST_GPS_STATUS, GPS_STOPPED)
                .apply();
        broadcastState(GPS_STOPPED);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
