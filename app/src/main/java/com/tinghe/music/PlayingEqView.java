package com.tinghe.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

/**
 * Minimal 3-bar audio equalizer indicator for the currently playing row in song lists.
 * Smoothly animates while playing and eases down to a crisp static rest state when paused.
 */
final class PlayingEqView extends View {
    private static final float[] REST_HEIGHTS = {0.30f, 0.50f, 0.36f};
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bar = new RectF();
    private final float[] currentHeights = {0.30f, 0.50f, 0.36f};
    private boolean playing;

    PlayingEqView(Context context, int color) {
        super(context);
        paint.setColor(color);
        paint.setStyle(Paint.Style.FILL);
    }

    void setColor(int color) {
        if (paint.getColor() == color) return;
        paint.setColor(color);
        invalidate();
    }

    void setPlaying(boolean playing) {
        if (this.playing == playing) return;
        this.playing = playing;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float barW = w * 0.22f;
        float gap = (w - barW * 3f) * 0.5f;
        float radius = barW * 0.5f;
        float t = playing ? (SystemClock.uptimeMillis() % 1800L) / 1800f : 0f;

        float[] targets = playing ? new float[]{
                0.32f + 0.58f * (float) (0.5 + 0.5 * Math.sin(t * Math.PI * 2.0)),
                0.42f + 0.52f * (float) (0.5 + 0.5 * Math.sin(t * Math.PI * 2.0 + 2.1)),
                0.28f + 0.60f * (float) (0.5 + 0.5 * Math.sin(t * Math.PI * 2.0 + 4.2))
        } : REST_HEIGHTS;

        boolean settling = false;
        for (int i = 0; i < 3; i++) {
            float diff = targets[i] - currentHeights[i];
            if (playing) {
                currentHeights[i] += diff * 0.35f;
            } else if (Math.abs(diff) > 0.015f) {
                currentHeights[i] += diff * 0.28f;
                settling = true;
            } else {
                currentHeights[i] = targets[i];
            }
            float left = i * (barW + gap);
            float barH = Math.max(barW, h * currentHeights[i]);
            bar.set(left, h - barH, left + barW, h);
            canvas.drawRoundRect(bar, radius, radius, paint);
        }
        if (playing || settling) {
            postInvalidateOnAnimation();
        }
    }
}
