package com.tinghe.music;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class SavedRemotePlaylists {
    static final String KEY = "saved_remote_playlists";

    private final SharedPreferences preferences;
    private final List<RemotePlaylists.Listing> items;

    SavedRemotePlaylists(SharedPreferences preferences) {
        this.preferences = preferences;
        this.items = read(preferences.getString(KEY, "[]"));
    }

    List<RemotePlaylists.Listing> all() {
        return Collections.unmodifiableList(items);
    }

    boolean contains(RemotePlaylists.Listing listing) {
        return indexOf(listing) >= 0;
    }

    boolean toggle(RemotePlaylists.Listing listing) {
        if (listing == null) return false;
        int idx = indexOf(listing);
        if (idx >= 0) {
            items.remove(idx);
            save();
            return false;
        }
        items.add(0, listing);
        save();
        return true;
    }

    void remove(RemotePlaylists.Listing listing) {
        int idx = indexOf(listing);
        if (idx >= 0) {
            items.remove(idx);
            save();
        }
    }

    boolean addIfAbsent(RemotePlaylists.Listing listing) {
        if (listing == null || indexOf(listing) >= 0) return false;
        items.add(listing);
        save();
        return true;
    }

    private int indexOf(RemotePlaylists.Listing listing) {
        if (listing == null) return -1;
        for (int i = 0; i < items.size(); i++) {
            RemotePlaylists.Listing saved = items.get(i);
            if (saved.platform().equals(listing.platform()) && saved.id().equals(listing.id())) return i;
        }
        return -1;
    }

    private void save() {
        JSONArray array = new JSONArray();
        try {
            for (RemotePlaylists.Listing item : items) {
                array.put(new JSONObject()
                        .put("platform", item.platform())
                        .put("id", item.id())
                        .put("title", item.title())
                        .put("artwork", item.artwork())
                        .put("count", item.count()));
            }
            preferences.edit().putString(KEY, array.toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    private static List<RemotePlaylists.Listing> read(String raw) {
        List<RemotePlaylists.Listing> list = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.optJSONObject(i);
                if (o == null) continue;
                String platform = o.optString("platform", "");
                String id = o.optString("id", "");
                String title = o.optString("title", "");
                if (!platform.isEmpty() && !id.isEmpty() && !title.isEmpty()) {
                    list.add(new RemotePlaylists.Listing(platform, id, title,
                            o.optString("artwork", ""), o.optInt("count", 0)));
                }
            }
        } catch (JSONException ignored) {
        }
        return list;
    }
}
