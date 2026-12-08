package com.example.speed;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.slider.Slider;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private SpeedGaugeView gauge;
    private TextView gpsStatus;
    private TextView limitValue;
    private TextView deltaValue;
    private TextView deltaCaption;
    private TextView overSubtitle;
    private TextView overDeviation;
    private View overBanner;
    private MaterialButton toggleButton;

    private ObjectAnimator bannerPulse;
    private boolean receiverRegistered;

    private String pendingAudioUri;
    private String pendingAudioLabel;
    private TextView dialogAudioNameView;

    private final BroadcastReceiver speedReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String status = intent.getStringExtra(SpeedService.EXTRA_GPS_STATUS);
            if (SpeedService.GPS_STOPPED.equals(status)) {
                updateRunningUi(false);
                renderIdle();
                return;
            }
            updateRunningUi(true);
            renderSpeed(
                    intent.getFloatExtra(SpeedService.EXTRA_SPEED, 0f),
                    intent.getIntExtra(SpeedService.EXTRA_LIMIT,
                            AppPrefs.getSpeedLimit(MainActivity.this)),
                    intent.getBooleanExtra(SpeedService.EXTRA_OVER, false),
                    intent.getFloatExtra(SpeedService.EXTRA_ACCURACY, -1f),
                    status);
        }
    };

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(),
                    result -> {
                        if (hasLocationPermission()) {
                            proceedIfLocationReady();
                        } else {
                            Toast.makeText(this, R.string.location_permission_required,
                                    Toast.LENGTH_LONG).show();
                        }
                    });

    private final ActivityResultLauncher<String[]> audioPicker =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null) {
                    return;
                }
                try {
                    getContentResolver().takePersistableUriPermission(
                            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) {
                    // Some providers do not support persistable permissions.
                }
                pendingAudioUri = uri.toString();
                pendingAudioLabel = queryDisplayName(uri);
                if (dialogAudioNameView != null) {
                    dialogAudioNameView.setText(pendingAudioLabel);
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);

        gauge = findViewById(R.id.gauge);
        gpsStatus = findViewById(R.id.gpsStatus);
        limitValue = findViewById(R.id.limitValue);
        deltaValue = findViewById(R.id.deltaValue);
        deltaCaption = findViewById(R.id.deltaCaption);
        overSubtitle = findViewById(R.id.overSubtitle);
        overDeviation = findViewById(R.id.overDeviation);
        overBanner = findViewById(R.id.overBanner);
        toggleButton = findViewById(R.id.toggleButton);

        View scroll = findViewById(R.id.scroll);
        ViewCompat.setOnApplyWindowInsetsListener(scroll, (v, insets) -> {
            int bottom = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), bottom);
            return insets;
        });

        toggleButton.setOnClickListener(v -> {
            if (SpeedService.isRunning()) {
                stopTracking();
            } else {
                requestStart();
            }
        });

        findViewById(R.id.limitCard).setOnClickListener(v -> showSettingsDialog());

        updateLimitUi();
        gauge.setLimit(AppPrefs.getSpeedLimit(this));
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!receiverRegistered) {
            IntentFilter filter = new IntentFilter(SpeedService.ACTION_SPEED_UPDATE);
            ContextCompat.registerReceiver(this, speedReceiver, filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED);
            receiverRegistered = true;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        clearStaleStateIfNeeded();
        renderFromPrefs();
    }

    /**
     * A force-stop or a killed process skips {@link SpeedService#onDestroy()}, which
     * leaves "running" flags and a frozen speed in preferences. Clear them whenever the
     * service is known not to be running so the UI and the button start from idle.
     */
    private void clearStaleStateIfNeeded() {
        if (SpeedService.isRunning()) {
            return;
        }
        if (!AppPrefs.wasServiceRunning(this)) {
            return;
        }
        AppPrefs.setServiceRunning(this, false);
        AppPrefs.get(this).edit()
                .putFloat(AppPrefs.KEY_LAST_SPEED, 0f)
                .putFloat(AppPrefs.KEY_LAST_ACCURACY, -1f)
                .putString(AppPrefs.KEY_LAST_GPS_STATUS, SpeedService.GPS_STOPPED)
                .apply();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (receiverRegistered) {
            unregisterReceiver(speedReceiver);
            receiverRegistered = false;
        }
    }

    @Override
    protected void onDestroy() {
        stopBannerPulse();
        super.onDestroy();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_main, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_settings) {
            showSettingsDialog();
            return true;
        }
        if (id == R.id.action_overlay) {
            requestOverlayPermission();
            return true;
        }
        if (id == R.id.action_battery) {
            openBatterySettings();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private boolean hasLocationPermission() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean isGpsEnabled() {
        LocationManager manager = (LocationManager) getSystemService(LOCATION_SERVICE);
        return manager != null
                && manager.isProviderEnabled(LocationManager.GPS_PROVIDER);
    }

    private void requestStart() {
        List<String> missing = new ArrayList<>();
        if (!hasLocationPermission()) {
            missing.add(Manifest.permission.ACCESS_FINE_LOCATION);
            missing.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!missing.isEmpty()) {
            permissionLauncher.launch(missing.toArray(new String[0]));
            return;
        }
        proceedIfLocationReady();
    }

    private void proceedIfLocationReady() {
        if (!isGpsEnabled()) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.gps_off_title)
                    .setMessage(R.string.gps_off_message)
                    .setPositiveButton(R.string.open_settings, (dialog, which) -> {
                        try {
                            startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
                        } catch (Exception e) {
                            Toast.makeText(this, R.string.could_not_open_settings,
                                    Toast.LENGTH_SHORT).show();
                        }
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
            return;
        }
        startTracking();
        promptOverlayPermissionIfNeeded();
    }

    private void startTracking() {
        Intent intent = new Intent(this, SpeedService.class);
        intent.setAction(SpeedService.ACTION_START);
        try {
            ContextCompat.startForegroundService(this, intent);
            updateRunningUi(true);
            renderSpeed(0f, AppPrefs.getSpeedLimit(this), false, -1f,
                    SpeedService.GPS_SEARCHING);
        } catch (Exception e) {
            Toast.makeText(this, R.string.could_not_start_service, Toast.LENGTH_LONG).show();
        }
    }

    private void stopTracking() {
        stopService(new Intent(this, SpeedService.class));
        updateRunningUi(false);
        renderIdle();
    }

    private void updateRunningUi(boolean running) {
        toggleButton.setText(running ? R.string.stop_tracking : R.string.start_tracking);
    }

    private void updateLimitUi() {
        int limit = AppPrefs.getSpeedLimit(this);
        limitValue.setText(getString(R.string.limit_format, limit));
        gauge.setLimit(limit);
    }

    private void renderFromPrefs() {
        updateLimitUi();
        if (!SpeedService.isRunning()) {
            updateRunningUi(false);
            renderIdle();
            return;
        }
        updateRunningUi(true);
        String status = AppPrefs.get(this).getString(
                AppPrefs.KEY_LAST_GPS_STATUS, SpeedService.GPS_SEARCHING);
        float speed = AppPrefs.get(this).getFloat(AppPrefs.KEY_LAST_SPEED, 0f);
        float accuracy = AppPrefs.get(this).getFloat(AppPrefs.KEY_LAST_ACCURACY, -1f);
        int limit = AppPrefs.getSpeedLimit(this);
        boolean over = speed >= limit;
        renderSpeed(speed, limit, over, accuracy, status);
    }

    private void renderIdle() {
        gauge.setOver(false);
        gauge.resetSpeed();
        setOverBannerVisible(false);
        gpsStatus.setText(R.string.gps_idle);
        deltaValue.setText(R.string.status_ready);
        deltaValue.setTextColor(ContextCompat.getColor(this, R.color.speed_text));
        deltaCaption.setText(R.string.status_ready);
        deltaCaption.setTextColor(ContextCompat.getColor(this, R.color.speed_text_dim));
        updateLimitUi();
    }

    private void renderSpeed(float speedKmh, int limit, boolean over,
                             float accuracy, @Nullable String status) {
        updateLimitUi();
        gauge.setOver(over);
        gauge.setSpeed(speedKmh);
        setOverBannerVisible(over);

        int speed = Math.round(speedKmh);
        if (over) {
            int diff = Math.max(1, speed - limit);
            overDeviation.setText(getString(R.string.over_by, diff));
            overSubtitle.setText(R.string.over_banner_subtitle);
            deltaValue.setText(getString(R.string.delta_over, diff));
            deltaValue.setTextColor(ContextCompat.getColor(this, R.color.speed_danger));
            deltaCaption.setText(R.string.status_over);
            deltaCaption.setTextColor(ContextCompat.getColor(this, R.color.speed_danger));
        } else {
            deltaValue.setText(R.string.delta_within);
            deltaValue.setTextColor(ContextCompat.getColor(this, R.color.speed_success));
            deltaCaption.setText(R.string.status_within);
            deltaCaption.setTextColor(ContextCompat.getColor(this, R.color.speed_text_dim));
        }

        renderGpsStatus(status, accuracy);
    }

    private void renderGpsStatus(@Nullable String status, float accuracy) {
        if (SpeedService.GPS_DISABLED.equals(status)) {
            gpsStatus.setText(R.string.gps_disabled);
        } else if (SpeedService.GPS_SEARCHING.equals(status)) {
            gpsStatus.setText(R.string.gps_searching);
        } else if (SpeedService.GPS_FIX.equals(status)) {
            if (accuracy > 0f) {
                gpsStatus.setText(getString(R.string.gps_fix, accuracy));
            } else {
                gpsStatus.setText(R.string.gps_locked);
            }
        } else {
            gpsStatus.setText(R.string.gps_idle);
        }
    }

    private void setOverBannerVisible(boolean visible) {
        if (visible) {
            if (overBanner.getVisibility() != View.VISIBLE) {
                overBanner.setVisibility(View.VISIBLE);
            }
            startBannerPulse();
        } else {
            overBanner.setVisibility(View.GONE);
            stopBannerPulse();
        }
    }

    private void startBannerPulse() {
        if (bannerPulse != null && bannerPulse.isRunning()) {
            return;
        }
        bannerPulse = ObjectAnimator.ofFloat(overBanner, View.ALPHA, 1f, 0.55f);
        bannerPulse.setDuration(700L);
        bannerPulse.setRepeatMode(ValueAnimator.REVERSE);
        bannerPulse.setRepeatCount(ValueAnimator.INFINITE);
        bannerPulse.start();
    }

    private void stopBannerPulse() {
        if (bannerPulse != null) {
            bannerPulse.cancel();
            bannerPulse = null;
        }
        overBanner.setAlpha(1f);
    }

    private void showSettingsDialog() {
        View view = getLayoutInflater().inflate(R.layout.sheet_settings, null);
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        dialog.setContentView(view);

        TextInputLayout limitLayout = view.findViewById(R.id.limitLayout);
        TextInputEditText limitInput = view.findViewById(R.id.limitInput);
        TextView audioName = view.findViewById(R.id.audioName);
        MaterialButton chooseAudio = view.findViewById(R.id.chooseAudio);
        MaterialButton resetAudio = view.findViewById(R.id.resetAudio);
        MaterialButton testAudio = view.findViewById(R.id.testAudio);
        MaterialCheckBox vibrateCheck = view.findViewById(R.id.vibrateCheck);
        MaterialCheckBox fullscreenCheck = view.findViewById(R.id.fullscreenCheck);
        MaterialCheckBox repeatSwitch = view.findViewById(R.id.repeatSwitch);
        Slider repeatSlider = view.findViewById(R.id.repeatSlider);
        TextView repeatValue = view.findViewById(R.id.repeatValue);

        repeatSwitch.setText(R.string.repeat_switch);

        pendingAudioUri = AppPrefs.getAudioUri(this);
        pendingAudioLabel = AppPrefs.getAudioLabel(this, getString(R.string.default_audio));
        dialogAudioNameView = audioName;
        audioName.setText(pendingAudioLabel);

        limitInput.setText(String.valueOf(AppPrefs.getSpeedLimit(this)));
        limitInput.setSelection(limitInput.getText() != null ? limitInput.getText().length() : 0);
        vibrateCheck.setChecked(AppPrefs.isVibrateEnabled(this));
        fullscreenCheck.setChecked(AppPrefs.isFullScreenAlertEnabled(this));

        int storedRepeat = AppPrefs.getRepeatIntervalSec(this);
        int repeatSeed = storedRepeat > 0 ? storedRepeat : AppPrefs.DEFAULT_REPEAT_INTERVAL_SEC;
        repeatSlider.setValue(clampToStep(repeatSeed));
        repeatSwitch.setChecked(storedRepeat > 0);
        updateRepeatUi(repeatSwitch, repeatSlider, repeatValue);

        repeatSwitch.setOnCheckedChangeListener((button, checked) ->
                updateRepeatUi(repeatSwitch, repeatSlider, repeatValue));
        repeatSlider.addOnChangeListener((slider, value, fromUser) ->
                updateRepeatUi(repeatSwitch, repeatSlider, repeatValue));

        int[] presets = {40, 60, 80, 100};
        int[] presetIds = {R.id.preset40, R.id.preset60, R.id.preset80, R.id.preset100};
        for (int i = 0; i < presets.length; i++) {
            final int speed = presets[i];
            view.findViewById(presetIds[i]).setOnClickListener(v -> {
                limitLayout.setError(null);
                limitInput.setText(String.valueOf(speed));
                limitInput.setSelection(limitInput.getText().length());
            });
        }

        chooseAudio.setOnClickListener(v ->
                audioPicker.launch(new String[]{"audio/*"}));

        resetAudio.setOnClickListener(v -> {
            pendingAudioUri = null;
            pendingAudioLabel = getString(R.string.default_audio);
            audioName.setText(pendingAudioLabel);
        });

        testAudio.setOnClickListener(v ->
                AudioPlayer.play(this, pendingAudioUri));

        view.findViewById(R.id.cancelButton).setOnClickListener(v -> dialog.dismiss());

        view.findViewById(R.id.saveButton).setOnClickListener(v -> {
            Integer parsed = parseLimit(limitInput.getText() != null
                    ? limitInput.getText().toString() : "");
            if (parsed == null) {
                limitLayout.setError(getString(R.string.invalid_limit));
                limitInput.requestFocus();
                return;
            }
            limitLayout.setError(null);

            int repeatSeconds = repeatSwitch.isChecked()
                    ? Math.round(repeatSlider.getValue())
                    : 0;

            AppPrefs.setSpeedLimit(this, parsed);
            AppPrefs.setRepeatIntervalSec(this, repeatSeconds);
            AppPrefs.setVibrateEnabled(this, vibrateCheck.isChecked());
            AppPrefs.setFullScreenAlertEnabled(this, fullscreenCheck.isChecked());
            if (TextUtils.isEmpty(pendingAudioUri)) {
                AppPrefs.clearCustomAudio(this, getString(R.string.default_audio));
            } else {
                AppPrefs.setCustomAudio(this, pendingAudioUri, pendingAudioLabel);
            }

            updateLimitUi();
            reloadServiceSettings();
            renderFromPrefs();
            Toast.makeText(this, R.string.settings_saved, Toast.LENGTH_SHORT).show();
            dialog.dismiss();
            promptOverlayPermissionIfNeeded();
        });

        dialog.setOnDismissListener(ignored -> dialogAudioNameView = null);
        dialog.setOnShowListener(ignored -> {
            View sheet = dialog.findViewById(
                    com.google.android.material.R.id.design_bottom_sheet);
            if (sheet != null) {
                BottomSheetBehavior<View> behavior = BottomSheetBehavior.from(sheet);
                behavior.setSkipCollapsed(true);
                behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
            }
        });
        dialog.show();
    }

    private void updateRepeatUi(MaterialCheckBox repeatSwitch, Slider repeatSlider,
                                TextView repeatValue) {
        boolean enabled = repeatSwitch.isChecked();
        repeatSlider.setEnabled(enabled);
        repeatSlider.setAlpha(enabled ? 1f : 0.4f);
        repeatValue.setText(enabled
                ? getString(R.string.repeat_every, Math.round(repeatSlider.getValue()))
                : getString(R.string.repeat_off));
    }

    private float clampToStep(int seconds) {
        int clamped = Math.max(AppPrefs.MIN_REPEAT_INTERVAL_SEC,
                Math.min(AppPrefs.MAX_REPEAT_INTERVAL_SEC, seconds));
        int stepped = Math.round(clamped / 5f) * 5;
        return Math.max(AppPrefs.MIN_REPEAT_INTERVAL_SEC,
                Math.min(AppPrefs.MAX_REPEAT_INTERVAL_SEC, stepped));
    }

    @Nullable
    private Integer parseLimit(String text) {
        try {
            int value = Integer.parseInt(text.trim());
            if (value < AppPrefs.MIN_LIMIT_KMH || value > AppPrefs.MAX_LIMIT_KMH) {
                return null;
            }
            return value;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void reloadServiceSettings() {
        if (!SpeedService.isRunning()) {
            return;
        }
        try {
            Intent intent = new Intent(this, SpeedService.class);
            intent.setAction(SpeedService.ACTION_RELOAD);
            startService(intent);
        } catch (Exception ignored) {
            // Service will pick up new settings on the next start anyway.
        }
    }

    private String queryDisplayName(Uri uri) {
        String name = null;
        if ("content".equals(uri.getScheme())) {
            try (Cursor cursor = getContentResolver().query(
                    uri, new String[]{OpenableColumns.DISPLAY_NAME},
                    null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (index >= 0) {
                        name = cursor.getString(index);
                    }
                }
            } catch (Exception ignored) {
                // fall back to last path segment
            }
        }
        if (TextUtils.isEmpty(name)) {
            name = uri.getLastPathSegment();
        }
        return TextUtils.isEmpty(name) ? getString(R.string.custom_audio) : name;
    }

    /** Asks for the "Display over other apps" permission used by the full-screen warning. */
    private void promptOverlayPermissionIfNeeded() {
        if (!AppPrefs.isFullScreenAlertEnabled(this) || OverspeedOverlay.canDraw(this)) {
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.overlay_permission_title)
                .setMessage(R.string.overlay_permission_message)
                .setPositiveButton(R.string.overlay_permission_allow,
                        (dialog, which) -> requestOverlayPermission())
                .setNegativeButton(R.string.overlay_permission_not_now, null)
                .show();
    }

    private void requestOverlayPermission() {
        if (OverspeedOverlay.canDraw(this)) {
            Toast.makeText(this, R.string.overlay_already_enabled, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
            } catch (Exception ignored) {
                Toast.makeText(this, R.string.could_not_open_settings,
                        Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void openBatterySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Exception ignored) {
                Toast.makeText(this, R.string.could_not_open_settings,
                        Toast.LENGTH_SHORT).show();
            }
        }
    }
}
