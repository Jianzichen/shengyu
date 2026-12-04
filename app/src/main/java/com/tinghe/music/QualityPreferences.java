package com.tinghe.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

/**
 * Manages separate audio quality policies for Wi-Fi vs cellular networks.
 */
final class QualityPreferences {
    enum Level {
        LOSSLESS("无损优先", Catalog.Quality.BEST),
        HIGH("高品 320k", Catalog.Quality.COMPATIBLE),
        STANDARD("省流 128k", Catalog.Quality.STANDARD);

        final String label;
        final Catalog.Quality quality;

        Level(String label, Catalog.Quality quality) {
            this.label = label;
            this.quality = quality;
        }

        static Level parse(String raw, Level fallback) {
            if (raw == null || raw.isEmpty()) return fallback;
            try { return valueOf(raw); }
            catch (IllegalArgumentException ignored) { return fallback; }
        }
    }

    private static final String PREFS = "quality_prefs";
    private static final String KEY_WIFI = "wifi_level";
    private static final String KEY_CELLULAR = "cellular_level";

    private QualityPreferences() {}

    static Level wifiLevel(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return Level.parse(prefs.getString(KEY_WIFI, ""), Level.LOSSLESS);
    }

    static Level cellularLevel(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return Level.parse(prefs.getString(KEY_CELLULAR, ""), Level.LOSSLESS);
    }

    static void setWifiLevel(Context context, Level level) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_WIFI, level.name()).apply();
    }

    static void setCellularLevel(Context context, Level level) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_CELLULAR, level.name()).apply();
    }

    static boolean isOnCellular(Context context) {
        ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        if (cm == null) return false;
        try {
            Network active = cm.getActiveNetwork();
            if (active == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            if (caps == null) return false;
            return caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                    && !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
        } catch (Exception ignored) {
            return false;
        }
    }

    static Catalog.Quality resolveQuality(Context context, boolean sonosOutput) {
        if (sonosOutput) return Catalog.Quality.SONOS;
        return (isOnCellular(context) ? cellularLevel(context) : wifiLevel(context)).quality;
    }

    static String summary(Context context) {
        return "Wi-Fi " + wifiLevel(context).label + " · 流量 " + cellularLevel(context).label;
    }
}
