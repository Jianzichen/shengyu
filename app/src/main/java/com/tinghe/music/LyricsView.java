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
import java.util.function.LongConsumer;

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
    private final Paint guideLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint guideTimePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guideBtnPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guideIconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Path playTriPath = new android.graphics.Path();
    private final List<StaticLayout> mainLayouts = new ArrayList<>();
    private final List<StaticLayout> transLayouts = new ArrayList<>();
    private final List<Float> lineCenters = new ArrayList<>();
    private final List<Float> lineHeights = new ArrayList<>();
    private final int touchSlop;

    private Lyrics.Document document = Lyrics.Document.EMPTY;
    private boolean loading;
    private boolean showTranslation = true;
    private long offsetMs;
    private long lastPositionMs;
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
    private float seekBtnCx = -1f;
    private float seekBtnCy = -1f;
    private float seekBtnHitRadius = 0f;
    private int dragCenterIndex = -1;
    private Runnable onTap;
    private LongConsumer onSeek;

    LyricsView(Context context) {
        super(context);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        float sp = context.getResources().getDisplayMetrics().scaledDensity;
        float dp = context.getResources().getDisplayMetrics().density;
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
        setContentDescription("歌词视图，滑动定位进度，轻点返回封面");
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
            activeIndex = Lyrics.activeIndex(document, lastPositionMs, offsetMs);
            if (activeIndex >= 0 && activeIndex < lineCenters.size()) {
                targetScrollY = lineCenters.get(activeIndex);
            }
            invalidate();
        }
    }

    boolean hasTranslation() {
        return document != null && document.hasTranslation();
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
            lineHeights.clear();
            scrollY = 0f;
            targetScrollY = 0f;
        }
        invalidate();
    }

    void setDocument(Lyrics.Document doc, long currentPositionMs) {
        this.loading = false;
        this.document = doc == null ? Lyrics.Document.EMPTY : doc;
        this.lastPositionMs = currentPositionMs;
        this.activeIndex = Lyrics.activeIndex(this.document, currentPositionMs, offsetMs);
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
            float scale = isActive ? 1.06f : 0.94f;
            int baseColor = isActive ? accentColor : (document.synced() ? mutedColor : inkColor);
            int alpha = (int) ((isActive ? 255 : (document.synced() ? 105 : 220)) * edgeAlpha);
            mainPaint.setColor(withAlpha(baseColor, alpha));
            mainPaint.setTypeface(Typeface.DEFAULT_BOLD);

            canvas.save();
            canvas.translate(padX, topY);
            if (isActive) {
                canvas.scale(scale, scale, 0f, main.getHeight() * 0.5f);
            } else {
                canvas.scale(scale, scale, 0f, main.getHeight() * 0.5f);
            }
            main.draw(canvas);
            if (trans != null) {
                transPaint.setColor(withAlpha(isActive ? inkColor : mutedColor, (int) (alpha * 0.80f)));
                canvas.translate(0f, main.getHeight() + transGap);
                trans.draw(canvas);
            }
            canvas.restore();
        }

        // Drag-to-seek center guideline + timestamp + play button
        boolean showGuide = document.synced() && (dragging || SystemClock.elapsedRealtime() < manualScrollUntil);
        if (showGuide && !lineCenters.isEmpty()) {
            dragCenterIndex = findClosestLineIndex(scrollY);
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
                    boolean hitSeekBtn = seekBtnCx >= 0f && dragCenterIndex >= 0
                            && dragCenterIndex < document.lines().size()
                            && Math.hypot(event.getX() - seekBtnCx, event.getY() - seekBtnCy) <= seekBtnHitRadius;
                    if (hitSeekBtn && onSeek != null && document.synced()) {
                        long targetMs = Math.max(0L, document.lines().get(dragCenterIndex).timeMs() - offsetMs);
                        manualScrollUntil = 0L;
                        seekBtnCx = -1f;
                        onSeek.accept(targetMs);
                        invalidate();
                    } else if (onTap != null) {
                        onTap.run();
                    }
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
