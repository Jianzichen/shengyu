package com.tinghe.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

final class WaveformSeekView extends View {
    interface OnSeekListener {
        void onSeeking(long positionMs);
        void onSeekCommitted(long positionMs);
    }

    private static final int BARS = 48;
    private final float[] profile = new float[BARS];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int playedColor = 0xff3e7c6b;
    private int unplayedColor = 0x261d2228;
    private long durationMs;
    private long positionMs;
    private boolean dragging;
    private OnSeekListener listener;

    WaveformSeekView(Context context) {
        super(context);
        paint.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < BARS; i++) {
            double h = 0.28 + Math.abs(Math.sin(i * 0.42) * 0.44 + Math.cos(i * 0.95) * 0.28);
            profile[i] = (float) Math.min(1.0, Math.max(0.22, h));
        }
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
        float padX = getPaddingLeft();
        float usableW = Math.max(1f, w - padX - getPaddingRight());
        float step = usableW / BARS;
        float barW = Math.max(2f, step * 0.56f);
        paint.setStrokeWidth(barW);

        float ratio = durationMs > 0 ? Math.max(0f, Math.min(1f, positionMs / (float) durationMs)) : 0f;
        int playedIndex = Math.round(ratio * BARS);
        float centerY = h * 0.5f;
        float maxHalfH = (h - getPaddingTop() - getPaddingBottom()) * 0.44f;

        for (int i = 0; i < BARS; i++) {
            float x = padX + step * (i + 0.5f);
            float half = Math.max(barW * 0.5f, profile[i] * maxHalfH);
            paint.setColor(i < playedIndex ? playedColor : unplayedColor);
            canvas.drawLine(x, centerY - half, x, centerY + half, paint);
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
                getParent().requestDisallowInterceptTouchEvent(true);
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
                getParent().requestDisallowInterceptTouchEvent(false);
                positionMs = target;
                invalidate();
                if (listener != null) listener.onSeekCommitted(target);
                return true;
            }
            default -> { return super.onTouchEvent(event); }
        }
    }
}
