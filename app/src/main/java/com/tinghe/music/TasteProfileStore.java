package com.tinghe.music;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure on-device listening taste profile:
 * - Artist & seed-song weighted scores with 14-day exponential half-life decay
 * - 4 time-of-day buckets (Morning / Day / Evening / Night) & language affinity
 * - Two-level negative feedback (disliked songs & disliked artists)
 * - Automatic one-time bootstrap from existing favorites, playlists, and history
 */
final class TasteProfileStore {
    static final String PREFS_NAME = "taste_profile";
    private static final String KEY_PROFILE = "profile_v1";
    private static final String KEY_DAILY_CACHE = "daily_mix_cache_v1";
    private static final String KEY_BOOTSTRAPPED = "bootstrapped_v1";

    private static final double HALF_LIFE_MS = 14.0 * 24.0 * 3600.0 * 1000.0;
    private static final double DAILY_ARTIST_CAP = 12.0;
    private static final int MAX_ARTISTS = 80;
    private static final int MAX_SEEDS = 40;
    private static final int MAX_DISLIKED_SONGS = 300;
    private static final int MAX_DISLIKED_ARTISTS = 100;

    static final int LANG_ZH = 0;
    static final int LANG_EN = 1;
    static final int LANG_JPKR = 2;
    static final int LANG_OTHER = 3;

    static final String[] COLD_START_STYLES = {
            "华语流行", "R&B灵魂", "华语经典", "民谣", "摇滚", "轻音乐", "欧美流行", "日韩精选"
    };

    record ArtistEntry(String artist, double effectiveScore, int[] timeBuckets) {}
    record SeedEntry(Catalog.Song song, double effectiveScore, long updatedAt) {}
    record DailyCache(String dateKey, List<RecommendationEngine.RecommendedSong> mainList,
                      List<RecommendationEngine.RecommendedSong> reservePool) {}

    private static final class MutableArtist {
        double score;
        long updatedAt;
        final int[] buckets = new int[4];
        String dailyDay = "";
        double dailyGain;
    }

    private static final class MutableSeed {
        Catalog.Song song;
        double score;
        long updatedAt;
    }

    private final SharedPreferences prefs;
    private final Map<String, MutableArtist> artists = new LinkedHashMap<>();
    private final Map<String, MutableSeed> seeds = new LinkedHashMap<>();
    private final LinkedHashSet<String> dislikedSongs = new LinkedHashSet<>();
    private final LinkedHashSet<String> dislikedArtists = new LinkedHashSet<>();
    private final double[] langWeights = new double[4];
    private final LinkedHashSet<String> coldStartStyles = new LinkedHashSet<>();

    TasteProfileStore(SharedPreferences prefs) {
        this.prefs = prefs;
        load();
    }

    synchronized boolean isEmpty() {
        return artists.isEmpty() && seeds.isEmpty() && coldStartStyles.isEmpty();
    }

    synchronized void bootstrapIfNeeded(List<Catalog.Song> favorites,
                                        PlaylistLibrary library,
                                        PlayHistoryStore history) {
        if (prefs.getBoolean(KEY_BOOTSTRAPPED, false)) return;
        boolean added = false;
        long now = System.currentTimeMillis();
        if (favorites != null) {
            for (Catalog.Song s : favorites) {
                applyPositiveInternal(s, 5.0, 4.0, now, false);
                added = true;
            }
        }
        if (library != null) {
            for (PlaylistLibrary.Playlist pl : library.all()) {
                for (Catalog.Song s : pl.songs()) {
                    applyPositiveInternal(s, 4.0, 3.0, now, false);
                    added = true;
                }
            }
        }
        if (history != null) {
            for (Catalog.Song s : history.all()) {
                applyPositiveInternal(s, 2.0, 1.5, now, false);
                added = true;
            }
        }
        prefs.edit().putBoolean(KEY_BOOTSTRAPPED, true).apply();
        if (added) save();
    }

