package com.tinghe.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/**
 * Apple Music / Salt Player minimal hairline seek bar.
 * Rests at a crisp 3.5dp pill track and smoothly expands to 7.5dp while dragging.
 */
final class WaveformSeekView extends View {
    interface OnSeekListener {
        void onSeeking(long positionMs);
        void onSeekCommitted(long positionMs);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();
    private final RectF fillRect = new RectF();
    private final float idleHeightPx;
    private final float activeHeightPx;

    private int playedColor = 0xF2FFFFFF;
    private int unplayedColor = 0x3DFFFFFF;
    private long durationMs;
    private long positionMs;
    private boolean dragging;
    private float expandFraction; // 0..1 smooth interpolation
    private OnSeekListener listener;

    WaveformSeekView(Context context) {
        super(context);
        float dp = context.getResources().getDisplayMetrics().density;
        idleHeightPx = 3.5f * dp;
        activeHeightPx = 7.5f * dp;
        paint.setStyle(Paint.Style.FILL);
    }

    void setColors(int played, int unplayed) {
        playedColor = played;
        unplayedColor = unplayed;
        invalidate();
    }

    void setOnSeekListener(OnSeekListener listener) {
        this.listener = listener;
    }

    void setProgress(long position, long duration) {
        durationMs = Math.max(0, duration);
        if (!dragging) {
            positionMs = Math.max(0, durationMs > 0 ? Math.min(position, durationMs) : position);
            invalidate();
        }
    }

    boolean isDragging() { return dragging; }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float targetExpand = dragging ? 1f : 0f;
        if (Math.abs(targetExpand - expandFraction) > 0.01f) {
            expandFraction += (targetExpand - expandFraction) * 0.28f;
            postInvalidateOnAnimation();
        } else {
            expandFraction = targetExpand;
        }

        float padL = getPaddingLeft();
        float padR = getPaddingRight();
        float usableW = Math.max(1f, w - padL - padR);
        float trackH = idleHeightPx + (activeHeightPx - idleHeightPx) * expandFraction;
        float radius = trackH * 0.5f;
        float top = (h - trackH) * 0.5f;
        float bottom = top + trackH;

        trackRect.set(padL, top, padL + usableW, bottom);
        paint.setColor(unplayedColor);
        canvas.drawRoundRect(trackRect, radius, radius, paint);

        float ratio = durationMs > 0 ? Math.max(0f, Math.min(1f, positionMs / (float) durationMs)) : 0f;
        float fillW = Math.max(ratio > 0f ? trackH : 0f, usableW * ratio);
        if (fillW > 0f) {
            fillRect.set(padL, top, Math.min(padL + usableW, padL + fillW), bottom);
            paint.setColor(playedColor);
            canvas.drawRoundRect(fillRect, radius, radius, paint);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled() || durationMs <= 0) return false;
        float usableW = Math.max(1f, getWidth() - getPaddingLeft() - getPaddingRight());
        float ratio = Math.max(0f, Math.min(1f, (event.getX() - getPaddingLeft()) / usableW));
        long target = Math.round(ratio * durationMs);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                dragging = true;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                positionMs = target;
                invalidate();
                if (listener != null) listener.onSeeking(target);
                return true;
            }
            case MotionEvent.ACTION_MOVE -> {
                positionMs = target;
                invalidate();
                if (listener != null) listener.onSeeking(target);
                return true;
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                positionMs = target;
                invalidate();
                if (listener != null) listener.onSeekCommitted(target);
                return true;
            }
            default -> {
                return super.onTouchEvent(event);
            }
        }
    }
}
