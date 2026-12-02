package com.example.controller_app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;

import androidx.appcompat.widget.AppCompatSeekBar;

/**
 * SeekBar whose fill runs from the middle of the track to the thumb, for
 * values centered on zero (the rudder). Give it a progressDrawable with only a
 * background layer; the fill uses android:progressTint.
 */
public class CenteredSeekBar extends AppCompatSeekBar {

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF fillRect = new RectF();
    private final float cornerRadius;

    public CenteredSeekBar(Context context) {
        this(context, null);
    }

    public CenteredSeekBar(Context context, AttributeSet attrs) {
        this(context, attrs, androidx.appcompat.R.attr.seekBarStyle);
    }

    public CenteredSeekBar(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        cornerRadius = 4 * getResources().getDisplayMetrics().density;  // matches seekbar_track corners
    }

    @Override
    protected synchronized void onDraw(Canvas canvas) {
        // Track background and thumb.
        super.onDraw(canvas);

        // Fill exactly the area the track is drawn in (the SeekBar stretches the
        // track drawable, so its drawn size isn't the drawable's 4dp). Track bounds
        // are relative to the padded area.
        Drawable track = getProgressDrawable();
        if (track == null || getMax() <= 0) return;
        Rect t = track.getBounds();
        float left = getPaddingLeft() + t.left;
        float right = getPaddingLeft() + t.right;
        float top = getPaddingTop() + t.top;
        float bottom = getPaddingTop() + t.bottom;
        float centerX = (left + right) / 2f;
        float thumbX = left + (right - left) * getProgress() / (float) getMax();

        ColorStateList tint = getProgressTintList();
        fillPaint.setColor(tint != null
                ? tint.getColorForState(getDrawableState(), tint.getDefaultColor())
                : 0xFF2196F3);

        fillRect.set(Math.min(centerX, thumbX), top, Math.max(centerX, thumbX), bottom);
        canvas.drawRoundRect(fillRect, cornerRadius, cornerRadius, fillPaint);

        // Redraw the thumb so it sits on top of the fill, the same way AbsSeekBar draws it.
        Drawable thumb = getThumb();
        if (thumb != null) {
            int save = canvas.save();
            canvas.translate(getPaddingLeft() - getThumbOffset(), getPaddingTop());
            thumb.draw(canvas);
            canvas.restoreToCount(save);
        }
    }
}
