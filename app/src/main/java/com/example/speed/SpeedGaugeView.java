package com.example.speed;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import java.util.Locale;

/**
 * Circular speedometer with animated progress arc, tick marks, limit marker
 * and a digital speed read-out. Turns red while over the configured limit.
 */
public class SpeedGaugeView extends View {

    private static final float START_ANGLE = 135f;
    private static final float SWEEP_ANGLE = 270f;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint speedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint captionPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbInnerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();

    private final int accentColor;
    private final int accentLightColor;
    private final int dangerColor;
    private final int textColor;
    private final int dimColor;
    private final int limitMarkerColor;

    private float displayedSpeed;
    private int limit = AppPrefs.DEFAULT_LIMIT_KMH;
    private boolean over;
    private ValueAnimator speedAnimator;

    public SpeedGaugeView(Context context) {
        this(context, null);
    }

    public SpeedGaugeView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public SpeedGaugeView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);

        accentColor = ContextCompat.getColor(context, R.color.speed_accent);
        accentLightColor = Color.parseColor("#9BD2FF");
        dangerColor = ContextCompat.getColor(context, R.color.speed_danger);
        textColor = ContextCompat.getColor(context, R.color.speed_text);
        dimColor = ContextCompat.getColor(context, R.color.speed_text_dim);
        limitMarkerColor = Color.parseColor("#E6FFFFFF");

        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
        trackPaint.setColor(Color.parseColor("#1FFFFFFF"));

        progressPaint.setStyle(Paint.Style.STROKE);
        progressPaint.setStrokeCap(Paint.Cap.ROUND);

        tickPaint.setStyle(Paint.Style.STROKE);
        tickPaint.setStrokeCap(Paint.Cap.ROUND);
        tickPaint.setColor(Color.parseColor("#38FFFFFF"));

        markerPaint.setStyle(Paint.Style.STROKE);
        markerPaint.setStrokeCap(Paint.Cap.ROUND);

        speedPaint.setTextAlign(Paint.Align.CENTER);
        speedPaint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        speedPaint.setColor(textColor);

        unitPaint.setTextAlign(Paint.Align.CENTER);
        unitPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        unitPaint.setColor(dimColor);

        captionPaint.setTextAlign(Paint.Align.CENTER);
        captionPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        captionPaint.setColor(dimColor);
        captionPaint.setLetterSpacing(0.08f);

        thumbPaint.setStyle(Paint.Style.FILL);
        thumbPaint.setColor(accentColor);
        thumbInnerPaint.setStyle(Paint.Style.FILL);
        thumbInnerPaint.setColor(Color.WHITE);
    }

    public void setLimit(int limitKmh) {
        int value = Math.max(5, limitKmh);
        if (limit != value) {
            limit = value;
            invalidate();
        }
    }

    public void setOver(boolean isOver) {
        if (over != isOver) {
            over = isOver;
            invalidate();
        }
    }

    public void setSpeed(float speedKmh) {
        if (!Float.isFinite(speedKmh) || speedKmh < 0f) {
            speedKmh = 0f;
        }
        if (speedAnimator != null) {
            speedAnimator.cancel();
        }
        speedAnimator = ValueAnimator.ofFloat(displayedSpeed, speedKmh);
        speedAnimator.setDuration(450L);
        speedAnimator.setInterpolator(new DecelerateInterpolator());
        speedAnimator.addUpdateListener(animation -> {
            displayedSpeed = (float) animation.getAnimatedValue();
            invalidate();
        });
        speedAnimator.start();
    }

    public void resetSpeed() {
        if (speedAnimator != null) {
            speedAnimator.cancel();
            speedAnimator = null;
        }
        displayedSpeed = 0f;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredHeight = (int) dp(300);
        int width = resolveSize(getSuggestedMinimumWidth(), widthMeasureSpec);
        int height = resolveSize(desiredHeight, heightMeasureSpec);
        setMeasuredDimension(width, height);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        float width = getWidth();
        float height = getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }

        float size = Math.min(width, height);
        float strokeWidth = Math.max(dp(10), size * 0.045f);
        float radius = size / 2f - strokeWidth - dp(10);
        float cx = width / 2f;
        float cy = height / 2f;
        float maxScale = maxScale();

        travelPaintWidths(strokeWidth);
        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius);

        // Background track.
        canvas.drawArc(arcRect, START_ANGLE, SWEEP_ANGLE, false, trackPaint);

        // Limit zone (red band between limit and max scale).
        if (limit < maxScale) {
            float limitAngle = START_ANGLE + SWEEP_ANGLE * (limit / maxScale);
            float zoneSweep = START_ANGLE + SWEEP_ANGLE - limitAngle;
            markerPaint.setStrokeWidth(strokeWidth * 0.42f);
            markerPaint.setColor(withAlpha(dangerColor, 0x66));
            canvas.drawArc(arcRect, limitAngle, zoneSweep, false, markerPaint);
        }

        // Tick marks.
        float tickOuter = radius - strokeWidth * 0.75f;
        tickPaint.setStrokeWidth(dp(1.5f));
        int step = maxScale >= 240 ? 40 : 20;
        for (int value = 0; value <= maxScale; value += step) {
            float fraction = value / maxScale;
            double radians = Math.toRadians(START_ANGLE + SWEEP_ANGLE * fraction);
            float cos = (float) Math.cos(radians);
            float sin = (float) Math.sin(radians);
            float tickLength = value % (step * 2) == 0 ? dp(10) : dp(6);
            float inner = tickOuter - tickLength;
            tickPaint.setColor(fraction <= fractionOf(displayedSpeed, maxScale)
                    ? withAlpha(over ? dangerColor : accentColor, 0xCC)
                    : Color.parseColor("#38FFFFFF"));
            canvas.drawLine(
                    cx + cos * inner, cy + sin * inner,
                    cx + cos * tickOuter, cy + sin * tickOuter,
                    tickPaint);
        }

        // Progress arc.
        float fraction = fractionOf(displayedSpeed, maxScale);
        if (fraction > 0.001f) {
            progressPaint.setStrokeWidth(strokeWidth);
            if (over) {
                progressPaint.setShader(null);
                progressPaint.setColor(dangerColor);
            } else {
                SweepGradient gradient = new SweepGradient(cx, cy,
                        new int[]{accentLightColor, accentColor, accentColor},
                        new float[]{0f, 0.65f, 1f});
                Matrix matrix = new Matrix();
                matrix.setRotate(START_ANGLE, cx, cy);
                gradient.setLocalMatrix(matrix);
                progressPaint.setShader(gradient);
            }
            canvas.drawArc(arcRect, START_ANGLE, SWEEP_ANGLE * fraction, false, progressPaint);
            progressPaint.setShader(null);
        }

        // Limit marker.
        if (limit <= maxScale) {
            float limitAngle = START_ANGLE + SWEEP_ANGLE * (limit / maxScale);
            double radians = Math.toRadians(limitAngle);
            float cos = (float) Math.cos(radians);
            float sin = (float) Math.sin(radians);
            markerPaint.setShader(null);
            markerPaint.setStrokeWidth(dp(2.5f));
            markerPaint.setColor(limitMarkerColor);
            float outer = radius + strokeWidth / 2f + dp(1);
            float inner = radius - strokeWidth / 2f - dp(2);
            canvas.drawLine(
                    cx + cos * inner, cy + sin * inner,
                    cx + cos * outer, cy + sin * outer,
                    markerPaint);
        }

        // Moving thumb at the current speed.
        if (displayedSpeed > 0.5f) {
            float angle = START_ANGLE + SWEEP_ANGLE * fraction;
            double radians = Math.toRadians(angle);
            float x = cx + (float) Math.cos(radians) * radius;
            float y = cy + (float) Math.sin(radians) * radius;
            thumbPaint.setColor(over ? dangerColor : accentColor);
            canvas.drawCircle(x, y, dp(9), thumbPaint);
            canvas.drawCircle(x, y, dp(3.5f), thumbInnerPaint);
        }

        drawReadout(canvas, cx, cy, radius);
    }

    private void drawReadout(Canvas canvas, float cx, float cy, float radius) {
        float speedSize = radius * 0.72f;
        speedPaint.setTextSize(speedSize);
        speedPaint.setColor(over ? dangerColor : textColor);

        String speedText = String.format(Locale.getDefault(), "%.0f", displayedSpeed);
        float speedBaseline = cy + speedSize * 0.30f;
        canvas.drawText(speedText, cx, speedBaseline, speedPaint);

        float unitSize = Math.max(dp(12), radius * 0.15f);
        unitPaint.setTextSize(unitSize);
        unitPaint.setColor(over ? withAlpha(dangerColor, 0xE6) : dimColor);
        float unitBaseline = speedBaseline + unitSize + dp(2);
        canvas.drawText(getContext().getString(R.string.speed_unit), cx, unitBaseline, unitPaint);

        float captionSize = Math.max(dp(10), radius * 0.11f);
        captionPaint.setTextSize(captionSize);
        captionPaint.setColor(over ? dangerColor : dimColor);
        String caption = over
                ? getContext().getString(R.string.status_over).toUpperCase(Locale.getDefault())
                : getContext().getString(R.string.alert_limit_label).toUpperCase(Locale.getDefault())
                + " " + limit + " " + getContext().getString(R.string.speed_unit);
        canvas.drawText(caption, cx, unitBaseline + captionSize + dp(8), captionPaint);
    }

    private void travelPaintWidths(float strokeWidth) {
        trackPaint.setStrokeWidth(strokeWidth);
        progressPaint.setStrokeWidth(strokeWidth);
        markerPaint.setStrokeWidth(strokeWidth);
    }

    private float maxScale() {
        int scale = Math.max(120, limit * 2);
        return (float) (Math.ceil(scale / 20.0) * 20);
    }

    private static float fractionOf(float speed, float maxScale) {
        if (maxScale <= 0f) {
            return 0f;
        }
        return Math.max(0f, Math.min(1f, speed / maxScale));
    }

    private static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
