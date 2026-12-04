package com.tinghe.music;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Persists recently played songs (most recent first, deduplicated, up to 150 entries).
 */
final class PlayHistoryStore {
    static final String KEY = "recent_songs";
    private static final int MAX_ITEMS = 150;

    private final SharedPreferences preferences;
    private final List<Catalog.Song> items;

    PlayHistoryStore(SharedPreferences preferences) {
        this.preferences = preferences;
        this.items = read(preferences.getString(KEY, "[]"));
    }

    synchronized List<Catalog.Song> all() {
        return Collections.unmodifiableList(new ArrayList<>(items));
    }

    synchronized void record(Catalog.Song song) {
        if (song == null || song.tracks().isEmpty()) return;
        for (int i = items.size() - 1; i >= 0; i--) {
            if (Catalog.sameSong(items.get(i), song)) {
                items.remove(i);
            }
        }
        items.add(0, song);
        while (items.size() > MAX_ITEMS) {
            items.remove(items.size() - 1);
        }
        save();
    }

    synchronized void remove(Catalog.Song song) {
        if (song == null) return;
        boolean changed = false;
        for (int i = items.size() - 1; i >= 0; i--) {
            if (Catalog.sameSong(items.get(i), song)) {
                items.remove(i);
                changed = true;
            }
        }
        if (changed) save();
    }

    synchronized void clear() {
        if (items.isEmpty()) return;
        items.clear();
        save();
    }

    private void save() {
        JSONArray array = new JSONArray();
        try {
            for (Catalog.Song song : items) {
                array.put(song.json());
            }
            preferences.edit().putString(KEY, array.toString()).apply();
        } catch (JSONException ignored) {}
    }

    private static List<Catalog.Song> read(String raw) {
        List<Catalog.Song> list = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length() && list.size() < MAX_ITEMS; i++) {
                JSONArray row = array.optJSONArray(i);
                if (row == null) continue;
                Catalog.Song song = Catalog.Song.from(row);
                if (!song.tracks().isEmpty()) list.add(song);
            }
        } catch (JSONException ignored) {}
        return list;
    }
}