    synchronized void recordListen(Catalog.Song song, long listenedMs, long durationMs,
                                   boolean manualSkip, boolean userSeeked, boolean hadError, boolean repeatOneCompleted) {
        if (song == null || song.tracks().isEmpty() || hadError) return;
        long now = System.currentTimeMillis();
        if (repeatOneCompleted) {
            applyPositiveInternal(song, 2.5, 1.5, now, true);
            save();
            return;
        }
        boolean completed = (durationMs > 0 && listenedMs >= (long) (durationMs * 0.70))
                || listenedMs >= 120_000L;
        if (completed) {
            applyPositiveInternal(song, 3.0, 2.5, now, true);
            save();
        } else if (listenedMs >= 30_000L) {
            applyPositiveInternal(song, 1.0, 0.8, now, true);
            save();
        } else if (manualSkip && !userSeeked && listenedMs >= 1_500L && listenedMs < 25_000L) {
            applyNegativeInternal(song, -2.5, -1.0, now);
            save();
        }
    }

    synchronized void recordFavorite(Catalog.Song song) {
        if (song == null || song.tracks().isEmpty()) return;
        applyPositiveInternal(song, 5.0, 4.0, System.currentTimeMillis(), false);
        save();
    }

    synchronized void recordPlaylistAdd(Catalog.Song song) {
        if (song == null || song.tracks().isEmpty()) return;
        applyPositiveInternal(song, 4.0, 3.0, System.currentTimeMillis(), false);
        save();
    }

    synchronized void dislikeSong(Catalog.Song song) {
        if (song == null || song.tracks().isEmpty()) return;
        String key = songKey(song);
        if (!key.isEmpty()) {
            dislikedSongs.remove(key);
            dislikedSongs.add(key);
            trimSet(dislikedSongs, MAX_DISLIKED_SONGS);
        }
        seeds.remove(key);
        applyNegativeInternal(song, -5.0, -2.0, System.currentTimeMillis());
        save();
    }

    synchronized void dislikeArtist(String artistName) {
        String clean = primaryArtist(artistName);
        if (clean.isEmpty()) return;
        String norm = clean.toLowerCase(Locale.ROOT);
        dislikedArtists.remove(norm);
        dislikedArtists.add(norm);
        trimSet(dislikedArtists, MAX_DISLIKED_ARTISTS);
        artists.remove(clean);
        // Remove matching seeds
        Iterator<Map.Entry<String, MutableSeed>> it = seeds.entrySet().iterator();
        while (it.hasNext()) {
            Catalog.Track t = it.next().getValue().song.first();
            if (isArtistDislikedLocked(t.artist())) it.remove();
        }
        save();
    }

    synchronized void removeDislikedSong(String key) {
        if (dislikedSongs.remove(key)) save();
    }

    synchronized void removeDislikedArtist(String artistKey) {
        if (dislikedArtists.remove(artistKey)) save();
    }

    synchronized void setColdStartStyles(List<String> styles) {
        coldStartStyles.clear();
        if (styles != null) {
            for (String s : styles) {
                if (s != null && !s.trim().isEmpty()) coldStartStyles.add(s.trim());
            }
        }
        clearDailyCache();
        save();
    }

    synchronized List<String> coldStartStyles() {
        return new ArrayList<>(coldStartStyles);
    }

    synchronized void resetAll() {
        artists.clear();
        seeds.clear();
        dislikedSongs.clear();
        dislikedArtists.clear();
        coldStartStyles.clear();
        for (int i = 0; i < langWeights.length; i++) langWeights[i] = 0.0;
        clearDailyCache();
        save();
    }

    synchronized boolean isSongDisliked(Catalog.Song song) {
        if (song == null || song.tracks().isEmpty()) return false;
        if (dislikedSongs.contains(songKey(song))) return true;
        return isArtistDislikedLocked(song.first().artist());
    }

    synchronized boolean isArtistDisliked(String artistField) {
        return isArtistDislikedLocked(artistField);
    }

