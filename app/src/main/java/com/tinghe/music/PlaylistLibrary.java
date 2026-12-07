package com.tinghe.music;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class PlaylistLibrary {
    static final String KEY = "playlists";
    record Playlist(String id, String name, List<Catalog.Song> songs) {}

    private final SharedPreferences preferences;
    private final List<Playlist> playlists;

    PlaylistLibrary(SharedPreferences preferences) {
        this.preferences = preferences;
        playlists = read(preferences.getString(KEY, "[]"));
    }

    List<Playlist> all() { return playlists; }

    Playlist create(String name) {
        Playlist playlist = new Playlist(UUID.randomUUID().toString(), name, new ArrayList<>());
        playlists.add(playlist);
        save();
        return playlist;
    }

    boolean add(Playlist list, Catalog.Song song) {
        for (int index = 0; index < list.songs().size(); index++) {
            Catalog.Song saved = list.songs().get(index);
            if (!Catalog.sameSong(saved, song)) continue;
            if (!saved.first().needsSearch() || song.first().needsSearch()) return false;
            list.songs().set(index, song);
            save();
            return true;
        }
        list.songs().add(song);
        save();
        return true;
    }

    void remove(Playlist list, Catalog.Song song) {
        if (list.songs().remove(song)) save();
    }

    Playlist rename(Playlist list, String name) {
        Playlist revised = new Playlist(list.id(), name, list.songs());
        playlists.set(playlists.indexOf(list), revised);
        save();
        return revised;
    }

    void delete(Playlist list) {
        if (playlists.remove(list)) save();
    }

    void updatePreferredSource(Catalog.Song target, Catalog.Track preferred) {
        if (target == null || preferred == null) return;
        boolean changed = false;
        for (Playlist list : playlists) {
            for (int i = 0; i < list.songs().size(); i++) {
                Catalog.Song saved = list.songs().get(i);
                if (!Catalog.sameSong(saved, target)) continue;
                List<Catalog.Track> merged = new ArrayList<>();
                merged.add(preferred);
                for (Catalog.Track t : saved.tracks()) {
                    if (!t.audio().equals(preferred.audio())) merged.add(t);
                }
                list.songs().set(i, new Catalog.Song(merged));
                changed = true;
            }
        }
        if (changed) save();
    }

    private void save() {
        JSONArray data = new JSONArray();
        try {
            for (Playlist list : playlists) {
                JSONArray songs = new JSONArray();
                for (Catalog.Song song : list.songs()) songs.put(song.json());
                data.put(new JSONObject().put("id", list.id()).put("name", list.name()).put("songs", songs));
            }
            preferences.edit().putString(KEY, data.toString()).apply();
        } catch (JSONException impossible) {
            throw new IllegalStateException("Cannot serialize playlists", impossible);
        }
    }

    private static List<Playlist> read(String stored) {
        List<Playlist> lists = new ArrayList<>();
        try {
            JSONArray data = new JSONArray(stored);
            for (int i = 0; i < data.length(); i++) {
                JSONObject object = data.optJSONObject(i);
                if (object == null) continue;
                String name = object.optString("name");
                String id = object.optString("id");
                if (name.trim().isEmpty() || id.isEmpty()) continue;
                JSONArray rows = object.optJSONArray("songs");
                List<Catalog.Song> songs = new ArrayList<>();
                if (rows != null) {
                    for (int k = 0; k < rows.length(); k++) {
                        JSONArray row = rows.optJSONArray(k);
                        if (row == null) continue;
                        Catalog.Song song = Catalog.Song.from(row);
                        if (!song.tracks().isEmpty()) songs.add(song);
                    }
                }
                lists.add(new Playlist(id, name, songs));
            }
        } catch (JSONException ignored) {
            // Keep any playlists decoded before the malformed entry.
        }
        return lists;
    }
}
