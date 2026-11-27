package com.tinghe.music;

import android.graphics.Color;

final class UiTheme {
    enum DayPack {
        CINNABAR("朱砂", "落墨点朱", "朱",
                0xfff6f5f2, 0xffffffff, 0xffeceae4, 0xff16181b, 0xff64686e,
                0xffd95338, 0x1cd95338, 0xffe6e3dc, 0xffb57234, 0x1fb57234,
                0xffeb6e54, 0x26eb6e54, 0xff1e0e0b),
        MIST("松烟", "松烟入画", "松",
                0xfff4f5f6, 0xffffffff, 0xffeceef0, 0xff1d2228, 0xff66707a,
                0xff3e7c6b, 0x1e3e7c6b, 0xffe4e7ea, 0xff9f7440, 0x1f9f7440,
                0xff74b09e, 0x2474b09e, 0xff0f1a17),
        STONE("青砚", "石砚清欢", "砚",
                0xfff5f4f2, 0xffffffff, 0xffeceae6, 0xff22211f, 0xff6e6b66,
                0xff525b66, 0x1e525b66, 0xffe6e4e0, 0xff9e7b4f, 0x219e7b4f,
                0xff9aa5b1, 0x269aa5b1, 0xff14171a),
        PEACH("夭桃", "灼灼夭桃", "桃",
                0xfffcf7f6, 0xffffffff, 0xfff6ecea, 0xff332528, 0xff7d676c,
                0xffd66d7a, 0x21d66d7a, 0xfff0e2df, 0xffc4883e, 0x21c4883e,
                0xffe58c97, 0x26e58c97, 0xff221316);

        final String title;
        final String subtitle;
        final String stamp;
        final int canvas, surface, elevated, ink, muted, accent, accentSoft, line, sonos, sonosSoft;
        final int darkAccent, darkAccentSoft, darkOnAccent;

        DayPack(String title, String subtitle, String stamp,
                int canvas, int surface, int elevated, int ink, int muted,
                int accent, int accentSoft, int line, int sonos, int sonosSoft,
                int darkAccent, int darkAccentSoft, int darkOnAccent) {
            this.title = title;
            this.subtitle = subtitle;
            this.stamp = stamp;
            this.canvas = canvas;
            this.surface = surface;
            this.elevated = elevated;
            this.ink = ink;
            this.muted = muted;
            this.accent = accent;
            this.accentSoft = accentSoft;
            this.line = line;
            this.sonos = sonos;
            this.sonosSoft = sonosSoft;
            this.darkAccent = darkAccent;
            this.darkAccentSoft = darkAccentSoft;
            this.darkOnAccent = darkOnAccent;
        }

        static DayPack parse(String name) {
            if (name == null || name.isEmpty()) return CINNABAR;
            try { return DayPack.valueOf(name); }
            catch (IllegalArgumentException ignored) { return CINNABAR; }
        }
    }

    final boolean dark;
    final DayPack dayPack;
    final int canvas;
    final int surface;
    final int elevated;
    final int ink;
    final int muted;
    final int subtle;
    final int line;
    final int accent;
    final int accentSoft;
    final int onAccent;
    final int sonos;
    final int sonosSoft;
    final int switchColor;
    final int switchSoft;
    final int danger;
    final int dangerSoft;

    private UiTheme(boolean dark, DayPack pack) {
        this.dark = dark;
        this.dayPack = pack;
        if (dark) {
            canvas = 0xff131518;
            surface = 0xff1b1e23;
            elevated = 0xff242830;
            ink = 0xffeef0f2;
            muted = 0xff8e96a0;
            subtle = 0xff6a727c;
            line = 0xff2b3038;
            accent = pack.darkAccent;
            accentSoft = pack.darkAccentSoft;
            onAccent = pack.darkOnAccent;
            sonos = 0xffcfa873;
            sonosSoft = 0x26cfa873;
            switchColor = 0xff7ca7c9;
            switchSoft = 0x267ca7c9;
            danger = 0xffd97777;
            dangerSoft = 0x26d97777;
        } else {
            canvas = pack.canvas;
            surface = pack.surface;
            elevated = pack.elevated;
            ink = pack.ink;
            muted = pack.muted;
            subtle = 0xff8b9097;
            line = pack.line;
            accent = pack.accent;
            accentSoft = pack.accentSoft;
            onAccent = Color.WHITE;
            sonos = pack.sonos;
            sonosSoft = pack.sonosSoft;
            switchColor = 0xff4a7596;
            switchSoft = 0x1c4a7596;
            danger = 0xffb84a4a;
            dangerSoft = 0x1cb84a4a;
        }
    }

    static UiTheme of(boolean dark, DayPack dayPack) {
        return new UiTheme(dark, dayPack == null ? DayPack.CINNABAR : dayPack);
    }
}