    private boolean isArtistDislikedLocked(String artistField) {
        if (artistField == null || artistField.isEmpty() || dislikedArtists.isEmpty()) return false;
        for (String a : splitArtists(artistField)) {
            if (dislikedArtists.contains(a.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    synchronized List<ArtistEntry> topArtists(int limit) {
        return topArtistsAt(limit, System.currentTimeMillis());
    }

    synchronized List<ArtistEntry> topArtistsAt(int limit, long nowMs) {
        List<ArtistEntry> list = new ArrayList<>();
        for (Map.Entry<String, MutableArtist> e : artists.entrySet()) {
            if (dislikedArtists.contains(e.getKey().toLowerCase(Locale.ROOT))) continue;
            double eff = decayed(e.getValue().score, e.getValue().updatedAt, nowMs);
            if (eff > 0.2) {
                list.add(new ArtistEntry(e.getKey(), eff, e.getValue().buckets.clone()));
            }
        }
        list.sort((a, b) -> Double.compare(b.effectiveScore(), a.effectiveScore()));
        return list.size() <= limit ? list : list.subList(0, limit);
    }

    synchronized List<SeedEntry> topSeeds(int limit) {
        return topSeedsAt(limit, System.currentTimeMillis());
    }

    synchronized List<SeedEntry> topSeedsAt(int limit, long nowMs) {
        List<SeedEntry> list = new ArrayList<>();
        for (MutableSeed ms : seeds.values()) {
            if (isSongDisliked(ms.song)) continue;
            double eff = decayed(ms.score, ms.updatedAt, nowMs);
            if (eff > 0.2) {
                list.add(new SeedEntry(ms.song, eff, ms.updatedAt));
            }
        }
        list.sort((a, b) -> Double.compare(b.effectiveScore(), a.effectiveScore()));
        return list.size() <= limit ? list : list.subList(0, limit);
    }

    synchronized List<String> dislikedSongs() { return new ArrayList<>(dislikedSongs); }
    synchronized List<String> dislikedArtists() { return new ArrayList<>(dislikedArtists); }

    synchronized double languageAffinity(Catalog.Track track) {
        double total = 0.0;
        for (double w : langWeights) total += w;
        if (total < 3.0 || track == null) return 0.0;
        int lang = detectLanguage(track.title() + " " + track.artist());
        double ratio = langWeights[lang] / total;
        return ratio >= 0.35 ? 0.18 * ratio : 0.0;
    }

    synchronized double timeBucketBoost(String artistField, int currentBucket) {
        if (artistField == null || artistField.isEmpty()) return 0.0;
        for (String a : splitArtists(artistField)) {
            MutableArtist ma = artists.get(a);
            if (ma == null) continue;
            int total = ma.buckets[0] + ma.buckets[1] + ma.buckets[2] + ma.buckets[3];
            if (total >= 3 && ma.buckets[currentBucket] * 2 >= total) {
                return 0.15;
            }
        }
        return 0.0;
    }

    synchronized double artistScore(String artistField) {
        if (artistField == null || artistField.isEmpty()) return 0.0;
        long now = System.currentTimeMillis();
        double best = 0.0;
        for (String a : splitArtists(artistField)) {
            MutableArtist ma = artists.get(a);
            if (ma != null) {
                best = Math.max(best, decayed(ma.score, ma.updatedAt, now));
            }
        }
        return best;
    }

    synchronized boolean userLikesDjOrLive() {
        int hits = 0;
        for (MutableSeed ms : seeds.values()) {
            String title = ms.song.first().title().toLowerCase(Locale.ROOT);
            if (title.contains("dj") || title.contains("remix") || title.contains("live")) hits++;
        }
        return hits >= 3;
    }

    synchronized DailyCache loadDailyCache(String expectedDate) {
        String raw = prefs.getString(KEY_DAILY_CACHE, "");
        if (raw == null || raw.isEmpty()) return null;
        try {
            JSONObject obj = new JSONObject(raw);
            String date = obj.optString("date", "");
            if (expectedDate != null && !expectedDate.equals(date)) return null;
            List<RecommendationEngine.RecommendedSong> main = readRecArray(obj.optJSONArray("main"));
            List<RecommendationEngine.RecommendedSong> reserve = readRecArray(obj.optJSONArray("reserve"));
            if (main.isEmpty()) return null;
            return new DailyCache(date, main, reserve);
        } catch (JSONException ignored) {
            return null;
        }
    }

    synchronized void saveDailyCache(String dateKey,
                                     List<RecommendationEngine.RecommendedSong> mainList,
                                     List<RecommendationEngine.RecommendedSong> reservePool) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("date", dateKey);
            obj.put("main", writeRecArray(mainList));
            obj.put("reserve", writeRecArray(reservePool));
            prefs.edit().putString(KEY_DAILY_CACHE, obj.toString()).apply();
        } catch (JSONException ignored) {}
    }

    synchronized void clearDailyCache() {
        prefs.edit().remove(KEY_DAILY_CACHE).apply();
    }

    synchronized JSONObject exportBackupJson() throws JSONException {
        JSONObject root = new JSONObject();
        JSONObject artObj = new JSONObject();
        for (Map.Entry<String, MutableArtist> e : artists.entrySet()) {
            MutableArtist ma = e.getValue();
            JSONArray bArr = new JSONArray();
            for (int b : ma.buckets) bArr.put(b);
            artObj.put(e.getKey(), new JSONObject()
                    .put("s", ma.score).put("t", ma.updatedAt).put("b", bArr));
        }
        root.put("artists", artObj);

        JSONArray seedArr = new JSONArray();
        for (MutableSeed ms : seeds.values()) {
            seedArr.put(new JSONObject()
                    .put("song", ms.song.json()).put("s", ms.score).put("t", ms.updatedAt));
        }
        root.put("seeds", seedArr);

        JSONArray ds = new JSONArray();
        for (String k : dislikedSongs) ds.put(k);
        root.put("dislikedSongs", ds);

        JSONArray da = new JSONArray();
        for (String k : dislikedArtists) da.put(k);
        root.put("dislikedArtists", da);

        JSONArray lw = new JSONArray();
        for (double w : langWeights) lw.put(w);
        root.put("langWeights", lw);

        JSONArray cs = new JSONArray();
        for (String s : coldStartStyles) cs.put(s);
        root.put("coldStartStyles", cs);
        return root;
    }

    synchronized void importBackupJson(JSONObject root) {
        if (root == null) return;
        JSONObject artObj = root.optJSONObject("artists");
        if (artObj != null) {
            Iterator<String> keys = artObj.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                JSONObject o = artObj.optJSONObject(k);
                if (o == null || k.trim().isEmpty()) continue;
                MutableArtist ma = artists.computeIfAbsent(k, unused -> new MutableArtist());
                ma.score = Math.max(ma.score, o.optDouble("s", 0.0));
                ma.updatedAt = Math.max(ma.updatedAt, o.optLong("t", System.currentTimeMillis()));
                JSONArray bArr = o.optJSONArray("b");
                if (bArr != null) {
                    for (int i = 0; i < 4 && i < bArr.length(); i++) {
                        ma.buckets[i] = Math.max(ma.buckets[i], bArr.optInt(i, 0));
                    }
                }
            }
        }
        JSONArray seedArr = root.optJSONArray("seeds");
        if (seedArr != null) {
            for (int i = 0; i < seedArr.length(); i++) {
                JSONObject o = seedArr.optJSONObject(i);
                if (o == null) continue;
                JSONArray songJson = o.optJSONArray("song");
                if (songJson == null) continue;
                Catalog.Song song = Catalog.Song.from(songJson);
                if (song.tracks().isEmpty()) continue;
                String key = songKey(song);
                MutableSeed ms = seeds.computeIfAbsent(key, unused -> new MutableSeed());
                ms.song = song;
                ms.score = Math.max(ms.score, o.optDouble("s", 1.0));
                ms.updatedAt = Math.max(ms.updatedAt, o.optLong("t", System.currentTimeMillis()));
            }
        }
        JSONArray ds = root.optJSONArray("dislikedSongs");
        if (ds != null) {
            for (int i = 0; i < ds.length(); i++) {
                String k = ds.optString(i, "");
                if (!k.isEmpty()) dislikedSongs.add(k);
            }
            trimSet(dislikedSongs, MAX_DISLIKED_SONGS);
        }
        JSONArray da = root.optJSONArray("dislikedArtists");
        if (da != null) {
            for (int i = 0; i < da.length(); i++) {
                String k = da.optString(i, "");
                if (!k.isEmpty()) dislikedArtists.add(k);
            }
            trimSet(dislikedArtists, MAX_DISLIKED_ARTISTS);
        }
        JSONArray lw = root.optJSONArray("langWeights");
        if (lw != null) {
            for (int i = 0; i < 4 && i < lw.length(); i++) {
                langWeights[i] = Math.max(langWeights[i], lw.optDouble(i, 0.0));
            }
        }
        JSONArray cs = root.optJSONArray("coldStartStyles");
        if (cs != null) {
            for (int i = 0; i < cs.length(); i++) {
                String s = cs.optString(i, "");
                if (!s.isEmpty()) coldStartStyles.add(s);
            }
        }
        pruneMaps(System.currentTimeMillis());
        save();
    }

    private void applyPositiveInternal(Catalog.Song song, double songDelta, double artistDelta,
                                       long nowMs, boolean applyDailyCap) {
        Catalog.Track primary = song.first();
        String sKey = songKey(song);
        if (!sKey.isEmpty() && !dislikedSongs.contains(sKey) && !isArtistDislikedLocked(primary.artist())) {
            MutableSeed ms = seeds.get(sKey);
            if (ms == null) {
                ms = new MutableSeed();
                ms.song = song;
                ms.score = songDelta;
                ms.updatedAt = nowMs;
                seeds.put(sKey, ms);
            } else {
                ms.song = song;
                ms.score = decayed(ms.score, ms.updatedAt, nowMs) + songDelta;
                ms.updatedAt = nowMs;
            }
        }
        int bucket = currentTimeBucket(nowMs);
        String today = dayKey(nowMs);
        for (String artist : splitArtists(primary.artist())) {
            if (dislikedArtists.contains(artist.toLowerCase(Locale.ROOT))) continue;
            MutableArtist ma = artists.computeIfAbsent(artist, unused -> new MutableArtist());
            double current = ma.updatedAt > 0 ? decayed(ma.score, ma.updatedAt, nowMs) : 0.0;
            double gain = artistDelta;
            if (applyDailyCap) {
                if (!today.equals(ma.dailyDay)) {
                    ma.dailyDay = today;
                    ma.dailyGain = 0.0;
                }
                double allowed = Math.max(0.0, DAILY_ARTIST_CAP - ma.dailyGain);
                gain = Math.min(gain, allowed);
                ma.dailyGain += gain;
            }
            ma.score = current + gain;
            ma.updatedAt = nowMs;
            ma.buckets[bucket]++;
        }
        int lang = detectLanguage(primary.title() + " " + primary.artist());
        langWeights[lang] += Math.max(0.5, songDelta * 0.5);
        pruneMaps(nowMs);
    }

    private void applyNegativeInternal(Catalog.Song song, double songDelta, double artistDelta, long nowMs) {
        Catalog.Track primary = song.first();
        String sKey = songKey(song);
        MutableSeed ms = seeds.get(sKey);
        if (ms != null) {
            ms.score = Math.max(0.0, decayed(ms.score, ms.updatedAt, nowMs) + songDelta);
            ms.updatedAt = nowMs;
            if (ms.score <= 0.1) seeds.remove(sKey);
        }
        for (String artist : splitArtists(primary.artist())) {
            MutableArtist ma = artists.get(artist);
            if (ma != null) {
                ma.score = Math.max(0.0, decayed(ma.score, ma.updatedAt, nowMs) + artistDelta);
                ma.updatedAt = nowMs;
            }
        }
    }

    private void pruneMaps(long nowMs) {
        if (artists.size() > MAX_ARTISTS) {
            List<Map.Entry<String, MutableArtist>> list = new ArrayList<>(artists.entrySet());
            list.sort((a, b) -> Double.compare(
                    decayed(b.getValue().score, b.getValue().updatedAt, nowMs),
                    decayed(a.getValue().score, a.getValue().updatedAt, nowMs)));
            artists.clear();
            for (int i = 0; i < Math.min(MAX_ARTISTS, list.size()); i++) {
                artists.put(list.get(i).getKey(), list.get(i).getValue());
            }
        }
        if (seeds.size() > MAX_SEEDS) {
            List<Map.Entry<String, MutableSeed>> list = new ArrayList<>(seeds.entrySet());
            list.sort((a, b) -> Double.compare(
                    decayed(b.getValue().score, b.getValue().updatedAt, nowMs),
                    decayed(a.getValue().score, a.getValue().updatedAt, nowMs)));
            seeds.clear();
            for (int i = 0; i < Math.min(MAX_SEEDS, list.size()); i++) {
                seeds.put(list.get(i).getKey(), list.get(i).getValue());
            }
        }
    }

    private void load() {
        String raw = prefs.getString(KEY_PROFILE, "");
        if (raw == null || raw.isEmpty()) return;
        try {
            importBackupJson(new JSONObject(raw));
        } catch (JSONException ignored) {}
    }

    private void save() {
        try {
            prefs.edit().putString(KEY_PROFILE, exportBackupJson().toString()).apply();
        } catch (JSONException ignored) {}
    }

    static double decayed(double score, long updatedAt, long nowMs) {
        if (score <= 0.0 || updatedAt <= 0L) return Math.max(0.0, score);
        long elapsed = Math.max(0L, nowMs - updatedAt);
        return score * Math.pow(0.5, elapsed / HALF_LIFE_MS);
    }

    static int currentTimeBucket(long nowMs) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(nowMs);
        int hour = cal.get(Calendar.HOUR_OF_DAY);
        if (hour >= 6 && hour < 11) return 0; // Morning
        if (hour >= 11 && hour < 18) return 1; // Day
        if (hour >= 18 && hour < 23) return 2; // Evening
        return 3; // Night
    }

