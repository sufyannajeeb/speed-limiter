package com.example.speed;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.TextView;

/**
 * Full-screen red warning shown on top of other apps while the tracked speed is
 * above the configured limit. Requires the "Display over other apps" special
 * permission ({@link Settings#canDrawOverlays(Context)}).
 */
public final class OverspeedOverlay {

    private static final String TAG = "OverspeedOverlay";

    /** Called when the user dismisses the warning so the service can hold it back. */
    public interface DismissListener {
        void onDismissed();
    }

    private final Context context;
    private final WindowManager windowManager;
    private final DismissListener dismissListener;

    private View view;
    private TextView titleView;
    private TextView speedView;
    private TextView limitView;
    private TextView overView;
    private ObjectAnimator pulse;

    public OverspeedOverlay(Context context, DismissListener dismissListener) {
        this.context = context.getApplicationContext();
        this.dismissListener = dismissListener;
        this.windowManager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
    }

    /** @return true when the app is allowed to draw over other apps. */
    public static boolean canDraw(Context context) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || Settings.canDrawOverlays(context);
    }

    public boolean isShowing() {
        return view != null;
    }

    /**
     * Shows the full-screen warning (creating it on first use) and refreshes the
     * speed and limit read-out.
     */
    public void show(int speedKmh, int limitKmh) {
        if (windowManager == null || !canDraw(context)) {
            return;
        }
        if (view == null) {
            createView();
        }
        if (view == null) {
            return;
        }
        update(speedKmh, limitKmh);
    }

    private void createView() {
        View created = LayoutInflater.from(context).inflate(R.layout.overlay_overspeed, null);
        titleView = created.findViewById(R.id.overlayTitle);
        speedView = created.findViewById(R.id.overlaySpeed);
        limitView = created.findViewById(R.id.overlayLimit);
        overView = created.findViewById(R.id.overlayOver);

        Button dismiss = created.findViewById(R.id.overlayDismiss);
        if (dismiss != null) {
            dismiss.setOnClickListener(v -> {
                hide();
                if (dismissListener != null) {
                    dismissListener.onDismissed();
                }
            });
        }

        int windowType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                windowType,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            params.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }

        try {
            windowManager.addView(created, params);
        } catch (Exception e) {
            Log.w(TAG, "Could not add overspeed overlay", e);
            return;
        }
        view = created;
        startPulse();
    }

    /** Updates the read-out without recreating the window. */
    public void update(int speedKmh, int limitKmh) {
        if (view == null) {
            return;
        }
        int diff = Math.max(1, speedKmh - limitKmh);
        if (speedView != null) {
            speedView.setText(String.valueOf(speedKmh));
        }
        if (limitView != null) {
            limitView.setText(context.getString(R.string.overlay_limit, limitKmh));
        }
        if (overView != null) {
            overView.setText(context.getString(R.string.over_by, diff));
        }
    }

    public void hide() {
        stopPulse();
        if (view != null && windowManager != null) {
            try {
                windowManager.removeView(view);
            } catch (Exception ignored) {
                // Window already detached.
            }
        }
        view = null;
        titleView = null;
        speedView = null;
        limitView = null;
        overView = null;
    }

    private void startPulse() {
        if (titleView == null || (pulse != null && pulse.isRunning())) {
            return;
        }
        pulse = ObjectAnimator.ofFloat(titleView, View.ALPHA, 1f, 0.35f);
        pulse.setDuration(550L);
        pulse.setRepeatMode(ValueAnimator.REVERSE);
        pulse.setRepeatCount(ValueAnimator.INFINITE);
        pulse.start();
    }

    private void stopPulse() {
        if (pulse != null) {
            pulse.cancel();
            pulse = null;
        }
    }
}
