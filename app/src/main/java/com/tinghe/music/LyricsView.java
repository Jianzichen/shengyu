package com.tinghe.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import java.util.ArrayList;
import java.util.List;

/**
 * Smooth auto-scrolling synchronized lyrics view.
 * Tapping anywhere invokes onTap (returns to vinyl cover); dragging scrolls
 * manually and automatically resumes sync tracking after 3 seconds.
 */
final class LyricsView extends View {
    private static final long MANUAL_SCROLL_HOLD_MS = 3_000L;

    private final TextPaint mainPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint transPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint emptyPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final List<StaticLayout> mainLayouts = new ArrayList<>();
    private final List<StaticLayout> transLayouts = new ArrayList<>();
    private final List<Float> lineCenters = new ArrayList<>();
    private final int touchSlop;

    private Lyrics.Document document = Lyrics.Document.EMPTY;
    private boolean loading;
    private int activeIndex = -1;
    private int inkColor = Color.BLACK;
    private int mutedColor = Color.GRAY;
    private int accentColor = 0xFFD95338;
    private float scrollY;
    private float targetScrollY;
    private float maxScrollY;
    private int layoutWidth;
    private boolean dragging;
    private float downX;
    private float downY;
    private float lastTouchY;
    private long manualScrollUntil;
    private Runnable onTap;

    LyricsView(Context context) {
        super(context);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        float sp = context.getResources().getDisplayMetrics().scaledDensity;
        mainPaint.setTextSize(16f * sp);
        transPaint.setTextSize(12.5f * sp);
        emptyPaint.setTextSize(14.5f * sp);
        emptyPaint.setTextAlign(Paint.Align.CENTER);
        setContentDescription("歌词视图，轻点返回封面");
    }

    void setPalette(int ink, int muted, int accent) {
        this.inkColor = ink;
        this.mutedColor = muted;
        this.accentColor = accent;
        invalidate();
    }

    void setOnTapListener(Runnable listener) {
        this.onTap = listener;
    }

    void setLoading(boolean loading) {
        if (this.loading == loading) return;
        this.loading = loading;
        if (loading) {
            document = Lyrics.Document.EMPTY;
            activeIndex = -1;
            mainLayouts.clear();
            transLayouts.clear();
            lineCenters.clear();
            scrollY = 0f;
            targetScrollY = 0f;
        }
        invalidate();
    }

    void setDocument(Lyrics.Document doc, long currentPositionMs) {
        this.loading = false;
        this.document = doc == null ? Lyrics.Document.EMPTY : doc;
        this.activeIndex = Lyrics.activeIndex(this.document, currentPositionMs);
        this.manualScrollUntil = 0L;
        rebuildLayouts();
        if (activeIndex >= 0 && activeIndex < lineCenters.size()) {
            scrollY = lineCenters.get(activeIndex);
            targetScrollY = scrollY;
        } else {
            scrollY = 0f;
            targetScrollY = 0f;
        }
        invalidate();
    }

