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
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.OverScroller;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongConsumer;

/**
 * Silky auto-scrolling synchronized lyrics view:
 * - Native OverScroller + VelocityTracker fling inertia & rubber-band edge overscroll
 * - Frame-rate-independent (60/90/120Hz) exponential auto-scroll & smooth active-line breathing
 * - Tap any synchronized lyric line to seek directly; drag to preview with center guideline
 */
final class LyricsView extends View {
    private static final long MANUAL_SCROLL_HOLD_MS = 3_000L;
    private static final long TAP_HIGHLIGHT_MS = 260L;
    private static final long ACTIVE_TRANSITION_MS = 220L;

    private final TextPaint mainPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint transPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint emptyPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guideLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint guideTimePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guideBtnPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guideIconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Path playTriPath = new android.graphics.Path();
    private final List<StaticLayout> mainLayouts = new ArrayList<>();
    private final List<StaticLayout> transLayouts = new ArrayList<>();
    private final List<Float> lineCenters = new ArrayList<>();
    private final List<Float> lineHeights = new ArrayList<>();
    private final OverScroller scroller;
    private final int touchSlop;
    private final int minFlingVelocity;
    private final int maxFlingVelocity;
    private final float maxOverscrollPx;

    private VelocityTracker velocityTracker;
    private Lyrics.Document document = Lyrics.Document.EMPTY;
    private boolean loading;
    private boolean showTranslation = true;
    private long offsetMs;
    private long lastPositionMs;
    private int activeIndex = -1;
    private int prevActiveIndex = -1;
    private long activeChangedAt;
    private long lastDrawAt;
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
    private float seekBtnCx = -1f;
    private float seekBtnCy = -1f;
    private float seekBtnHitRadius = 0f;
    private int dragCenterIndex = -1;
    private int tappedIndex = -1;
    private long tappedUntil;
    private Runnable onTap;
    private LongConsumer onSeek;

    LyricsView(Context context) {
        super(context);
        ViewConfiguration vc = ViewConfiguration.get(context);
        touchSlop = vc.getScaledTouchSlop();
        minFlingVelocity = vc.getScaledMinimumFlingVelocity();
        maxFlingVelocity = vc.getScaledMaximumFlingVelocity();
        scroller = new OverScroller(context);
        scroller.setFriction(ViewConfiguration.getScrollFriction() * 0.82f);

        float sp = context.getResources().getDisplayMetrics().scaledDensity;
        float dp = context.getResources().getDisplayMetrics().density;
        maxOverscrollPx = 72f * dp;
        mainPaint.setTextSize(20f * sp);
        mainPaint.setTypeface(Typeface.DEFAULT_BOLD);
        transPaint.setTextSize(13.5f * sp);
        emptyPaint.setTextSize(15f * sp);
        emptyPaint.setTextAlign(Paint.Align.CENTER);
        guideLinePaint.setStrokeWidth(1f * dp);
        guideTimePaint.setTextSize(11f * sp);
        guideTimePaint.setTextAlign(Paint.Align.LEFT);
        guideBtnPaint.setStyle(Paint.Style.FILL);
        guideIconPaint.setStyle(Paint.Style.FILL);
        guideIconPaint.setColor(Color.WHITE);
        setContentDescription("歌词视图，轻点任意歌词行跳转播放，滑动精确定位");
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

    void setOnSeekListener(LongConsumer listener) {
        this.onSeek = listener;
    }

    void setShowTranslation(boolean show) {
        if (this.showTranslation == show) return;
        this.showTranslation = show;
        rebuildLayouts();
        if (activeIndex >= 0 && activeIndex < lineCenters.size()) {
            scrollY = lineCenters.get(activeIndex);
            targetScrollY = scrollY;
        }
        invalidate();
    }

    void setOffsetMs(long offsetMs) {
        if (this.offsetMs == offsetMs) return;
        this.offsetMs = offsetMs;
        if (!document.isEmpty() && document.synced()) {
            setActiveIndexSmooth(Lyrics.activeIndex(document, lastPositionMs, offsetMs));
            if (activeIndex >= 0 && activeIndex < lineCenters.size()) {
                targetScrollY = lineCenters.get(activeIndex);
            }
            postInvalidateOnAnimation();
        }
    }

    boolean hasTranslation() {
        return document != null && document.hasTranslation();
    }

    void setLoading(boolean loading) {
        if (this.loading == loading) return;
        this.loading = loading;
        if (loading) {
            scroller.forceFinished(true);
            document = Lyrics.Document.EMPTY;
            activeIndex = -1;
            prevActiveIndex = -1;
            mainLayouts.clear();
            transLayouts.clear();
            lineCenters.clear();
            lineHeights.clear();
            scrollY = 0f;
            targetScrollY = 0f;
        }
        invalidate();
    }

    void setDocument(Lyrics.Document doc, long currentPositionMs) {
        this.loading = false;
        scroller.forceFinished(true);
        this.document = doc == null ? Lyrics.Document.EMPTY : doc;
        this.lastPositionMs = currentPositionMs;
        this.activeIndex = Lyrics.activeIndex(this.document, currentPositionMs, offsetMs);
        this.prevActiveIndex = -1;
        this.activeChangedAt = 0L;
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
        this.lastPositionMs = positionMs;
        if (document.isEmpty() || !document.synced()) return;
        int next = Lyrics.activeIndex(document, positionMs, offsetMs);
        if (next != activeIndex) {
            setActiveIndexSmooth(next);
            if (activeIndex >= 0 && activeIndex < lineCenters.size()
                    && !dragging && scroller.isFinished()
                    && SystemClock.elapsedRealtime() >= manualScrollUntil) {
                targetScrollY = lineCenters.get(activeIndex);
            }
            postInvalidateOnAnimation();
        }
    }

    private void setActiveIndexSmooth(int next) {
        if (next == activeIndex) return;
        prevActiveIndex = activeIndex;
        activeIndex = next;
        activeChangedAt = SystemClock.elapsedRealtime();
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
            invalidate();
        }
    }

