package com.tinghe.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

/**
 * Floating glass mini-player container inspired by Apple Music & Salt Player.
 * Renders an ultra-thin hairline progress bar along the bottom edge and supports
 * left/right horizontal swipe to skip tracks and upward swipe to expand the player.
 */
final class OrbitMiniPlayerLayout extends FrameLayout {
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();
    private final RectF progressRect = new RectF();
    private final float barHeight;
    private final float insetX;
    private final float swipeThreshold;
    private final int touchSlop;

    private float progress; // 0..1
    private boolean showProgress;
    private float downX;
    private float downY;
    private boolean swipingHorizontal;
    private boolean swipingUp;
    private Runnable onSwipeNext;
    private Runnable onSwipePrev;
    private Runnable onSwipeUp;

    OrbitMiniPlayerLayout(Context context) {
        super(context);
        float dp = context.getResources().getDisplayMetrics().density;
        barHeight = 2.2f * dp;
        insetX = 16f * dp;
        swipeThreshold = 56f * dp;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        trackPaint.setStyle(Paint.Style.FILL);
        progressPaint.setStyle(Paint.Style.FILL);
        setWillNotDraw(false);
    }

    void setOrbitColors(int progressColor, int trackColor) {
        progressPaint.setColor(progressColor);
        trackPaint.setColor(trackColor);
        invalidate();
    }

    void setOrbitProgress(float ratio, boolean visible) {
        float clamped = Math.max(0f, Math.min(1f, ratio));
        if (showProgress == visible && Math.abs(progress - clamped) < 0.001f) return;
        showProgress = visible;
        progress = clamped;
        invalidate();
    }

    void setSwipeListeners(Runnable onNext, Runnable onPrev, Runnable onExpand) {
        this.onSwipeNext = onNext;
        this.onSwipePrev = onPrev;
        this.onSwipeUp = onExpand;
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                downX = ev.getRawX();
                downY = ev.getRawY();
                swipingHorizontal = false;
                swipingUp = false;
            }
            case MotionEvent.ACTION_MOVE -> {
                float dx = ev.getRawX() - downX;
                float dy = ev.getRawY() - downY;
                if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.25f) {
                    swipingHorizontal = true;
                    return true;
                }
                if (dy < -touchSlop * 1.4f && Math.abs(dy) > Math.abs(dx) * 1.3f) {
                    swipingUp = true;
                    return true;
                }
            }
            default -> {}
        }
        return super.onInterceptTouchEvent(ev);
    }

    @Override public boolean onTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_MOVE -> {
                float dx = ev.getRawX() - downX;
                float dy = ev.getRawY() - downY;
                if (swipingHorizontal) {
                    setTranslationX(Math.max(-swipeThreshold * 1.2f, Math.min(swipeThreshold * 1.2f, dx * 0.45f)));
                    return true;
                }
                if (swipingUp && dy < 0) {
                    setTranslationY(Math.max(-swipeThreshold * 0.7f, dy * 0.35f));
                    return true;
                }
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                float dx = ev.getRawX() - downX;
                float dy = ev.getRawY() - downY;
                boolean commitNext = swipingHorizontal && ev.getActionMasked() == MotionEvent.ACTION_UP && dx <= -swipeThreshold;
                boolean commitPrev = swipingHorizontal && ev.getActionMasked() == MotionEvent.ACTION_UP && dx >= swipeThreshold;
                boolean commitUp = swipingUp && ev.getActionMasked() == MotionEvent.ACTION_UP && dy <= -swipeThreshold * 0.65f;
                swipingHorizontal = false;
                swipingUp = false;
                animate().translationX(0f).translationY(0f).setDuration(180L).start();
                if (commitNext && onSwipeNext != null) {
                    onSwipeNext.run();
                    return true;
                }
                if (commitPrev && onSwipePrev != null) {
                    onSwipePrev.run();
                    return true;
                }
                if (commitUp && onSwipeUp != null) {
                    onSwipeUp.run();
                    return true;
                }
                if (getTranslationX() != 0f || getTranslationY() != 0f) return true;
            }
            default -> {}
        }
        return super.onTouchEvent(ev);
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (!showProgress || getWidth() <= 0 || getHeight() <= 0) return;
        float w = getWidth();
        float h = getHeight();
        float left = insetX;
        float right = Math.max(left + 1f, w - insetX);
        float bottom = h - 1.5f;
        float top = bottom - barHeight;
        float radius = barHeight * 0.5f;

        trackRect.set(left, top, right, bottom);
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint);

        if (progress > 0f) {
            float fillRight = left + (right - left) * progress;
            progressRect.set(left, top, Math.max(left + barHeight, fillRight), bottom);
            canvas.drawRoundRect(progressRect, radius, radius, progressPaint);
        }
    }
}