    void setPosition(long positionMs) {
        if (document.isEmpty() || !document.synced()) return;
        int next = Lyrics.activeIndex(document, positionMs);
        if (next != activeIndex) {
            activeIndex = next;
            if (activeIndex >= 0 && activeIndex < lineCenters.size()
                    && !dragging && SystemClock.elapsedRealtime() >= manualScrollUntil) {
                targetScrollY = lineCenters.get(activeIndex);
            }
            invalidate();
        }
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w != layoutWidth) {
            layoutWidth = w;
            rebuildLayouts();
            if (activeIndex >= 0 && activeIndex < lineCenters.size()) {
                scrollY = lineCenters.get(activeIndex);
                targetScrollY = scrollY;
            }
        }
    }

    private void rebuildLayouts() {
        mainLayouts.clear();
        transLayouts.clear();
        lineCenters.clear();
        maxScrollY = 0f;
        if (document.isEmpty() || layoutWidth <= 0) return;

        float dp = getResources().getDisplayMetrics().density;
        int contentWidth = Math.max(1, layoutWidth - (int) (32f * dp));
        float lineGap = 18f * dp;
        float transGap = 4f * dp;
        float y = 0f;

        mainPaint.setTypeface(Typeface.DEFAULT_BOLD);
        for (Lyrics.Line line : document.lines()) {
            StaticLayout main = StaticLayout.Builder.obtain(line.text(), 0, line.text().length(), mainPaint, contentWidth)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setLineSpacing(3f * dp, 1f)
                    .build();
            mainLayouts.add(main);
            StaticLayout trans = null;
            if (!line.translation().isEmpty()) {
                trans = StaticLayout.Builder.obtain(line.translation(), 0, line.translation().length(), transPaint, contentWidth)
                        .setAlignment(Layout.Alignment.ALIGN_CENTER)
                        .setLineSpacing(2f * dp, 1f)
                        .build();
            }
            transLayouts.add(trans);
            float blockHeight = main.getHeight() + (trans == null ? 0f : transGap + trans.getHeight());
            lineCenters.add(y + blockHeight * 0.5f);
            y += blockHeight + lineGap;
        }
        maxScrollY = Math.max(0f, y - lineGap);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;

        float centerY = height * 0.48f;
        float dp = getResources().getDisplayMetrics().density;

        if (loading) {
            emptyPaint.setColor(mutedColor);
            canvas.drawText("正在加载歌词…", width * 0.5f, centerY, emptyPaint);
            return;
        }
        if (document.isEmpty() || mainLayouts.isEmpty()) {
            emptyPaint.setColor(mutedColor);
            canvas.drawText("纯音乐或暂无歌词", width * 0.5f, centerY - 12f * dp, emptyPaint);
            emptyPaint.setColor(withAlpha(mutedColor, 165));
            canvas.drawText("轻点返回封面", width * 0.5f, centerY + 14f * dp, emptyPaint);
            return;
        }

        if (!dragging) {
            if (SystemClock.elapsedRealtime() >= manualScrollUntil
                    && activeIndex >= 0 && activeIndex < lineCenters.size()) {
                targetScrollY = lineCenters.get(activeIndex);
            }
            float diff = targetScrollY - scrollY;
            if (Math.abs(diff) > 0.5f) {
                scrollY += diff * 0.16f;
                postInvalidateOnAnimation();
            } else {
                scrollY = targetScrollY;
            }
        }

        float padX = 16f * dp;
        float transGap = 4f * dp;
        float fadeZone = Math.max(40f * dp, height * 0.24f);
        float baseOffset = document.synced() ? (centerY - scrollY) : (24f * dp - scrollY);

        for (int i = 0; i < mainLayouts.size(); i++) {
            StaticLayout main = mainLayouts.get(i);
            StaticLayout trans = transLayouts.get(i);
            float blockHeight = main.getHeight() + (trans == null ? 0f : transGap + trans.getHeight());
            float lineCenterY = baseOffset + lineCenters.get(i);
            float topY = lineCenterY - blockHeight * 0.5f;
            float bottomY = topY + blockHeight;
            if (bottomY < -20f || topY > height + 20f) continue;

            float edgeAlpha = 1f;
            if (lineCenterY < fadeZone) {
                edgeAlpha = Math.max(0f, lineCenterY / fadeZone);
            } else if (lineCenterY > height - fadeZone) {
                edgeAlpha = Math.max(0f, (height - lineCenterY) / fadeZone);
            }

            boolean isActive = document.synced() && i == activeIndex;
            float scale = isActive ? 1.07f : 0.96f;
            int baseColor = isActive ? accentColor : (document.synced() ? mutedColor : inkColor);
            int alpha = (int) ((isActive ? 255 : (document.synced() ? 175 : 220)) * edgeAlpha);
            mainPaint.setColor(withAlpha(baseColor, alpha));
            mainPaint.setTypeface(isActive ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);

            canvas.save();
            canvas.translate(padX, topY);
            if (isActive) {
                canvas.scale(scale, scale, (width - 2f * padX) * 0.5f, main.getHeight() * 0.5f);
            }
            main.draw(canvas);
            if (trans != null) {
                transPaint.setColor(withAlpha(isActive ? inkColor : mutedColor, (int) (alpha * 0.85f)));
                canvas.translate(0f, main.getHeight() + transGap);
                trans.draw(canvas);
            }
            canvas.restore();
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                downX = event.getX();
                downY = event.getY();
                lastTouchY = downY;
                dragging = false;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            }
            case MotionEvent.ACTION_MOVE -> {
                float dy = event.getY() - lastTouchY;
                if (!dragging && (Math.abs(event.getY() - downY) > touchSlop || Math.abs(event.getX() - downX) > touchSlop)) {
                    dragging = true;
                }
                if (dragging && !document.isEmpty()) {
                    scrollY = Math.max(0f, Math.min(maxScrollY, scrollY - dy));
                    targetScrollY = scrollY;
                    invalidate();
                }
                lastTouchY = event.getY();
                return true;
            }
            case MotionEvent.ACTION_UP -> {
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                if (!dragging) {
                    performClick();
                    if (onTap != null) onTap.run();
                } else {
                    dragging = false;
                    manualScrollUntil = SystemClock.elapsedRealtime() + MANUAL_SCROLL_HOLD_MS;
                    postDelayed(this::invalidate, MANUAL_SCROLL_HOLD_MS + 30L);
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL -> {
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                dragging = false;
                return true;
            }
            default -> {
                return super.onTouchEvent(event);
            }
        }
    }

    @Override public boolean performClick() {
        return super.performClick();
    }

    private static int withAlpha(int color, int alpha) {
        int clamped = Math.max(0, Math.min(255, alpha));
        return (color & 0x00FFFFFF) | (clamped << 24);
    }
}
