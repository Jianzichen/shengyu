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

final class PlayerBackdrop extends Drawable {
    private record Palette(int sky, int glow) {}

    private final int paper;
    private final boolean dark;
    private final Paint field = new Paint();
    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Palette palette;
    private Shader background;
    private Shader light;
    private int coverX;
    private int coverY;
    private int coverSize;
    private int alpha = 255;

    PlayerBackdrop(int paper, int accent, boolean dark) {
        this.paper = paper;
        this.dark = dark;
        palette = new Palette(mix(paper, accent, dark ? 12 : 7), accent);
    }

    void setArtwork(Bitmap artwork, int accent) {
        Palette next = paletteOf(artwork, accent);
        if (next.equals(palette)) return;
        palette = next;
        refreshShaders();
        invalidateSelf();
    }

    void setCoverPosition(int x, int y, int size) {
        if (x == coverX && y == coverY && size == coverSize) return;
        coverX = x;
        coverY = y;
        coverSize = size;
        refreshShaders();
        invalidateSelf();
    }

    @Override protected void onBoundsChange(Rect bounds) {
        refreshShaders();
    }

    @Override public void draw(Canvas canvas) {
        if (background == null) return;
        Rect bounds = getBounds();
        field.setShader(background);
        field.setAlpha(alpha);
        canvas.drawRect(bounds, field);
        if (light != null) {
            halo.setShader(light);
            halo.setAlpha(Math.round(alpha * .54f));
            canvas.drawRect(bounds, halo);
        }
    }

    private void refreshShaders() {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) return;
        background = fieldShader(bounds, palette);
        light = haloShader(palette);
    }

    private Shader fieldShader(Rect bounds, Palette colors) {
        return new LinearGradient(0, bounds.top, 0, bounds.bottom,
                new int[] {colors.sky(), mix(paper, colors.sky(), 83), paper, paper},
                new float[] {0f, .29f, .69f, 1f}, Shader.TileMode.CLAMP);
    }

    private Shader haloShader(Palette colors) {
        if (coverSize <= 0) return null;
        int glow = colors.glow() & 0xffffff;
        return new RadialGradient(coverX, coverY + coverSize * .16f, coverSize * .77f,
                new int[] {(dark ? 0x76000000 : 0x64000000) | glow, 0x27000000 | glow, glow},
                new float[] {0f, .60f, 1f}, Shader.TileMode.CLAMP);
    }

    private Palette paletteOf(Bitmap image, int accent) {
        if (image == null || image.isRecycled() || image.getConfig() == Bitmap.Config.HARDWARE) {
            return new Palette(mix(paper, accent, dark ? 12 : 7), accent);
        }
        int width = image.getWidth() - 1;
        int height = image.getHeight() - 1;
        int sky = image.getPixel(width / 2, height / 5);
        sky = mix(sky, image.getPixel(width / 5, height / 4), 40);
        sky = mix(sky, image.getPixel(width * 4 / 5, height / 4), 35);
        int glow = sky;
        float strongest = 0f;
        float[] hsv = new float[3];
        for (int x = 1; x < 6; x++) {
            for (int y = 1; y < 6; y++) {
                int sample = image.getPixel(width * x / 6, height * y / 6);
                Color.colorToHSV(sample, hsv);
                float strength = hsv[1] * hsv[2] * Color.alpha(sample) / 255f;
                if (strength > strongest) {
                    strongest = strength;
                    glow = sample;
                }
            }
        }
        return new Palette(mix(paper, sky, dark ? 32 : 22), mix(glow, sky, 27));
    }

    private static int mix(int base, int color, int amount) {
        int rest = 100 - amount;
        return Color.rgb((Color.red(base) * rest + Color.red(color) * amount) / 100,
                (Color.green(base) * rest + Color.green(color) * amount) / 100,
                (Color.blue(base) * rest + Color.blue(color) * amount) / 100);
    }

    @Override public void setAlpha(int alpha) { this.alpha = alpha; invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) {
        field.setColorFilter(filter);
        halo.setColorFilter(filter);
        invalidateSelf();
    }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
