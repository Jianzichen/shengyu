package com.tinghe.music;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Manages enabled music platforms and priority ordering for unified search,
 * discovery shelves, and default source selection.
 */
final class SourcePreferences {
    private static final String PREF = "source_preferences";
    private static final String KEY_ORDER = "platform_order";
    private static final String KEY_DISABLED = "platform_disabled";

    private SourcePreferences() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    static List<String> orderedPlatforms(Context context) {
        String raw = prefs(context).getString(KEY_ORDER, "");
        LinkedHashSet<String> result = new LinkedHashSet<>();
        if (raw != null && !raw.isEmpty()) {
            for (String item : raw.split("\\|")) {
                if (ChineseSources.PLATFORMS.contains(item)) result.add(item);
            }
        }
        result.addAll(ChineseSources.PLATFORMS);
        return new ArrayList<>(result);
    }

    static Set<String> disabledPlatforms(Context context) {
        Set<String> saved = prefs(context).getStringSet(KEY_DISABLED, null);
        return saved == null ? new LinkedHashSet<>() : new LinkedHashSet<>(saved);
    }

    static boolean isEnabled(Context context, String platform) {
        return !disabledPlatforms(context).contains(platform);
    }

    static List<String> enabledPlatforms(Context context) {
        Set<String> disabled = disabledPlatforms(context);
        List<String> enabled = new ArrayList<>();
        for (String p : orderedPlatforms(context)) {
            if (!disabled.contains(p)) enabled.add(p);
        }
        if (enabled.isEmpty()) enabled.addAll(ChineseSources.PLATFORMS);
        return enabled;
    }

    static boolean setEnabled(Context context, String platform, boolean enabled) {
        Set<String> disabled = disabledPlatforms(context);
        if (enabled) {
            disabled.remove(platform);
        } else {
            List<String> currentlyEnabled = enabledPlatforms(context);
            if (currentlyEnabled.size() <= 1 && currentlyEnabled.contains(platform)) {
                return false; // Always keep at least one platform enabled
            }
            disabled.add(platform);
        }
        prefs(context).edit().putStringSet(KEY_DISABLED, disabled).apply();
        return true;
    }

    static void move(Context context, String platform, int delta) {
        List<String> order = orderedPlatforms(context);
        int idx = order.indexOf(platform);
        int target = idx + delta;
        if (idx < 0 || target < 0 || target >= order.size()) return;
        order.remove(idx);
        order.add(target, platform);
        prefs(context).edit().putString(KEY_ORDER, String.join("|", order)).apply();
    }

    static void applyBackup(Context context, List<String> order, Set<String> disabled) {
        LinkedHashSet<String> cleanedOrder = new LinkedHashSet<>();
        if (order != null) {
            for (String p : order) {
                if (ChineseSources.PLATFORMS.contains(p)) cleanedOrder.add(p);
            }
        }
        cleanedOrder.addAll(ChineseSources.PLATFORMS);

        LinkedHashSet<String> cleanedDisabled = new LinkedHashSet<>();
        if (disabled != null) {
            for (String p : disabled) {
                if (ChineseSources.PLATFORMS.contains(p)) cleanedDisabled.add(p);
            }
        }
        if (cleanedDisabled.size() >= ChineseSources.PLATFORMS.size()) {
            cleanedDisabled.clear();
        }
        prefs(context).edit()
                .putString(KEY_ORDER, String.join("|", cleanedOrder))
                .putStringSet(KEY_DISABLED, cleanedDisabled)
                .apply();
    }

    static int priorityIndex(Context context, String platform) {
        List<String> order = orderedPlatforms(context);
        int idx = order.indexOf(platform);
        return idx < 0 ? order.size() : idx;
    }

    static String shortName(String platform) {
        if (platform == null) return "";
        if (ChineseSources.QQ.equals(platform)) return "QQ音乐";
        if (ChineseSources.NETEASE.equals(platform)) return "网易云";
        if (ChineseSources.KUWO.equals(platform)) return "酷我";
        if (ChineseSources.KUGOU.equals(platform)) return "酷狗";
        return platform.replace("音乐", "").trim();
    }

    static Catalog.Track preferredTrack(Context context, Catalog.Song song) {
        if (song == null || song.tracks().isEmpty()) return null;
        List<String> order = enabledPlatforms(context);
        Catalog.Track best = null;
        int bestScore = Integer.MAX_VALUE;
        for (int i = 0; i < song.tracks().size(); i++) {
            Catalog.Track t = song.tracks().get(i);
            int pIdx = order.indexOf(t.source());
            if (pIdx < 0) pIdx = order.size() + 10;
            int restrictedPenalty = t.blocksDirectPlayback() ? 100 : (t.restricted() ? 50 : 0);
            int score = restrictedPenalty + pIdx;
            if (best == null || score < bestScore) {
                best = t;
                bestScore = score;
            }
        }
        return best == null ? song.first() : best;
    }
}
