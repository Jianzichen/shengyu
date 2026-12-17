package com.tinghe.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

/**
 * Lightweight zero-dependency shimmer skeleton placeholder for song rows.
 * Uses a single LinearGradient + Matrix translation at ~30fps.
 */
final class ShimmerSkeletonView extends View {
    private static final long PERIOD_MS = 1_300L;
    private static final long FRAME_MS = 34L;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix shaderMatrix = new Matrix();
    private final RectF rect = new RectF();
    private final int rowCount;
    private final int baseColor;
    private final int highlightColor;
    private LinearGradient shimmerShader;
    private int shaderWidth;
    private boolean attached;

    ShimmerSkeletonView(Context context, int rowCount, boolean dark) {
        super(context);
        this.rowCount = Math.max(1, rowCount);
        this.baseColor = dark ? 0xFF1D202A : 0xFFEAECEF;
        this.highlightColor = dark ? 0xFF2B303E : 0xFFF5F6F8;
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        float dp = getResources().getDisplayMetrics().density;
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = Math.round(rowCount * 62f * dp);
        setMeasuredDimension(w, h);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        postInvalidateOnAnimation();
    }

    @Override protected void onDetachedFromWindow() {
        attached = false;
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        if (w <= 0) return;
        float dp = getResources().getDisplayMetrics().density;

        if (shimmerShader == null || shaderWidth != w) {
            shaderWidth = w;
            shimmerShader = new LinearGradient(
                    -w * 0.4f, 0f, w * 0.4f, 0f,
                    new int[]{baseColor, highlightColor, baseColor},
                    new float[]{0f, 0.5f, 1f},
                    Shader.TileMode.CLAMP);
            paint.setShader(shimmerShader);
        }

        float phase = (SystemClock.uptimeMillis() % PERIOD_MS) / (float) PERIOD_MS;
        shaderMatrix.setTranslate(-w * 0.4f + phase * (w * 1.8f), 0f);
        shimmerShader.setLocalMatrix(shaderMatrix);

        float rowH = 62f * dp;
        float artSize = 46f * dp;
        float rArt = 9f * dp;
        float rBar = 5f * dp;
        float textLeft = artSize + 14f * dp;
        float availW = Math.max(40f * dp, w - textLeft - 16f * dp);

        for (int i = 0; i < rowCount; i++) {
            float top = i * rowH + 8f * dp;
            // Artwork square
            rect.set(4f * dp, top, 4f * dp + artSize, top + artSize);
            canvas.drawRoundRect(rect, rArt, rArt, paint);

            // Title bar
            float titleW = availW * (i % 2 == 0 ? 0.62f : 0.48f);
            rect.set(textLeft, top + 6f * dp, textLeft + titleW, top + 20f * dp);
            canvas.drawRoundRect(rect, rBar, rBar, paint);

            // Subtitle bar
            float subW = availW * (i % 3 == 0 ? 0.36f : 0.44f);
            rect.set(textLeft, top + 28f * dp, textLeft + subW, top + 39f * dp);
            canvas.drawRoundRect(rect, rBar, rBar, paint);
        }

        if (attached && getVisibility() == VISIBLE) {
            postInvalidateDelayed(FRAME_MS);
        }
    }
}
