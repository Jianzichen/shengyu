package com.tinghe.music;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

final class PlaylistCoverDrawable extends Drawable {
    private static final int[][] PALETTES = {
            {0xff3e7c6b, 0xff6b9e8f}, // 雾松青
            {0xff526378, 0xff7b8ea6}, // 暮岚蓝
            {0xff7a6558, 0xffa68e7e}, // 暖胡桃
            {0xff695f7a, 0xff9287a6}, // 柔芋紫
            {0xff9f7440, 0xffcfa873}, // 柔杏金
            {0xffb86875, 0xffd9939e}  // 蜜桃粉
    };

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int startColor;
    private final int endColor;
    private final String glyph;

    PlaylistCoverDrawable(String name) {
        String trimmed = name == null ? "" : name.trim();
        glyph = trimmed.isEmpty() ? "♪" : trimmed.substring(0, 1);
        int idx = Math.abs(trimmed.hashCode()) % PALETTES.length;
        startColor = PALETTES[idx][0];
        endColor = PALETTES[idx][1];
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setColor(0x24ffffff);
        textPaint.setColor(0xefffffff);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setFakeBoldText(true);
    }

    @Override protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        bgPaint.setShader(new LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom,
                startColor, endColor, Shader.TileMode.CLAMP));
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        canvas.drawRect(b, bgPaint);
        float size = Math.min(b.width(), b.height());
        ringPaint.setStrokeWidth(Math.max(1.5f, size * 0.025f));
        // Decorative off-center vinyl groove arcs
        float cx = b.right - size * 0.18f;
        float cy = b.bottom - size * 0.16f;
        canvas.drawCircle(cx, cy, size * 0.42f, ringPaint);
        canvas.drawCircle(cx, cy, size * 0.28f, ringPaint);

        textPaint.setTextSize(size * 0.40f);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float tx = b.centerX();
        float ty = b.centerY() - (fm.ascent + fm.descent) * 0.5f;
        canvas.drawText(glyph, tx, ty, textPaint);
    }

    @Override public void setAlpha(int alpha) { bgPaint.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter colorFilter) { bgPaint.setColorFilter(colorFilter); }
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
