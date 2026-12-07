package com.tinghe.music;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;

/**
 * Salt Player-inspired 4-color fluid mesh backdrop extracted from album artwork.
 * Clamps saturation and brightness so crisp white foreground controls always stay legible,
 * crossfades smoothly on track changes, and drifts subtly while playing.
 */
final class PlayerBackdrop extends Drawable {
    private static final long TRANSITION_MS = 600L;
    private static final float DRIFT_PERIOD_MS = 26_000f;

    private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint blobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint scrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int[] fromColors;
    private int[] toColors;
    private long transitionStartMs;
    private boolean playing;
    private long lastTickMs;
    private float phase;
    private int alpha = 255;
    private int primaryTint;

    PlayerBackdrop(int paper, int accent, boolean dark) {
        int[] initial = fallbackPalette(accent);
        this.fromColors = initial.clone();
        this.toColors = initial.clone();
        this.primaryTint = initial[0];
        this.lastTickMs = SystemClock.uptimeMillis();
    }

    void setArtwork(Bitmap artwork, int accent) {
        int[] next = extractPalette(artwork, accent);
        if (samePalette(next, toColors)) return;
        this.fromColors = currentColors(1f);
        this.toColors = next;
        this.primaryTint = next[0];
        this.transitionStartMs = SystemClock.uptimeMillis();
        invalidateSelf();
    }

    void setPlaying(boolean playing) {
        if (this.playing == playing) return;
        this.playing = playing;
        this.lastTickMs = SystemClock.uptimeMillis();
        if (playing) invalidateSelf();
    }

    void setCoverPosition(int x, int y, int size) {
        // Retained for API compatibility; fluid mesh adapts to full bounds automatically.
    }