    @Override protected void onDetachedFromWindow() {
        recycleVelocityTracker();
        scroller.forceFinished(true);
        super.onDetachedFromWindow();
    }

    private void rebuildLayouts() {
        mainLayouts.clear();
        transLayouts.clear();
        lineCenters.clear();
        lineHeights.clear();
        maxScrollY = 0f;
        if (document.isEmpty() || layoutWidth <= 0) return;

        float dp = getResources().getDisplayMetrics().density;
        int contentWidth = Math.max(1, layoutWidth - (int) (24f * dp));
        float lineGap = 24f * dp;
        float transGap = 5f * dp;
        float y = 0f;

        mainPaint.setTypeface(Typeface.DEFAULT_BOLD);
        for (Lyrics.Line line : document.lines()) {
            StaticLayout main = StaticLayout.Builder.obtain(line.text(), 0, line.text().length(), mainPaint, contentWidth)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(4f * dp, 1f)
                    .build();
            mainLayouts.add(main);
            StaticLayout trans = null;
            if (showTranslation && !line.translation().isEmpty()) {
                trans = StaticLayout.Builder.obtain(line.translation(), 0, line.translation().length(), transPaint, contentWidth)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setLineSpacing(2.5f * dp, 1f)
                        .build();
            }
            transLayouts.add(trans);
            float blockHeight = main.getHeight() + (trans == null ? 0f : transGap + trans.getHeight());
            lineCenters.add(y + blockHeight * 0.5f);
            lineHeights.add(blockHeight);
            y += blockHeight + lineGap;
        }
        maxScrollY = Math.max(0f, y - lineGap);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;

        long now = SystemClock.elapsedRealtime();
        long dt = lastDrawAt <= 0L ? 16L : Math.max(1L, Math.min(64L, now - lastDrawAt));
        lastDrawAt = now;

        float centerY = height * 0.38f;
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

        boolean needNextFrame = false;
        if (!dragging) {
            if (scroller.computeScrollOffset()) {
                scrollY = scroller.getCurrY();
                targetScrollY = scrollY;
                manualScrollUntil = now + MANUAL_SCROLL_HOLD_MS;
                needNextFrame = true;
            } else {
                if (now >= manualScrollUntil && activeIndex >= 0 && activeIndex < lineCenters.size()) {
                    targetScrollY = lineCenters.get(activeIndex);
                }
                float diff = targetScrollY - scrollY;
                if (Math.abs(diff) > 0.5f) {
                    // Frame-rate-independent exponential smoothing (consistent across 60/90/120Hz)
                    float factor = (float) (1.0 - Math.exp(-dt / 115.0));
                    scrollY += diff * factor;
                    needNextFrame = true;
                } else {
                    scrollY = targetScrollY;
                }
            }
        }

        float activeAnimT = activeChangedAt <= 0L ? 1f
                : Math.min(1f, Math.max(0f, (now - activeChangedAt) / (float) ACTIVE_TRANSITION_MS));
        if (activeAnimT < 1f) needNextFrame = true;
        float easedActiveT = 1f - (1f - activeAnimT) * (1f - activeAnimT);

        boolean showGuide = document.synced() && (dragging || !scroller.isFinished() || now < manualScrollUntil);
        int previewCenterIdx = showGuide ? findClosestLineIndex(Math.max(0f, Math.min(maxScrollY, scrollY))) : -1;

        float padX = 12f * dp;
        float transGap = 5f * dp;
        float fadeZone = Math.max(48f * dp, height * 0.22f);
        float baseOffset = document.synced() ? (centerY - scrollY) : (24f * dp - scrollY);

        for (int i = 0; i < mainLayouts.size(); i++) {
            StaticLayout main = mainLayouts.get(i);
            StaticLayout trans = transLayouts.get(i);
            float blockHeight = main.getHeight() + (trans == null ? 0f : transGap + trans.getHeight());
            float lineCenterY = baseOffset + lineCenters.get(i);
            float topY = lineCenterY - blockHeight * 0.5f;
            float bottomY = topY + blockHeight;
            if (bottomY < -24f || topY > height + 24f) continue;

            float edgeAlpha = 1f;
            if (lineCenterY < fadeZone) {
                edgeAlpha = Math.max(0f, lineCenterY / fadeZone);
            } else if (lineCenterY > height - fadeZone) {
                edgeAlpha = Math.max(0f, (height - lineCenterY) / fadeZone);
            }

            boolean isActive = document.synced() && i == activeIndex;
            boolean isPrevActive = document.synced() && i == prevActiveIndex && activeAnimT < 1f;
            boolean isTapped = i == tappedIndex && now < tappedUntil;
            boolean isCenterPreview = showGuide && i == previewCenterIdx && !isActive;

            float focusWeight = isActive ? easedActiveT : (isPrevActive ? (1f - easedActiveT) : 0f);
            float scale = 0.94f + 0.12f * focusWeight;
            if (isTapped) scale = Math.max(scale, 1.02f);
            else if (isCenterPreview) scale = Math.max(scale, 0.99f);

            int baseColor = (focusWeight > 0.35f || isTapped)
                    ? accentColor
                    : (document.synced() ? (isCenterPreview ? inkColor : mutedColor) : inkColor);
            float rawAlpha;
            if (!document.synced()) {
                rawAlpha = 220f;
            } else if (isTapped) {
                rawAlpha = 235f;
            } else if (focusWeight > 0f) {
                rawAlpha = 105f + 150f * focusWeight;
            } else if (isCenterPreview) {
                rawAlpha = 195f;
            } else {
                rawAlpha = 105f;
            }
            int alpha = (int) (rawAlpha * edgeAlpha);
            mainPaint.setColor(withAlpha(baseColor, alpha));
            mainPaint.setTypeface(Typeface.DEFAULT_BOLD);

            canvas.save();
            canvas.translate(padX, topY);
            canvas.scale(scale, scale, 0f, main.getHeight() * 0.5f);
            main.draw(canvas);
            if (trans != null) {
                transPaint.setColor(withAlpha(focusWeight > 0.35f ? inkColor : mutedColor, (int) (alpha * 0.80f)));
                canvas.translate(0f, main.getHeight() + transGap);
                trans.draw(canvas);
            }
            canvas.restore();
        }

        // Drag/fling-to-seek center guideline + timestamp + play button
        if (showGuide && !lineCenters.isEmpty()) {
            dragCenterIndex = previewCenterIdx;
            if (dragCenterIndex >= 0 && dragCenterIndex < document.lines().size()) {
                long timeMs = document.lines().get(dragCenterIndex).timeMs();
                String timeText = formatClock(timeMs);
                float btnRadius = 15f * dp;
                seekBtnCx = width - 22f * dp;
                seekBtnCy = centerY;
                seekBtnHitRadius = 26f * dp;

                guideTimePaint.setColor(withAlpha(accentColor, 230));
                float textWidth = guideTimePaint.measureText(timeText);
                Paint.FontMetrics fm = guideTimePaint.getFontMetrics();
                canvas.drawText(timeText, 12f * dp, centerY - (fm.ascent + fm.descent) * 0.5f, guideTimePaint);

                guideLinePaint.setColor(withAlpha(accentColor, 90));
                float lineStart = 18f * dp + textWidth;
                float lineEnd = seekBtnCx - btnRadius - 8f * dp;
                if (lineEnd > lineStart) {
                    canvas.drawLine(lineStart, centerY, lineEnd, centerY, guideLinePaint);
                }

                guideBtnPaint.setColor(accentColor);
                canvas.drawCircle(seekBtnCx, seekBtnCy, btnRadius, guideBtnPaint);
                float triR = 5.5f * dp;
                playTriPath.reset();
                playTriPath.moveTo(seekBtnCx - triR * 0.55f, seekBtnCy - triR * 0.9f);
                playTriPath.lineTo(seekBtnCx + triR * 0.95f, seekBtnCy);
                playTriPath.lineTo(seekBtnCx - triR * 0.55f, seekBtnCy + triR * 0.9f);
                playTriPath.close();
                canvas.drawPath(playTriPath, guideIconPaint);
            }
        } else {
            seekBtnCx = -1f;
            seekBtnCy = -1f;
            dragCenterIndex = -1;
        }

        if (needNextFrame) {
            postInvalidateOnAnimation();
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain();
        velocityTracker.addMovement(event);

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                if (!scroller.isFinished()) scroller.abortAnimation();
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
                    boolean overscrolling = (scrollY < 0f && dy > 0f) || (scrollY > maxScrollY && dy < 0f);
                    float step = overscrolling ? dy * 0.32f : dy;
                    scrollY = Math.max(-maxOverscrollPx, Math.min(maxScrollY + maxOverscrollPx, scrollY - step));
                    targetScrollY = scrollY;
                    postInvalidateOnAnimation();
                }
                lastTouchY = event.getY();
                return true;
            }
            case MotionEvent.ACTION_UP -> {
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                if (!dragging) {
                    recycleVelocityTracker();
                    performClick();
                    boolean hitSeekBtn = seekBtnCx >= 0f && dragCenterIndex >= 0
                            && dragCenterIndex < document.lines().size()
                            && Math.hypot(event.getX() - seekBtnCx, event.getY() - seekBtnCy) <= seekBtnHitRadius;
                    if (hitSeekBtn && onSeek != null && document.synced()) {
                        seekToLine(dragCenterIndex);
                    } else if (document.isEmpty() || mainLayouts.isEmpty()) {
                        if (onTap != null) onTap.run();
                    } else if (document.synced() && onSeek != null) {
                        int hitLine = findLineAtY(event.getY());
                        if (hitLine >= 0) {
                            seekToLine(hitLine);
                        }
                    }
                } else {
                    dragging = false;
                    velocityTracker.computeCurrentVelocity(1000, maxFlingVelocity);
                    float velocityY = velocityTracker.getYVelocity();
                    recycleVelocityTracker();

                    int currY = Math.round(scrollY);
                    int maxY = Math.round(maxScrollY);
                    if (currY < 0 || currY > maxY) {
                        scroller.springBack(0, currY, 0, 0, 0, maxY);
                    } else if (Math.abs(velocityY) >= minFlingVelocity) {
                        scroller.fling(0, currY, 0, Math.round(-velocityY),
                                0, 0, 0, maxY, 0, Math.round(maxOverscrollPx * 0.85f));
                    }
                    manualScrollUntil = SystemClock.elapsedRealtime() + MANUAL_SCROLL_HOLD_MS;
                    postInvalidateOnAnimation();
                    postDelayed(this::postInvalidateOnAnimation, MANUAL_SCROLL_HOLD_MS + 40L);
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL -> {
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                recycleVelocityTracker();
                if (dragging) {
                    dragging = false;
                    int currY = Math.round(scrollY);
                    int maxY = Math.round(maxScrollY);
                    if (currY < 0 || currY > maxY) {
                        scroller.springBack(0, currY, 0, 0, 0, maxY);
                    }
                    postInvalidateOnAnimation();
                }
                return true;
            }
            default -> {
                return super.onTouchEvent(event);
            }
        }
    }

