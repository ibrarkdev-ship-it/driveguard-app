package com.driveguard.app;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;

/**
 * Big animated status circle:
 *  - danger:  fast expanding rings (alarm pulse)
 *  - warning: slower rings
 *  - ok/idle: gentle breathing glow
 *  - color fades smoothly between states, emoji "pops" when it changes
 */
public class StatusOrbView extends View {

    private final Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint emojiPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int color = StatusInfo.colorFor(StatusInfo.Level.UNKNOWN);
    private String emoji = StatusInfo.UNKNOWN.emoji;
    private StatusInfo.Level level = StatusInfo.Level.UNKNOWN;
    private float phase = 0f;
    private float emojiScale = 1f;
    private ValueAnimator pulse;
    private ValueAnimator colorAnim;

    public StatusOrbView(Context c) { this(c, null); }

    public StatusOrbView(Context c, AttributeSet a) {
        super(c, a);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(dp(3));
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(dp(2));
        edge.setColor(0x40FFFFFF);
        emojiPaint.setTextAlign(Paint.Align.CENTER);
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    public void setStatus(StatusInfo s) {
        if (!s.emoji.equals(emoji)) {
            emoji = s.emoji;
            ValueAnimator pop = ValueAnimator.ofFloat(0.4f, 1f);
            pop.setDuration(450);
            pop.setInterpolator(new OvershootInterpolator(2.5f));
            pop.addUpdateListener(a -> { emojiScale = (float) a.getAnimatedValue(); invalidate(); });
            pop.start();
        }
        if (s.color() != color) {
            if (colorAnim != null) colorAnim.cancel();
            colorAnim = ValueAnimator.ofObject(new ArgbEvaluator(), color, s.color());
            colorAnim.setDuration(500);
            colorAnim.addUpdateListener(a -> { color = (int) a.getAnimatedValue(); invalidate(); });
            colorAnim.start();
        }
        if (s.level != level) {
            level = s.level;
            restartPulse();
        }
        invalidate();
    }

    private void restartPulse() {
        if (pulse != null) pulse.cancel();
        long period;
        switch (level) {
            case DANGER: period = 900; break;
            case WARNING: period = 1500; break;
            case OK: period = 3200; break;
            case IDLE: period = 2600; break;
            default: period = 0;
        }
        if (period == 0 || !isAttachedToWindow()) { phase = 0f; return; }
        pulse = ValueAnimator.ofFloat(0f, 1f);
        pulse.setDuration(period);
        pulse.setRepeatCount(ValueAnimator.INFINITE);
        pulse.setInterpolator(new LinearInterpolator());
        pulse.addUpdateListener(a -> { phase = (float) a.getAnimatedValue(); invalidate(); });
        pulse.start();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        restartPulse();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (pulse != null) pulse.cancel();
        if (colorAnim != null) colorAnim.cancel();
        super.onDetachedFromWindow();
    }

    private static int shade(int c, float f) { // f > 1 lighter, < 1 darker
        int r = Math.min(255, (int) (Color.red(c) * f));
        int g = Math.min(255, (int) (Color.green(c) * f));
        int b = Math.min(255, (int) (Color.blue(c) * f));
        return Color.rgb(r, g, b);
    }

    private static int alpha(int c, float a) {
        return Color.argb(Math.max(0, Math.min(255, (int) (a * 255))), Color.red(c), Color.green(c), Color.blue(c));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        float cx = w / 2f, cy = h / 2f;
        float r = Math.min(w, h) * 0.29f;

        if (level == StatusInfo.Level.DANGER || level == StatusInfo.Level.WARNING) {
            for (int i = 0; i < 3; i++) { // expanding rings
                float t = (phase + i / 3f) % 1f;
                ring.setColor(alpha(color, (1f - t) * 0.6f));
                canvas.drawCircle(cx, cy, r + t * r * 0.7f, ring);
            }
        } else if (level == StatusInfo.Level.OK || level == StatusInfo.Level.IDLE) {
            float breathe = (float) (0.5 + 0.5 * Math.sin(phase * 2 * Math.PI));
            glow.setColor(alpha(color, 0.10f + 0.12f * breathe));
            canvas.drawCircle(cx, cy, r * (1.12f + 0.08f * breathe), glow);
            glow.setColor(alpha(color, 0.06f));
            canvas.drawCircle(cx, cy, r * 1.38f, glow);
        }

        core.setShader(new RadialGradient(cx - r * 0.3f, cy - r * 0.35f, r * 1.5f,
                shade(color, 1.35f), shade(color, 0.55f), Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, r, core);
        canvas.drawCircle(cx, cy, r - dp(1), edge);

        emojiPaint.setTextSize(r * 0.95f * emojiScale);
        Paint.FontMetrics fm = emojiPaint.getFontMetrics();
        canvas.drawText(emoji, cx, cy - (fm.ascent + fm.descent) / 2f, emojiPaint);
    }
}