    int primaryTintColor() {
        return primaryTint;
    }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) return;

        long now = SystemClock.uptimeMillis();
        float t = transitionStartMs <= 0L ? 1f
                : Math.min(1f, Math.max(0f, (now - transitionStartMs) / (float) TRANSITION_MS));
        // Ease-out cubic
        float eased = 1f - (1f - t) * (1f - t) * (1f - t);
        int[] c = currentColors(eased);

        if (playing) {
            long dt = Math.min(80L, Math.max(0L, now - lastTickMs));
            phase = (phase + (dt / DRIFT_PERIOD_MS) * (float) (Math.PI * 2.0)) % (float) (Math.PI * 2.0);
        }
        lastTickMs = now;

        int w = bounds.width();
        int h = bounds.height();

        // Deep base vertical gradient
        basePaint.setShader(new LinearGradient(
                0f, bounds.top, w * 0.35f, bounds.bottom,
                new int[]{darken(c[0], 0.58f), darken(c[1], 0.42f), darken(c[2], 0.28f)},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
        basePaint.setAlpha(alpha);
        canvas.drawRect(bounds, basePaint);

        // 4 organic drifting radial mesh blobs
        drawBlob(canvas, bounds,
                w * (0.22f + 0.14f * (float) Math.sin(phase)),
                h * (0.20f + 0.10f * (float) Math.cos(phase * 0.9f)),
                Math.max(w, h) * 0.72f, c[0], 0.78f);
        drawBlob(canvas, bounds,
                w * (0.82f + 0.12f * (float) Math.cos(phase * 1.1f + 1.2f)),
                h * (0.28f + 0.11f * (float) Math.sin(phase * 0.8f + 0.7f)),
                Math.max(w, h) * 0.68f, c[1], 0.72f);
        drawBlob(canvas, bounds,
                w * (0.30f + 0.15f * (float) Math.cos(phase * 0.7f + 2.4f)),
                h * (0.74f + 0.09f * (float) Math.sin(phase * 1.0f + 1.8f)),
                Math.max(w, h) * 0.75f, c[2], 0.68f);
        drawBlob(canvas, bounds,
                w * (0.78f + 0.13f * (float) Math.sin(phase * 0.85f + 3.6f)),
                h * (0.80f + 0.08f * (float) Math.cos(phase * 1.15f + 2.1f)),
                Math.max(w, h) * 0.65f, c[3], 0.62f);

        // Subtle dark readability scrim (stronger toward bottom controls)
        scrimPaint.setShader(new LinearGradient(
                0f, bounds.top, 0f, bounds.bottom,
                new int[]{0x38090B10, 0x26090B10, 0x68090B10},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        scrimPaint.setAlpha(alpha);
        canvas.drawRect(bounds, scrimPaint);

        if (t < 1f || playing) {
            invalidateSelf();
        }
    }

    private void drawBlob(Canvas canvas, Rect bounds, float cx, float cy, float radius, int color, float weight) {
        if (radius <= 1f) return;
        int rgb = color & 0x00FFFFFF;
        int a0 = Math.round(alpha * weight);
        int a1 = Math.round(alpha * weight * 0.42f);
        blobPaint.setShader(new RadialGradient(
                cx, cy, radius,
                new int[]{(a0 << 24) | rgb, (a1 << 24) | rgb, rgb},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(bounds, blobPaint);
    }

    private int[] currentColors(float t) {
        int[] out = new int[4];
        for (int i = 0; i < 4; i++) {
            out[i] = lerpColor(fromColors[i], toColors[i], t);
        }
        return out;
    }

    private static int[] fallbackPalette(int accent) {
        int c0 = clampFluidColor(accent, 0.52f, 0.46f);
        int c1 = shiftHue(c0, 28f, 0.46f, 0.38f);
        int c2 = shiftHue(c0, -32f, 0.40f, 0.30f);
        int c3 = darken(c0, 0.34f);
        return new int[]{c0, c1, c2, c3};
    }

    private static int[] extractPalette(Bitmap image, int accent) {
        if (image == null || image.isRecycled() || image.getConfig() == Bitmap.Config.HARDWARE
                || image.getWidth() < 4 || image.getHeight() < 4) {
            return fallbackPalette(accent);
        }
        int w = image.getWidth();
        int h = image.getHeight();
        int q0 = averageQuadrant(image, 0, 0, w / 2, h / 2);
        int q1 = averageQuadrant(image, w / 2, 0, w, h / 2);
        int q2 = averageQuadrant(image, 0, h / 2, w / 2, h);
        int q3 = averageQuadrant(image, w / 2, h / 2, w, h);

        return new int[]{
                clampFluidColor(q0, 0.62f, 0.50f),
                clampFluidColor(q1, 0.58f, 0.44f),
                clampFluidColor(q2, 0.52f, 0.36f),
                clampFluidColor(q3, 0.48f, 0.32f)
        };
    }

    private static int averageQuadrant(Bitmap bmp, int x0, int y0, int x1, int y1) {
        long r = 0, g = 0, b = 0, count = 0;
        int stepX = Math.max(1, (x1 - x0) / 5);
        int stepY = Math.max(1, (y1 - y0) / 5);
        for (int x = x0 + stepX / 2; x < x1; x += stepX) {
            for (int y = y0 + stepY / 2; y < y1; y += stepY) {
                int p = bmp.getPixel(x, y);
                if (Color.alpha(p) < 128) continue;
                r += Color.red(p);
                g += Color.green(p);
                b += Color.blue(p);
                count++;
            }
        }
        if (count == 0) return 0xFF28303B;
        return Color.rgb((int) (r / count), (int) (g / count), (int) (b / count));
    }

    private static int clampFluidColor(int color, float maxSat, float maxVal) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[1] = Math.max(0.14f, Math.min(maxSat, hsv[1] * 0.92f));
        hsv[2] = Math.max(0.18f, Math.min(maxVal, hsv[2] * 0.78f));
        return Color.HSVToColor(hsv);
    }

    private static int shiftHue(int color, float deg, float sat, float val) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[0] = (hsv[0] + deg + 360f) % 360f;
        hsv[1] = Math.min(sat, hsv[1]);
        hsv[2] = Math.min(val, hsv[2]);
        return Color.HSVToColor(hsv);
    }

    private static int darken(int color, float factor) {
        return Color.rgb(
                Math.round(Color.red(color) * factor),
                Math.round(Color.green(color) * factor),
                Math.round(Color.blue(color) * factor));
    }

    private static int lerpColor(int a, int b, float t) {
        return Color.rgb(
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    private static boolean samePalette(int[] a, int[] b) {
        if (a == null || b == null || a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return false;
        return true;
    }

    @Override public void setAlpha(int alpha) {
        this.alpha = alpha;
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter filter) {
        basePaint.setColorFilter(filter);
        blobPaint.setColorFilter(filter);
        invalidateSelf();
    }

    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