    private void recycleVelocityTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    private void seekToLine(int lineIndex) {
        if (lineIndex < 0 || lineIndex >= document.lines().size()) return;
        scroller.forceFinished(true);
        long targetMs = Math.max(0L, document.lines().get(lineIndex).timeMs() - offsetMs);
        setActiveIndexSmooth(lineIndex);
        tappedIndex = lineIndex;
        tappedUntil = SystemClock.elapsedRealtime() + TAP_HIGHLIGHT_MS;
        manualScrollUntil = 0L;
        seekBtnCx = -1f;
        if (lineIndex < lineCenters.size()) {
            targetScrollY = lineCenters.get(lineIndex);
        }
        if (onSeek != null) onSeek.accept(targetMs);
        postInvalidateOnAnimation();
        postDelayed(this::postInvalidateOnAnimation, TAP_HIGHLIGHT_MS + 20L);
    }

    int findLineAtY(float touchY) {
        if (mainLayouts.isEmpty() || lineCenters.isEmpty() || lineHeights.isEmpty()) return -1;
        int height = getHeight();
        if (height <= 0) return -1;
        float dp = getResources().getDisplayMetrics().density;
        float centerY = height * 0.38f;
        float baseOffset = document.synced() ? (centerY - scrollY) : (24f * dp - scrollY);
        float slop = 11f * dp;
        int best = -1;
        float bestDist = Float.MAX_VALUE;
        for (int i = 0; i < lineCenters.size(); i++) {
            float lineCenterY = baseOffset + lineCenters.get(i);
            float half = lineHeights.get(i) * 0.5f;
            if (touchY >= lineCenterY - half - slop && touchY <= lineCenterY + half + slop) {
                float dist = Math.abs(touchY - lineCenterY);
                if (dist < bestDist) {
                    bestDist = dist;
                    best = i;
                }
            }
        }
        return best;
    }

    private int findClosestLineIndex(float currentScrollY) {
        if (lineCenters.isEmpty()) return -1;
        int best = 0;
        float bestDist = Math.abs(lineCenters.get(0) - currentScrollY);
        for (int i = 1; i < lineCenters.size(); i++) {
            float d = Math.abs(lineCenters.get(i) - currentScrollY);
            if (d < bestDist) {
                bestDist = d;
                best = i;
            }
        }
        return best;
    }

    private static String formatClock(long ms) {
        long sec = Math.max(0L, ms / 1000L);
        return String.format(java.util.Locale.ROOT, "%02d:%02d", sec / 60L, sec % 60L);
    }

    @Override public boolean performClick() {
        return super.performClick();
    }

    private static int withAlpha(int color, int alpha) {
        int clamped = Math.max(0, Math.min(255, alpha));
        return (color & 0x00FFFFFF) | (clamped << 24);
    }
}
