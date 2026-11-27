package com.tinghe.music;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class SearchHistoryStore {
    static final String KEY = "search_history";
    private static final int MAX_ITEMS = 15;

    private final SharedPreferences preferences;
    private final List<String> items;

    SearchHistoryStore(SharedPreferences preferences) {
        this.preferences = preferences;
        this.items = read(preferences.getString(KEY, "[]"));
    }

    List<String> all() {
        return Collections.unmodifiableList(items);
    }

    void record(String raw) {
        String term = raw == null ? "" : raw.trim();
        if (term.isEmpty()) return;
        items.removeIf(existing -> existing.equalsIgnoreCase(term));
        items.add(0, term);
        while (items.size() > MAX_ITEMS) items.remove(items.size() - 1);
        save();
    }

    void remove(String term) {
        if (items.remove(term)) save();
    }

    void clear() {
        if (items.isEmpty()) return;
        items.clear();
        save();
    }

    private void save() {
        JSONArray array = new JSONArray();
        for (String term : items) array.put(term);
        preferences.edit().putString(KEY, array.toString()).apply();
    }

    private static List<String> read(String raw) {
        List<String> list = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length() && list.size() < MAX_ITEMS; i++) {
                String value = array.optString(i, "").trim();
                if (!value.isEmpty() && !list.contains(value)) list.add(value);
            }
        } catch (JSONException ignored) {
        }
        return list;
    }
}
