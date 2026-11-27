package com.tinghe.music;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.view.View;

final class VinylVisualizerView extends View {
    private static final int BAR_COUNT = 64;

    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint discPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint groovePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint holePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint holeRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fallbackTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix shaderMatrix = new Matrix();
    private final float[] bars = new float[BAR_COUNT];

    private Bitmap artwork;
    private BitmapShader shader;
    private String fallbackChar = "声";
    private int fallbackBg = 0xff4b6b65;
    private int waveColor = 0xff3e7c6b;
    private int surfaceColor = Color.WHITE;
    private int holeColor = 0xfff4f5f6;
    private boolean playing;
    private float angle;
    private float spinVelocity;
    private float phase;
    private long lastFrameNanos;

    VinylVisualizerView(Context context) {
        super(context);
        ringPaint.setStyle(Paint.Style.STROKE);
        barPaint.setStyle(Paint.Style.STROKE);
        barPaint.setStrokeCap(Paint.Cap.ROUND);
        borderPaint.setStyle(Paint.Style.STROKE);
        groovePaint.setStyle(Paint.Style.STROKE);
        holeRimPaint.setStyle(Paint.Style.STROKE);
        fallbackTextPaint.setTextAlign(Paint.Align.CENTER);
        fallbackTextPaint.setColor(0xebffffff);
        fallbackTextPaint.setFakeBoldText(true);
    }

    void setPalette(int waveColor, int surfaceColor, int holeColor) {
        this.waveColor = waveColor;
        this.surfaceColor = surfaceColor;
        this.holeColor = holeColor;
        invalidate();
    }

    void setArtwork(Bitmap bitmap, String title) {
        if (artwork != bitmap) {
            artwork = bitmap;
            shader = (bitmap != null && !bitmap.isRecycled())
                    ? new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) : null;
        }
        String trimmed = title == null ? "" : title.trim();
        fallbackChar = trimmed.isEmpty() ? "声" : trimmed.substring(0, 1);
        int hash = trimmed.hashCode();
        int[] mutedPalettes = {0xff4b6b65, 0xff4a5d73, 0xff665c78, 0xff7a6054, 0xff556b5e};
        fallbackBg = mutedPalettes[Math.abs(hash) % mutedPalettes.length];
        invalidate();
    }

    void setPlaying(boolean active) {
        if (playing == active) return;
        playing = active;
        lastFrameNanos = System.nanoTime();
        postInvalidateOnAnimation();
    }

    @Override protected void onDraw(Canvas canvas) {
        int size = Math.min(getWidth(), getHeight());
        if (size <= 0) return;
        float cx = getWidth() * 0.5f;
        float cy = getHeight() * 0.5f;
        float density = getResources().getDisplayMetrics().density;

        long now = System.nanoTime();
        float dt = lastFrameNanos == 0 ? 0.016f : Math.min(0.05f, (now - lastFrameNanos) / 1_000_000_000f);
        lastFrameNanos = now;

        float targetVel = playing ? 19f : 0f; // degrees per second
        spinVelocity += (targetVel - spinVelocity) * Math.min(1f, dt * 4.5f);
        angle = (angle + spinVelocity * dt) % 360f;
        phase += dt * (playing ? 3.0f : 0.45f);

        float discRadius = size * 0.34f;
        float barBaseRadius = discRadius + 7f * density;
        float maxBarLen = Math.max(8f * density, size * 0.11f);

        // Soft outer breathing rings
        float beat = playing
                ? (float) ((Math.sin(phase * 2.1) * 0.5 + 0.5) * 0.65 + (Math.sin(phase * 4.2) * 0.5 + 0.5) * 0.35)
                : 0.08f;
        int r = Color.red(waveColor), g = Color.green(waveColor), b = Color.blue(waveColor);
        ringPaint.setStrokeWidth(1.2f * density);
        for (int ring = 0; ring < 2; ring++) {
            float radius = barBaseRadius + (10f + ring * 12f) * density + beat * (5f + ring * 4f) * density;
            int alpha = playing ? (36 - ring * 14) : 12;
            ringPaint.setColor(Color.argb(alpha, r, g, b));
            canvas.drawCircle(cx, cy, radius, ringPaint);
        }

        // 64 smooth radial spectrum bars
        barPaint.setStrokeWidth(2.2f * density);
        barPaint.setColor(Color.argb(playing ? 128 : 42, r, g, b));
        boolean stillAnimating = playing || spinVelocity > 0.15f;
        for (int i = 0; i < BAR_COUNT; i++) {
            double theta = (i / (double) BAR_COUNT) * Math.PI * 2.0 - Math.PI / 2.0;
            float target = playing
                    ? (float) (0.26 + 0.46 * Math.abs(Math.sin(phase * 1.85 + i * 0.35))
                    + 0.28 * Math.abs(Math.cos(phase * 3.05 - i * 0.62))) * maxBarLen
                    : 2.5f * density;
            bars[i] += (target - bars[i]) * Math.min(1f, dt * 10f);
            if (Math.abs(bars[i] - target) > 0.4f) stillAnimating = true;
            float r1 = barBaseRadius;
            float r2 = r1 + bars[i];
            float cos = (float) Math.cos(theta);
            float sin = (float) Math.sin(theta);
            canvas.drawLine(cx + cos * r1, cy + sin * r1, cx + cos * r2, cy + sin * r2, barPaint);
        }

        // Rotating circular vinyl disc
        canvas.save();
        canvas.rotate(angle, cx, cy);

        if (shader != null && artwork != null && !artwork.isRecycled()) {
            float scale = Math.max((discRadius * 2f) / artwork.getWidth(), (discRadius * 2f) / artwork.getHeight());
            shaderMatrix.reset();
            shaderMatrix.postScale(scale, scale);
            shaderMatrix.postTranslate(cx - artwork.getWidth() * scale * 0.5f, cy - artwork.getHeight() * scale * 0.5f);
            shader.setLocalMatrix(shaderMatrix);
            discPaint.setShader(shader);
            canvas.drawCircle(cx, cy, discRadius, discPaint);
            discPaint.setShader(null);
        } else {
            discPaint.setColor(fallbackBg);
            canvas.drawCircle(cx, cy, discRadius, discPaint);
            fallbackTextPaint.setTextSize(discRadius * 0.46f);
            Paint.FontMetrics fm = fallbackTextPaint.getFontMetrics();
            canvas.drawText(fallbackChar, cx, cy - (fm.ascent + fm.descent) * 0.5f, fallbackTextPaint);
        }

        // Subtle concentric vinyl grooves
        groovePaint.setStrokeWidth(0.8f * density);
        groovePaint.setColor(0x18ffffff);
        for (float gr = discRadius * 0.36f; gr < discRadius * 0.94f; gr += 7f * density) {
            canvas.drawCircle(cx, cy, gr, groovePaint);
        }

        // Outer disc border
        borderPaint.setStrokeWidth(4.5f * density);
        borderPaint.setColor(surfaceColor);
        canvas.drawCircle(cx, cy, discRadius, borderPaint);

        // Center spindle hole
        float holeRadius = discRadius * 0.13f;
        holePaint.setColor(holeColor);
        canvas.drawCircle(cx, cy, holeRadius, holePaint);
        holeRimPaint.setStrokeWidth(2.2f * density);
        holeRimPaint.setColor(0x66ffffff);
        canvas.drawCircle(cx, cy, holeRadius, holeRimPaint);

        canvas.restore();

        if (stillAnimating && isAttachedToWindow() && getVisibility() == VISIBLE) {
            postInvalidateOnAnimation();
        }
    }
}
