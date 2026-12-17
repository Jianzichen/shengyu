package com.tinghe.music;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Local JSON backup & restore for user favorites, custom playlists,
 * saved remote playlists, platform source preferences, and quality policy.
 * Never exports credentials, cookies, or tokens.
 */
final class BackupManager {
    static final String APP_ID = "shengyu";
    static final int SCHEMA_VERSION = 1;

    record RestoreResult(int favoritesAdded, int playlistsAdded, int playlistSongsAdded,
                         int remotePlaylistsAdded, boolean preferencesRestored) {}

    private BackupManager() {}

    static String exportJson(Context context,
                             List<Catalog.Song> favorites,
                             PlaylistLibrary library,
                             SavedRemotePlaylists savedRemote) throws JSONException {
        return exportJson(context, favorites, library, savedRemote, null);
    }

    static String exportJson(Context context,
                             List<Catalog.Song> favorites,
                             PlaylistLibrary library,
                             SavedRemotePlaylists savedRemote,
                             TasteProfileStore tasteProfile) throws JSONException {
        JSONObject root = new JSONObject();
        root.put("app", APP_ID);
        root.put("schemaVersion", SCHEMA_VERSION);
        root.put("exportedAt", System.currentTimeMillis());

        JSONArray favArr = new JSONArray();
        if (favorites != null) {
            for (Catalog.Song s : favorites) favArr.put(s.json());
        }
        root.put("favorites", favArr);

        JSONArray plArr = new JSONArray();
        if (library != null) {
            for (PlaylistLibrary.Playlist pl : library.all()) {
                JSONArray songs = new JSONArray();
                for (Catalog.Song s : pl.songs()) songs.put(s.json());
                plArr.put(new JSONObject()
                        .put("id", pl.id())
                        .put("name", pl.name())
                        .put("songs", songs));
            }
        }
        root.put("playlists", plArr);

        JSONArray remoteArr = new JSONArray();
        if (savedRemote != null) {
            for (RemotePlaylists.Listing item : savedRemote.all()) {
                remoteArr.put(new JSONObject()
                        .put("platform", item.platform())
                        .put("id", item.id())
                        .put("title", item.title())
                        .put("artwork", item.artwork())
                        .put("count", item.count()));
            }
        }
        root.put("savedRemotePlaylists", remoteArr);

        if (context != null) {
            JSONObject srcObj = new JSONObject();
            JSONArray orderArr = new JSONArray();
            for (String p : SourcePreferences.orderedPlatforms(context)) orderArr.put(p);
            JSONArray disabledArr = new JSONArray();
            for (String p : SourcePreferences.disabledPlatforms(context)) disabledArr.put(p);
            srcObj.put("order", orderArr);
            srcObj.put("disabled", disabledArr);
            root.put("sourcePreferences", srcObj);

            JSONObject qualObj = new JSONObject();
            qualObj.put("wifi", QualityPreferences.wifiLevel(context).name());
            qualObj.put("cellular", QualityPreferences.cellularLevel(context).name());
            root.put("qualityPreferences", qualObj);
        }

        if (tasteProfile != null && !tasteProfile.isEmpty()) {
            root.put("tasteProfile", tasteProfile.exportBackupJson());
        }

        return root.toString(2);
    }

    static RestoreResult importJson(Context context,
                                    String rawJson,
                                    List<Catalog.Song> favorites,
                                    PlaylistLibrary library,
                                    SavedRemotePlaylists savedRemote) throws JSONException {
        return importJson(context, rawJson, favorites, library, savedRemote, null);
    }

