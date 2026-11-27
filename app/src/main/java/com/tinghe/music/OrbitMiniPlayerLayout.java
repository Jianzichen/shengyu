package com.tinghe.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.widget.FrameLayout;

final class OrbitMiniPlayerLayout extends FrameLayout {
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path fullPath = new Path();
    private final Path segmentPath = new Path();
    private final PathMeasure measure = new PathMeasure();
    private final RectF bounds = new RectF();

    private float cornerRadius;
    private float strokeWidth;
    private float progress; // 0..1
    private boolean showProgress;

    OrbitMiniPlayerLayout(Context context) {
        super(context);
        float density = context.getResources().getDisplayMetrics().density;
        cornerRadius = 20f * density;
        strokeWidth = 2.4f * density;
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(strokeWidth);
        progressPaint.setStyle(Paint.Style.STROKE);
        progressPaint.setStrokeWidth(strokeWidth);
        progressPaint.setStrokeCap(Paint.Cap.ROUND);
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

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rebuildPath(w, h);
    }

    private void rebuildPath(int w, int h) {
        fullPath.reset();
        if (w <= 0 || h <= 0) return;
        float half = strokeWidth * 0.5f;
        bounds.set(half, half, w - half, h - half);
        float r = Math.min(cornerRadius, Math.min(bounds.width(), bounds.height()) * 0.5f);
        // Start from bottom-left end of bottom edge and go counter-clockwise around the perimeter
        fullPath.moveTo(bounds.left + r, bounds.bottom);
        fullPath.lineTo(bounds.right - r, bounds.bottom);
        fullPath.arcTo(bounds.right - 2 * r, bounds.bottom - 2 * r, bounds.right, bounds.bottom, 90f, -90f, false);
        fullPath.lineTo(bounds.right, bounds.top + r);
        fullPath.arcTo(bounds.right - 2 * r, bounds.top, bounds.right, bounds.top + 2 * r, 0f, -90f, false);
        fullPath.lineTo(bounds.left + r, bounds.top);
        fullPath.arcTo(bounds.left, bounds.top, bounds.left + 2 * r, bounds.top + 2 * r, -90f, -90f, false);
        fullPath.lineTo(bounds.left, bounds.bottom - r);
        fullPath.arcTo(bounds.left, bounds.bottom - 2 * r, bounds.left + 2 * r, bounds.bottom, 180f, -90f, false);
        fullPath.close();
        measure.setPath(fullPath, false);
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (!showProgress || getWidth() <= 0 || getHeight() <= 0) return;
        float length = measure.getLength();
        if (length <= 0f) return;
        canvas.drawPath(fullPath, trackPaint);
        if (progress > 0f) {
            segmentPath.reset();
            measure.getSegment(0f, length * progress, segmentPath, true);
            canvas.drawPath(segmentPath, progressPaint);
        }
    }
}
