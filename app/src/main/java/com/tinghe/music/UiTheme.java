package com.tinghe.music;

import android.graphics.Color;

/**
 * Restrained Apple Music / Salt Player color system:
 * Pure charcoal dark & warm porcelain light canvases with a single crisp accent.
 */
final class UiTheme {
    final boolean dark;
    final int canvas;
    final int surface;
    final int elevated;
    final int inputBg;
    final int ink;
    final int muted;
    final int subtle;
    final int line;
    final int accent;
    final int accentSoft;
    final int onAccent;
    final int glassBg;
    final int glassStroke;
    final int sonos;
    final int sonosSoft;
    final int switchColor;
    final int switchSoft;
    final int danger;
    final int dangerSoft;

    private UiTheme(boolean dark) {
        this.dark = dark;
        if (dark) {
            canvas = 0xff0d0e12;
            surface = 0xff16181f;
            elevated = 0xff1f222c;
            inputBg = 0x16ffffff;
            ink = 0xfff5f6f8;
            muted = 0x9ef5f6f8;
            subtle = 0x66f5f6f8;
            line = 0x14ffffff;
            accent = 0xffeb4d42;
            accentSoft = 0x26eb4d42;
            onAccent = Color.WHITE;
            glassBg = 0xe61c1e26;
            glassStroke = 0x26ffffff;
            sonos = 0xffe0a958;
            sonosSoft = 0x26e0a958;
            switchColor = 0xff7ca7c9;
            switchSoft = 0x267ca7c9;
            danger = 0xffff6b6b;
            dangerSoft = 0x26ff6b6b;
        } else {
            canvas = 0xfff8f8fa;
            surface = 0xffffffff;
            elevated = 0xfff0f1f5;
            inputBg = 0x0f000000;
            ink = 0xff14161a;
            muted = 0x9414161a;
            subtle = 0x6214161a;
            line = 0x10000000;
            accent = 0xffd94338;
            accentSoft = 0x1cd94338;
            onAccent = Color.WHITE;
            glassBg = 0xf4ffffff;
            glassStroke = 0x16000000;
            sonos = 0xffb57234;
            sonosSoft = 0x1fb57234;
            switchColor = 0xff4a7596;
            switchSoft = 0x1c4a7596;
            danger = 0xffcc3b3b;
            dangerSoft = 0x1ccc3b3b;
        }
    }

    static UiTheme of(boolean dark) {
        return new UiTheme(dark);
    }
}