    static RestoreResult importJson(Context context,
                                    String rawJson,
                                    List<Catalog.Song> favorites,
                                    PlaylistLibrary library,
                                    SavedRemotePlaylists savedRemote,
                                    TasteProfileStore tasteProfile) throws JSONException {
        if (rawJson == null || rawJson.trim().isEmpty()) {
            throw new JSONException("备份文件为空");
        }
        JSONObject root = new JSONObject(rawJson);
        String app = root.optString("app", "");
        if (!app.isEmpty() && !APP_ID.equals(app)) {
            throw new JSONException("不是声屿音乐备份文件");
        }

        int favAdded = 0;
        JSONArray favArr = root.optJSONArray("favorites");
        if (favArr != null && favorites != null) {
            for (int i = 0; i < favArr.length(); i++) {
                JSONArray row = favArr.optJSONArray(i);
                if (row == null) continue;
                Catalog.Song song = Catalog.Song.from(row);
                if (song.tracks().isEmpty()) continue;
                boolean exists = false;
                for (Catalog.Song existing : favorites) {
                    if (Catalog.sameSong(existing, song)) {
                        exists = true;
                        break;
                    }
                }
                if (!exists) {
                    favorites.add(song);
                    favAdded++;
                }
            }
        }

        int plAdded = 0;
        int plSongsAdded = 0;
        JSONArray plArr = root.optJSONArray("playlists");
        if (plArr != null && library != null) {
            for (int i = 0; i < plArr.length(); i++) {
                JSONObject obj = plArr.optJSONObject(i);
                if (obj == null) continue;
                String name = obj.optString("name", "").trim();
                String id = obj.optString("id", "").trim();
                if (name.isEmpty()) continue;

                PlaylistLibrary.Playlist target = null;
                for (PlaylistLibrary.Playlist existing : library.all()) {
                    if ((!id.isEmpty() && id.equals(existing.id())) || name.equals(existing.name())) {
                        target = existing;
                        break;
                    }
                }
                if (target == null) {
                    target = library.create(name);
                    plAdded++;
                }
                JSONArray rows = obj.optJSONArray("songs");
                if (rows != null) {
                    for (int k = 0; k < rows.length(); k++) {
                        JSONArray row = rows.optJSONArray(k);
                        if (row == null) continue;
                        Catalog.Song song = Catalog.Song.from(row);
                        if (!song.tracks().isEmpty() && library.add(target, song)) {
                            plSongsAdded++;
                        }
                    }
                }
            }
        }

        int remoteAdded = 0;
        JSONArray remoteArr = root.optJSONArray("savedRemotePlaylists");
        if (remoteArr != null && savedRemote != null) {
            for (int i = 0; i < remoteArr.length(); i++) {
                JSONObject o = remoteArr.optJSONObject(i);
                if (o == null) continue;
                String platform = o.optString("platform", "");
                String id = o.optString("id", "");
                String title = o.optString("title", "");
                if (platform.isEmpty() || id.isEmpty() || title.isEmpty()) continue;
                RemotePlaylists.Listing listing = new RemotePlaylists.Listing(
                        platform, id, title, o.optString("artwork", ""), o.optInt("count", 0));
                if (savedRemote.addIfAbsent(listing)) remoteAdded++;
            }
        }

        boolean prefsRestored = false;
        if (context != null) {
            JSONObject srcObj = root.optJSONObject("sourcePreferences");
            if (srcObj != null) {
                List<String> order = new ArrayList<>();
                JSONArray orderArr = srcObj.optJSONArray("order");
                if (orderArr != null) {
                    for (int i = 0; i < orderArr.length(); i++) {
                        String p = orderArr.optString(i, "");
                        if (!p.isEmpty()) order.add(p);
                    }
                }
                Set<String> disabled = new LinkedHashSet<>();
                JSONArray disabledArr = srcObj.optJSONArray("disabled");
                if (disabledArr != null) {
                    for (int i = 0; i < disabledArr.length(); i++) {
                        String p = disabledArr.optString(i, "");
                        if (!p.isEmpty()) disabled.add(p);
                    }
                }
                SourcePreferences.applyBackup(context, order, disabled);
                prefsRestored = true;
            }

            JSONObject qualObj = root.optJSONObject("qualityPreferences");
            if (qualObj != null) {
                String wifi = qualObj.optString("wifi", "");
                String cellular = qualObj.optString("cellular", "");
                if (!wifi.isEmpty()) {
                    QualityPreferences.setWifiLevel(context,
                            QualityPreferences.Level.parse(wifi, QualityPreferences.Level.LOSSLESS));
                    prefsRestored = true;
                }
                if (!cellular.isEmpty()) {
                    QualityPreferences.setCellularLevel(context,
                            QualityPreferences.Level.parse(cellular, QualityPreferences.Level.LOSSLESS));
                    prefsRestored = true;
                }
            }
        }

        if (tasteProfile != null) {
            JSONObject tpObj = root.optJSONObject("tasteProfile");
            if (tpObj != null) {
                tasteProfile.importBackupJson(tpObj);
                prefsRestored = true;
            }
        }

        return new RestoreResult(favAdded, plAdded, plSongsAdded, remoteAdded, prefsRestored);
    }
}
