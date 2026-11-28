// SPDX-License-Identifier: Apache-2.0
// Copyright The PortalPilot Authors

package io.github.randallyanh.portalpilot;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.animation.PathInterpolator;
import android.widget.CompoundButton;

/**
 * An on/off switch drawn the modern way (filled track, thumb inside it), so it looks the same
 * on every phone instead of picking up each maker's dated framework style. It is a real
 * CompoundButton: clicks, keyboard and TalkBack ("switch, on") work as usual.
 */
final class Toggle extends CompoundButton {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF track = new RectF();
    private final RectF outline = new RectF();
    private final float density;
    private final int trackOn, thumbOn, trackOff, thumbOff;
    private float position;            // 0 = off, 1 = on (animated)
    private ValueAnimator animator;

    /** For layout tools; the app uses the constructor with colours. */
    Toggle(Context context) {
        this(context, false, 0xFF2A5BD7, 0xFFFFFFFF, 0xFFE2E3EA, 0xFF767A84);
    }

    Toggle(Context context, boolean checked, int trackOn, int thumbOn, int trackOff, int thumbOff) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;
        this.trackOn = trackOn;
        this.thumbOn = thumbOn;
        this.trackOff = trackOff;
        this.thumbOff = thumbOff;
        setButtonDrawable(null);
        setBackground(null);
        setStateListAnimator(null);
        setPadding(0, 0, 0, 0);
        setMinimumWidth(0);
        setMinimumHeight(0);
        setChecked(checked);
        position = checked ? 1 : 0;
    }

    @Override
    public void setChecked(boolean checked) {
        boolean changed = checked != isChecked();
        super.setChecked(checked);
        // Called by the superclass constructor before this class is set up.
        if (paint == null || !changed) return;
        if (animator != null) animator.cancel();
        if (!isAttachedToWindow()) {
            position = checked ? 1 : 0;
            invalidate();
            return;
        }
        animator = ValueAnimator.ofFloat(position, checked ? 1 : 0);
        animator.setDuration(180);
        animator.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
        animator.addUpdateListener(a -> {
            position = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return "android.widget.Switch";
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        // 52 x 32 track inside a 48 dp tall touch target.
        setMeasuredDimension(resolveSize(dp(60), widthSpec), resolveSize(dp(48), heightSpec));
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = dp(52), h = dp(32);
        float left = getWidth() - w - dp(4);
        float top = (getHeight() - h) / 2f;
        track.set(left, top, left + w, top + h);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(blend(trackOff, trackOn, position));
        canvas.drawRoundRect(track, h / 2, h / 2, paint);
        if (position < 1) {
            // Outline of the "off" track fades out as it turns on.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
            paint.setColor(withAlpha(thumbOff, 1 - position));
            float inset = dp(1);
            outline.set(track.left + inset, track.top + inset, track.right - inset, track.bottom - inset);
            canvas.drawRoundRect(outline, h / 2 - inset, h / 2 - inset, paint);
        }

        float radius = dp(8) + dp(4) * position + (isPressed() ? dp(2) : 0);
        float cx = track.left + dp(16) + dp(20) * position;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(blend(thumbOff, thumbOn, position));
        canvas.drawCircle(cx, track.centerY(), radius, paint);
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        setAlpha(enabled ? 1f : 0.38f);
    }

    private float dp(float v) { return v * density; }
    private int dp(int v) { return Math.round(v * density); }

    static int blend(int a, int b, float t) {
        int ar = (a >> 16) & 0xff, ag = (a >> 8) & 0xff, ab = a & 0xff, aa = (a >>> 24);
        int br = (b >> 16) & 0xff, bg = (b >> 8) & 0xff, bb = b & 0xff, ba = (b >>> 24);
        return (Math.round(aa + (ba - aa) * t) << 24) | (Math.round(ar + (br - ar) * t) << 16)
                | (Math.round(ag + (bg - ag) * t) << 8) | Math.round(ab + (bb - ab) * t);
    }

    static int withAlpha(int colour, float alpha) {
        return (Math.round((colour >>> 24) * alpha) << 24) | (colour & 0x00FFFFFF);
    }
}
