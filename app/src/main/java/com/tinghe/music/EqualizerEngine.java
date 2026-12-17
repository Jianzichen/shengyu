package com.tinghe.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;

import java.util.Arrays;

/**
 * Zero-dependency Android native Equalizer + BassBoost controller bound to MediaPlayer's audioSessionId.
 * Supports 6 curated presets (原声/流行/人声/重低音/古典/自定义) + 5-band manual adjustment.
 */
final class EqualizerEngine {
    enum Preset {
        FLAT("原声", new short[]{0, 0, 0, 0, 0}, (short) 0),
        POP("流行", new short[]{200, 350, 150, 250, 300}, (short) 220),
        VOCAL("人声", new short[]{-150, 150, 420, 300, 100}, (short) 80),
        BASS("重低音", new short[]{550, 350, 0, 100, 150}, (short) 650),
        CLASSICAL("古典", new short[]{300, 150, -50, 220, 380}, (short) 100),
        CUSTOM("自定义", new short[]{0, 0, 0, 0, 0}, (short) 0);

        final String label;
        final short[] bandsMb;
        final short bassStrength;

        Preset(String label, short[] bandsMb, short bassStrength) {
            this.label = label;
            this.bandsMb = bandsMb;
            this.bassStrength = bassStrength;
        }

        static Preset parse(String raw) {
            if (raw == null || raw.isEmpty()) return FLAT;
            try { return valueOf(raw); }
            catch (IllegalArgumentException ignored) { return FLAT; }
        }
    }

    static final int BAND_COUNT = 5;
    static final String[] BAND_LABELS = {"60Hz", "230Hz", "910Hz", "3.6kHz", "14kHz"};
    static final short MIN_MB = -1200;
    static final short MAX_MB = 1200;

    private static final String PREFS = "equalizer_prefs";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_PRESET = "preset";
    private static final String KEY_BASS = "bass";
    private static final String KEY_BAND_PREFIX = "band_";

    private final SharedPreferences prefs;
    private boolean enabled;
    private Preset preset;
    private final short[] bandLevels = new short[BAND_COUNT];
    private short bassStrength;
    private Equalizer equalizer;
    private BassBoost bassBoost;
    private int attachedSessionId = -1;

    EqualizerEngine(Context context) {
        this.prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.enabled = prefs.getBoolean(KEY_ENABLED, false);
        this.preset = Preset.parse(prefs.getString(KEY_PRESET, Preset.FLAT.name()));
        this.bassStrength = (short) Math.max(0, Math.min(1000, prefs.getInt(KEY_BASS, preset.bassStrength)));
        for (int i = 0; i < BAND_COUNT; i++) {
            int def = preset == Preset.CUSTOM ? 0 : preset.bandsMb[i];
            bandLevels[i] = clampMb(prefs.getInt(KEY_BAND_PREFIX + i, def));
        }
    }

    boolean isEnabled() { return enabled; }
    Preset preset() { return preset; }
    short[] bandLevels() { return Arrays.copyOf(bandLevels, bandLevels.length); }
    short bassStrength() { return bassStrength; }

    String summary() {
        if (!enabled) return "已关闭 · 原声直出";
        return preset.label + (bassStrength > 0 ? " · 低音 " + (bassStrength / 10) + "%" : "");
    }

    void setEnabled(boolean enabled) {
        this.enabled = enabled;
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply();
        applyToHardware();
    }

    void selectPreset(Preset selected) {
        if (selected == null) return;
        this.preset = selected;
        if (selected != Preset.CUSTOM) {
            System.arraycopy(selected.bandsMb, 0, bandLevels, 0, BAND_COUNT);
            this.bassStrength = selected.bassStrength;
        }
        if (selected != Preset.FLAT && !enabled) {
            enabled = true;
        }
        saveAll();
        applyToHardware();
    }

    void setBandLevel(int bandIndex, short levelMb) {
        if (bandIndex < 0 || bandIndex >= BAND_COUNT) return;
        bandLevels[bandIndex] = clampMb(levelMb);
        preset = Preset.CUSTOM;
        enabled = true;
        saveAll();
        applyToHardware();
    }

    void setBassStrength(short strength) {
        bassStrength = (short) Math.max(0, Math.min(1000, strength));
        if (bassStrength > 0 && !enabled) enabled = true;
        if (preset != Preset.CUSTOM) preset = Preset.CUSTOM;
        saveAll();
        applyToHardware();
    }

    void attach(int audioSessionId) {
        if (audioSessionId <= 0) return;
        if (attachedSessionId == audioSessionId && equalizer != null) {
            applyToHardware();
            return;
        }
        release();
        attachedSessionId = audioSessionId;
        try {
            equalizer = new Equalizer(0, audioSessionId);
        } catch (Throwable ignored) {
            equalizer = null;
        }
        try {
            bassBoost = new BassBoost(0, audioSessionId);
        } catch (Throwable ignored) {
            bassBoost = null;
        }
        applyToHardware();
    }

    void release() {
        attachedSessionId = -1;
        if (equalizer != null) {
            try { equalizer.release(); } catch (Throwable ignored) {}
            equalizer = null;
        }
        if (bassBoost != null) {
            try { bassBoost.release(); } catch (Throwable ignored) {}
            bassBoost = null;
        }
    }

    private void applyToHardware() {
        if (equalizer != null) {
            try {
                equalizer.setEnabled(enabled);
                if (enabled) {
                    short hwBands = equalizer.getNumberOfBands();
                    short[] range = equalizer.getBandLevelRange();
                    short min = range != null && range.length >= 2 ? range[0] : MIN_MB;
                    short max = range != null && range.length >= 2 ? range[1] : MAX_MB;
                    int count = Math.min(hwBands, BAND_COUNT);
                    for (short i = 0; i < count; i++) {
                        short val = (short) Math.max(min, Math.min(max, bandLevels[i]));
                        equalizer.setBandLevel(i, val);
                    }
                }
            } catch (Throwable ignored) {
                // Some ROMs restrict audiofx changes when player is transitioning.
            }
        }
        if (bassBoost != null) {
            try {
                boolean boostOn = enabled && bassStrength > 0;
                bassBoost.setEnabled(boostOn);
                if (boostOn && bassBoost.getStrengthSupported()) {
                    bassBoost.setStrength(bassStrength);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private void saveAll() {
        SharedPreferences.Editor ed = prefs.edit()
                .putBoolean(KEY_ENABLED, enabled)
                .putString(KEY_PRESET, preset.name())
                .putInt(KEY_BASS, bassStrength);
        for (int i = 0; i < BAND_COUNT; i++) {
            ed.putInt(KEY_BAND_PREFIX + i, bandLevels[i]);
        }
        ed.apply();
    }

    private static short clampMb(int val) {
        return (short) Math.max(MIN_MB, Math.min(MAX_MB, val));
    }
}
