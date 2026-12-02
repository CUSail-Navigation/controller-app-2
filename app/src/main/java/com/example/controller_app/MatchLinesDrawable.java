package com.example.controller_app;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * The two thin vertical lines linking the Match lock to the sliders: one from
 * the mainsail track down to the top of the lock, one from the bottom of the
 * lock down to the jib track. Used as the background of the controls column,
 * so the sliders' tracks and thumbs draw on top of the line ends.
 */
public class MatchLinesDrawable extends Drawable {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float halfWidth;
    private boolean shown;
    private float x, sailTrackY, lockTop, lockBottom, jibTrackY;

    public MatchLinesDrawable(float lineWidthPx) {
        halfWidth = lineWidthPx / 2f;
    }

    /** Line positions, in the coordinates of the view this is the background of. */
    public void setPositions(float x, float sailTrackY, float lockTop, float lockBottom, float jibTrackY) {
        if (x == this.x && sailTrackY == this.sailTrackY && lockTop == this.lockTop
                && lockBottom == this.lockBottom && jibTrackY == this.jibTrackY) {
            return;
        }
        this.x = x;
        this.sailTrackY = sailTrackY;
        this.lockTop = lockTop;
        this.lockBottom = lockBottom;
        this.jibTrackY = jibTrackY;
        invalidateSelf();
    }

    public void setShown(boolean shown, int color) {
        this.shown = shown;
        paint.setColor(color);
        invalidateSelf();
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        if (!shown || lockBottom <= lockTop) return;  // not laid out yet
        canvas.drawRect(x - halfWidth, sailTrackY, x + halfWidth, lockTop, paint);
        canvas.drawRect(x - halfWidth, lockBottom, x + halfWidth, jibTrackY, paint);
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
    @Override public void setColorFilter(@Nullable ColorFilter cf) { paint.setColorFilter(cf); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