    static String dayKey(long nowMs) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(nowMs);
        return String.format(Locale.ROOT, "%04d-%02d-%02d",
                cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH));
    }

    static int detectLanguage(String text) {
        if (text == null || text.isEmpty()) return LANG_OTHER;
        int han = 0, latin = 0, jpkr = 0;
        for (int i = 0; i < text.length(); i++) {
            Character.UnicodeScript sc = Character.UnicodeScript.of(text.charAt(i));
            if (sc == Character.UnicodeScript.HAN) han++;
            else if (sc == Character.UnicodeScript.HIRAGANA
                    || sc == Character.UnicodeScript.KATAKANA
                    || sc == Character.UnicodeScript.HANGUL) jpkr++;
            else if (sc == Character.UnicodeScript.LATIN) latin++;
        }
        if (jpkr >= 2) return LANG_JPKR;
        if (han >= 2) return LANG_ZH;
        if (latin >= 3) return LANG_EN;
        return LANG_OTHER;
    }

    static String songKey(Catalog.Song song) {
        if (song == null || song.tracks().isEmpty()) return "";
        Catalog.Track t = song.first();
        String title = t.title() == null ? "" : t.title().trim().toLowerCase(Locale.ROOT);
        String artist = primaryArtist(t.artist()).toLowerCase(Locale.ROOT);
        return title + "|" + artist;
    }

    static String primaryArtist(String artistField) {
        List<String> list = splitArtists(artistField);
        return list.isEmpty() ? "" : list.get(0);
    }

    static List<String> splitArtists(String artistField) {
        if (artistField == null || artistField.trim().isEmpty()) return Collections.emptyList();
        String[] parts = artistField.split("[/、,;&]+");
        List<String> out = new ArrayList<>();
        for (String p : parts) {
            String clean = p.trim();
            if (!clean.isEmpty() && !clean.equalsIgnoreCase("未知艺人") && !out.contains(clean)) {
                out.add(clean);
            }
        }
        return out;
    }

    private static void trimSet(LinkedHashSet<String> set, int max) {
        while (set.size() > max) {
            Iterator<String> it = set.iterator();
            if (!it.hasNext()) break;
            it.next();
            it.remove();
        }
    }

    private static JSONArray writeRecArray(List<RecommendationEngine.RecommendedSong> list) throws JSONException {
        JSONArray arr = new JSONArray();
        if (list == null) return arr;
        for (RecommendationEngine.RecommendedSong item : list) {
            arr.put(new JSONObject()
                    .put("song", item.song().json())
                    .put("reason", item.reason())
                    .put("score", item.score()));
        }
        return arr;
    }

    private static List<RecommendationEngine.RecommendedSong> readRecArray(JSONArray arr) {
        List<RecommendationEngine.RecommendedSong> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            JSONArray sArr = o.optJSONArray("song");
            if (sArr == null) continue;
            Catalog.Song song = Catalog.Song.from(sArr);
            if (!song.tracks().isEmpty()) {
                out.add(new RecommendationEngine.RecommendedSong(
                        song, o.optString("reason", ""), o.optDouble("score", 0.0)));
            }
        }
        return out;
    }
}
