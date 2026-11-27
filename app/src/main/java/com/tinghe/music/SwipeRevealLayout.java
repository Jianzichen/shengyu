package com.tinghe.music;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.TextView;

final class SwipeRevealLayout extends FrameLayout {
    private final View foreground;
    private final TextView actionButton;
    private final int actionWidth;
    private final int touchSlop;
    private float downX;
    private float downY;
    private float startTx;
    private boolean opened;

    SwipeRevealLayout(Context context, View content, String actionLabel, int actionBg, int actionInk, Runnable onAction) {
        this(context, content, actionLabel, actionBg, actionInk, 0, onAction);
    }

    SwipeRevealLayout(Context context, View content, String actionLabel, int actionBg, int actionInk,
                      int cornerDp, Runnable onAction) {
        super(context);
        float density = context.getResources().getDisplayMetrics().density;
        actionWidth = Math.round(84 * density);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        actionButton = new TextView(context);
        actionButton.setText(actionLabel);
        actionButton.setTextSize(13);
        actionButton.setTextColor(actionInk);
        actionButton.setGravity(Gravity.CENTER);
        if (cornerDp > 0) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(actionBg);
            bg.setCornerRadius(cornerDp * density);
            actionButton.setBackground(bg);
        } else {
            actionButton.setBackgroundColor(actionBg);
        }
        actionButton.setVisibility(INVISIBLE);
        actionButton.setOnClickListener(v -> {
            close();
            if (onAction != null) onAction.run();
        });
        LayoutParams actionParams = new LayoutParams(actionWidth, LayoutParams.MATCH_PARENT, Gravity.END);
        addView(actionButton, actionParams);

        foreground = content;
        addView(foreground, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    void close() {
        opened = false;
        foreground.animate().translationX(0f).setDuration(180)
                .withEndAction(() -> actionButton.setVisibility(INVISIBLE)).start();
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                downX = ev.getX();
                downY = ev.getY();
                startTx = foreground.getTranslationX();
            }
            case MotionEvent.ACTION_MOVE -> {
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.25f) {
                    if (dx < 0 || opened) actionButton.setVisibility(VISIBLE);
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
            }
            case MotionEvent.ACTION_UP -> {
                if (opened && ev.getX() < getWidth() - actionWidth) {
                    close();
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
                float dx = ev.getX() - downX;
                float tx = Math.max(-actionWidth, Math.min(0f, startTx + dx));
                actionButton.setVisibility(tx < -1f ? VISIBLE : INVISIBLE);
                foreground.setTranslationX(tx);
                return true;
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                getParent().requestDisallowInterceptTouchEvent(false);
                boolean shouldOpen = foreground.getTranslationX() < -actionWidth * 0.42f;
                opened = shouldOpen;
                if (shouldOpen) {
                    actionButton.setVisibility(VISIBLE);
                    foreground.animate().translationX(-actionWidth).setDuration(180).start();
                } else {
                    close();
                }
                return true;
            }
            default -> { return super.onTouchEvent(ev); }
        }
    }
}
