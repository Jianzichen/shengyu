package com.tinghe.music;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Login-free, on-device 4-way music recommendation engine:
 * - Route A: Public playlist co-occurrence (cross-artist style generalization)
 * - Route B: NetEase public simiSong (high-precision similar tracks, 2.5s timeout)
 * - Route C: Top artist deep cuts (unplayed songs by favorite artists)
 * - Route D: Multi-platform chart exploration / cold-start fallback
 */
final class RecommendationEngine {
    record RecommendedSong(Catalog.Song song, String reason, double score) {}
    record DailyResult(List<RecommendedSong> mainList, List<RecommendedSong> reservePool, String subtitle) {}
    record Candidate(Catalog.Song song, String reason, double baseScore) {}

    private static final int DAILY_COUNT = 25;
    private static final int RESERVE_COUNT = 15;
    private static final int MAX_PER_ARTIST = 3;
    private static final Pattern NOISY_VERSION = Pattern.compile(
            "(伴奏|消音|铃声|片段|DJ串烧|广场舞|喊麦|翻唱教学|纯伴奏|卡拉OK|高潮版|手机铃声)",
            Pattern.CASE_INSENSITIVE);
    private static final ExecutorService RECALL_POOL = Executors.newFixedThreadPool(4);

    private RecommendationEngine() {}

    static boolean isNoisyVersion(String title, boolean allowDjOrLive) {
        if (title == null || title.isEmpty()) return false;
        if (NOISY_VERSION.matcher(title).find()) return true;
        if (!allowDjOrLive) {
            String lower = title.toLowerCase(Locale.ROOT);
            if (lower.contains("dj版") || lower.contains("dj舞曲") || lower.contains("慢摇")) return true;
        }
        return false;
    }

    static DailyResult generateDailyMix(Context context,
                                        TasteProfileStore profile,
                                        PlayHistoryStore history,
                                        boolean forceRefresh) {
        String today = TasteProfileStore.dayKey(System.currentTimeMillis());
        if (!forceRefresh) {
            TasteProfileStore.DailyCache cached = profile.loadDailyCache(today);
            if (cached != null && !cached.mainList().isEmpty()) {
                return new DailyResult(cached.mainList(), cached.reservePool(), buildSubtitle(profile, cached.mainList().size()));
            }
        }

        List<String> enabled = SourcePreferences.enabledPlatforms(context);
        List<TasteProfileStore.ArtistEntry> topArtists = profile.topArtists(8);
        List<TasteProfileStore.SeedEntry> topSeeds = profile.topSeeds(10);
        List<String> coldStyles = profile.coldStartStyles();

        Set<String> exclude = new HashSet<>();
        if (history != null) {
            List<Catalog.Song> recent = history.all();
            for (int i = 0; i < Math.min(25, recent.size()); i++) {
                exclude.add(TasteProfileStore.songKey(recent.get(i)));
            }
        }

        List<Candidate> raw = runParallelRecall(enabled, topArtists, topSeeds, coldStyles, null);
        DailyResult ranked = rerank(raw, profile, exclude, DAILY_COUNT, RESERVE_COUNT, System.currentTimeMillis());
        if (!ranked.mainList().isEmpty()) {
            profile.saveDailyCache(today, ranked.mainList(), ranked.reservePool());
        }
        return new DailyResult(ranked.mainList(), ranked.reservePool(), buildSubtitle(profile, ranked.mainList().size()));
    }

    static List<RecommendedSong> fetchRoamingBatch(Context context,
                                                   TasteProfileStore profile,
                                                   Catalog.Song anchorOrNull,
                                                   Set<String> excludeKeys,
                                                   int count) {
        List<String> enabled = SourcePreferences.enabledPlatforms(context);
        List<TasteProfileStore.ArtistEntry> topArtists = profile.topArtists(6);
        List<TasteProfileStore.SeedEntry> topSeeds = profile.topSeeds(8);
        List<String> coldStyles = profile.coldStartStyles();

        List<Candidate> raw = runParallelRecall(enabled, topArtists, topSeeds, coldStyles, anchorOrNull);
        DailyResult ranked = rerank(raw, profile, excludeKeys == null ? Collections.emptySet() : excludeKeys,
                count, 0, System.currentTimeMillis());
        return ranked.mainList();
    }

    static String buildSubtitle(TasteProfileStore profile, int count) {
        List<TasteProfileStore.ArtistEntry> top = profile.topArtists(2);
        if (!top.isEmpty()) {
            if (top.size() == 1) {
                return "结合 " + top.get(0).artist() + " 等近期口味生成 · " + count + " 首";
            }
            return "结合 " + top.get(0).artist() + "、" + top.get(1).artist() + " 等口味 · " + count + " 首";
        }
        List<String> styles = profile.coldStartStyles();
        if (!styles.isEmpty()) {
            return "基于 " + String.join(" / ", styles.subList(0, Math.min(2, styles.size()))) + " · " + count + " 首";
        }
        return "多平台精选探索 · " + count + " 首";
    }

    static DailyResult rerank(List<Candidate> rawCandidates,
                              TasteProfileStore profile,
                              Set<String> excludeKeys,
                              int targetCount,
                              int reserveCount,
                              long nowMs) {
        boolean allowDj = profile != null && profile.userLikesDjOrLive();
        int bucket = TasteProfileStore.currentTimeBucket(nowMs);
        Random rng = new Random(nowMs ^ (rawCandidates.size() * 31L));

        // 1. Filter & deduplicate via Catalog.sameSong (strictly preserving distinct versions)
        List<Candidate> merged = new ArrayList<>();
        for (Candidate c : rawCandidates) {
            if (c == null || c.song() == null || c.song().tracks().isEmpty()) continue;
            Catalog.Track primary = c.song().first();
            if (primary.title().isEmpty() || !primary.hasPlaybackReference()) continue;
            if (isNoisyVersion(primary.title(), allowDj)) continue;
            String sKey = TasteProfileStore.songKey(c.song());
            if (excludeKeys != null && excludeKeys.contains(sKey)) continue;
            if (profile != null && profile.isSongDisliked(c.song())) continue;

            int existingIdx = -1;
            for (int i = 0; i < merged.size(); i++) {
                if (Catalog.sameSong(merged.get(i).song(), c.song())) {
                    existingIdx = i;
                    break;
                }
            }
            if (existingIdx >= 0) {
                Candidate prev = merged.get(existingIdx);
                List<Catalog.Track> tracks = new ArrayList<>(prev.song().tracks());
                for (Catalog.Track t : c.song().tracks()) {
                    boolean dup = false;
                    for (Catalog.Track existingT : tracks) {
                        if (existingT.audio().equals(t.audio())) { dup = true; break; }
                    }
                    if (!dup) tracks.add(t);
                }
                double bestScore = Math.max(prev.baseScore(), c.baseScore()) + 0.3;
                String reason = prev.reason().isEmpty() ? c.reason() : prev.reason();
                merged.set(existingIdx, new Candidate(new Catalog.Song(tracks), reason, bestScore));
            } else {
                merged.add(c);
            }
        }

        // 2. Score with language affinity, time-of-day boost, multi-source playability, and jitter
        List<RecommendedSong> scored = new ArrayList<>(merged.size());
        for (Candidate c : merged) {
            Catalog.Song song = c.song();
            Catalog.Track t = song.first();
            double score = c.baseScore();
            if (profile != null) {
                score *= (1.0 + profile.languageAffinity(t));
                score *= (1.0 + profile.timeBucketBoost(t.artist(), bucket));
                double aScore = profile.artistScore(t.artist());
                if (aScore > 0) score += Math.min(1.5, Math.log1p(aScore) * 0.45);
            }
            if (song.tracks().size() >= 2) score *= 1.10;
            if (t.blocksDirectPlayback() && song.tracks().size() == 1) score *= 0.65;
            score *= (0.92 + rng.nextDouble() * 0.16);
            scored.add(new RecommendedSong(song, c.reason(), score));
        }
        scored.sort((a, b) -> Double.compare(b.score(), a.score()));

        // 3. Diversity-constrained greedy selection (max 3 per artist, no adjacent same artist)
        List<RecommendedSong> mainList = new ArrayList<>();
        List<RecommendedSong> reservePool = new ArrayList<>();
        Map<String, Integer> artistCounts = new HashMap<>();
        String lastArtist = "";
        List<RecommendedSong> remaining = new ArrayList<>(scored);

        while (mainList.size() < targetCount && !remaining.isEmpty()) {
            int pickIdx = -1;
            for (int i = 0; i < remaining.size(); i++) {
                RecommendedSong cand = remaining.get(i);
                String artist = TasteProfileStore.primaryArtist(cand.song().first().artist()).toLowerCase(Locale.ROOT);
                int cnt = artist.isEmpty() ? 0 : artistCounts.getOrDefault(artist, 0);
                if (cnt >= MAX_PER_ARTIST) continue;
                if (!artist.isEmpty() && artist.equals(lastArtist)) continue;
                pickIdx = i;
                break;
            }
            if (pickIdx < 0) {
                // Relax adjacent constraint if needed, still respect MAX_PER_ARTIST
                for (int i = 0; i < remaining.size(); i++) {
                    RecommendedSong cand = remaining.get(i);
                    String artist = TasteProfileStore.primaryArtist(cand.song().first().artist()).toLowerCase(Locale.ROOT);
                    int cnt = artist.isEmpty() ? 0 : artistCounts.getOrDefault(artist, 0);
                    if (cnt < MAX_PER_ARTIST) {
                        pickIdx = i;
                        break;
                    }
                }
            }
            if (pickIdx < 0) break;
            RecommendedSong chosen = remaining.remove(pickIdx);
            mainList.add(chosen);
            String artist = TasteProfileStore.primaryArtist(chosen.song().first().artist()).toLowerCase(Locale.ROOT);
            if (!artist.isEmpty()) {
                artistCounts.put(artist, artistCounts.getOrDefault(artist, 0) + 1);
                lastArtist = artist;
            }
        }

        for (RecommendedSong left : remaining) {
            if (reservePool.size() >= reserveCount) break;
            reservePool.add(left);
        }

        return new DailyResult(mainList, reservePool, "");
    }

    private static List<Candidate> runParallelRecall(List<String> enabledPlatforms,
                                                     List<TasteProfileStore.ArtistEntry> topArtists,
                                                     List<TasteProfileStore.SeedEntry> topSeeds,
                                                     List<String> coldStyles,
                                                     Catalog.Song anchor) {
        List<Callable<List<Candidate>>> tasks = new ArrayList<>();

        // Route A: Playlist co-occurrence (Primary cross-artist generalization)
        tasks.add(() -> recallByPlaylistCoOccurrence(enabledPlatforms, topArtists, coldStyles, anchor));

        // Route B: NetEase public simiSong (High-precision similar tracks, 2.5s timeout)
        tasks.add(() -> recallByNetEaseSimiSong(topSeeds, anchor));

        // Route C: Favorite artist deep cuts
        tasks.add(() -> recallByArtistDeepCuts(enabledPlatforms, topArtists, coldStyles, anchor));

        // Route D: Exploration / Chart fallback
        tasks.add(() -> recallByChartExploration(enabledPlatforms));

        List<Candidate> all = new ArrayList<>();
        try {
            List<Future<List<Candidate>>> futures = RECALL_POOL.invokeAll(tasks, 4_200L, TimeUnit.MILLISECONDS);
            for (Future<List<Candidate>> f : futures) {
                if (f.isDone() && !f.isCancelled()) {
                    try {
                        List<Candidate> part = f.get();
                        if (part != null) all.addAll(part);
                    } catch (Throwable ignored) {}
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return all;
    }

    private static List<Candidate> recallByPlaylistCoOccurrence(List<String> enabled,
                                                                List<TasteProfileStore.ArtistEntry> topArtists,
                                                                List<String> coldStyles,
                                                                Catalog.Song anchor) {
        List<Candidate> out = new ArrayList<>();
        List<String> queries = new ArrayList<>();
        if (anchor != null && !anchor.tracks().isEmpty()) {
            String a = TasteProfileStore.primaryArtist(anchor.first().artist());
            if (!a.isEmpty()) queries.add(a);
            queries.add(anchor.first().title());
        } else if (!topArtists.isEmpty()) {
            for (int i = 0; i < Math.min(2, topArtists.size()); i++) queries.add(topArtists.get(i).artist());
        } else if (!coldStyles.isEmpty()) {
            for (int i = 0; i < Math.min(2, coldStyles.size()); i++) queries.add(coldStyles.get(i));
        } else {
            return out;
        }

        String plat = enabled.contains(ChineseSources.NETEASE) ? ChineseSources.NETEASE
                : (enabled.contains(ChineseSources.QQ) ? ChineseSources.QQ : enabled.get(0));
        for (String q : queries) {
            try {
                Catalog.Page<RemotePlaylists.Listing> page = RemotePlaylists.search(plat, q, 1);
                if (page == null || page.items().isEmpty()) continue;
                RemotePlaylists.Listing chosen = page.items().get(0);
                List<Catalog.Song> songs = RemotePlaylists.tracks(chosen);
                int limit = Math.min(24, songs.size());
                String reason = anchor != null
                        ? "与《" + anchor.first().title() + "》同风格歌单"
                        : "来自与你口味相近的精选歌单";
                for (int i = 0; i < limit; i++) {
                    out.add(new Candidate(songs.get(i), reason, 4.2 - i * 0.05));
                }
            } catch (Throwable ignored) {}
        }
        return out;
    }

    private static List<Candidate> recallByNetEaseSimiSong(List<TasteProfileStore.SeedEntry> topSeeds,
                                                           Catalog.Song anchor) {
        List<Candidate> out = new ArrayList<>();
        List<Catalog.Song> seedsToQuery = new ArrayList<>();
        if (anchor != null) {
            seedsToQuery.add(anchor);
        } else {
            for (int i = 0; i < Math.min(3, topSeeds.size()); i++) {
                seedsToQuery.add(topSeeds.get(i).song());
            }
        }
        for (Catalog.Song seed : seedsToQuery) {
            String neteaseId = extractNetEaseId(seed);
            if (neteaseId.isEmpty()) {
                neteaseId = resolveNetEaseIdBySearch(seed.first());
            }
            if (neteaseId.isEmpty()) continue;
            try {
                List<Catalog.Song> simi = fetchNetEaseSimiSongs(neteaseId);
                String reason = "与《" + seed.first().title() + "》风格相似";
                for (int i = 0; i < simi.size(); i++) {
                    out.add(new Candidate(simi.get(i), reason, 5.0 - i * 0.12));
                }
            } catch (Throwable ignored) {}
        }
        return out;
    }

    private static List<Candidate> recallByArtistDeepCuts(List<String> enabled,
                                                          List<TasteProfileStore.ArtistEntry> topArtists,
                                                          List<String> coldStyles,
                                                          Catalog.Song anchor) {
        List<Candidate> out = new ArrayList<>();
        List<String> targets = new ArrayList<>();
        if (anchor != null && !anchor.tracks().isEmpty()) {
            String a = TasteProfileStore.primaryArtist(anchor.first().artist());
            if (!a.isEmpty()) targets.add(a);
        } else if (!topArtists.isEmpty()) {
            List<TasteProfileStore.ArtistEntry> pool = new ArrayList<>(topArtists);
            Collections.shuffle(pool);
            for (int i = 0; i < Math.min(3, pool.size()); i++) targets.add(pool.get(i).artist());
        } else if (!coldStyles.isEmpty()) {
            targets.addAll(coldStyles.subList(0, Math.min(2, coldStyles.size())));
        } else {
            return out;
        }

        String plat = enabled.get(0);
        for (String artist : targets) {
            try {
                Catalog.Page<Catalog.Track> found = ChineseSources.search(plat, artist, 1);
                if (found == null || found.items().isEmpty()) continue;
                int limit = Math.min(12, found.items().size());
                String reason = topArtists.isEmpty() && anchor == null
                        ? "为你精选 · " + artist
                        : "因为你常听 " + artist;
                for (int i = 0; i < limit; i++) {
                    Catalog.Track t = found.items().get(i);
                    out.add(new Candidate(new Catalog.Song(Collections.singletonList(t)), reason, 4.0 - i * 0.08));
                }
            } catch (Throwable ignored) {}
        }
        return out;
    }

    private static List<Candidate> recallByChartExploration(List<String> enabled) {
        List<Candidate> out = new ArrayList<>();
        Charts.Chart pick = null;
        for (Charts.Platform p : Charts.PLATFORMS) {
            if (enabled.contains(p.name()) && !p.charts().isEmpty()) {
                pick = p.charts().get(0);
                break;
            }
        }
        if (pick == null) return out;
        try {
            List<Charts.Entry> entries = Charts.page(pick, 1).items();
            int limit = Math.min(20, entries.size());
            for (int i = 0; i < limit; i++) {
                out.add(new Candidate(entries.get(i).song(), "近期人气热歌探索", 2.4 - i * 0.03));
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static String extractNetEaseId(Catalog.Song song) {
        if (song == null) return "";
        for (Catalog.Track t : song.tracks()) {
            String ref = t.audio();
            if (ref == null) continue;
            if (ref.startsWith("restricted:")) ref = ref.substring("restricted:".length());
            if (ref.startsWith("netease:")) {
                String id = ref.substring("netease:".length()).trim();
                if (id.matches("\\d+")) return id;
            }
        }
        return "";
    }

    private static String resolveNetEaseIdBySearch(Catalog.Track track) {
        if (track == null || track.title().isEmpty()) return "";
        try {
            String q = (track.title() + " " + TasteProfileStore.primaryArtist(track.artist())).trim();
            Catalog.Page<Catalog.Track> p = ChineseSources.search(ChineseSources.NETEASE, q, 1);
            if (p != null) {
                for (Catalog.Track cand : p.items()) {
                    if (Catalog.sameRecording(track, cand)) {
                        String ref = cand.audio();
                        if (ref.startsWith("restricted:")) ref = ref.substring("restricted:".length());
                        if (ref.startsWith("netease:")) return ref.substring("netease:".length());
                    }
                }
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private static List<Catalog.Song> fetchNetEaseSimiSongs(String songId) throws Exception {
        String url = "https://music.163.com/api/v1/discovery/simiSong?songid=" + songId;
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(2_500);
        conn.setReadTimeout(2_500);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
        conn.setRequestProperty("Referer", "https://music.163.com/");
        try {
            if (conn.getResponseCode() != 200) return Collections.emptyList();
            String raw;
            try (InputStream in = conn.getInputStream()) {
                raw = Catalog.read(in, 256 * 1024);
            }
            JSONObject root = new JSONObject(raw);
            JSONArray arr = root.optJSONArray("songs");
            if (arr == null) return Collections.emptyList();
            List<Catalog.Song> out = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                long id = o.optLong("id", 0L);
                String name = o.optString("name", "").trim();
                if (id <= 0L || name.isEmpty()) continue;
                JSONArray artists = o.optJSONArray("artists");
                StringBuilder artistSb = new StringBuilder();
                if (artists != null) {
                    for (int k = 0; k < artists.length(); k++) {
                        JSONObject a = artists.optJSONObject(k);
                        if (a == null) continue;
                        String an = a.optString("name", "").trim();
                        if (!an.isEmpty()) {
                            if (artistSb.length() > 0) artistSb.append(" / ");
                            artistSb.append(an);
                        }
                    }
                }
                JSONObject album = o.optJSONObject("album");
                String pic = album == null ? "" : album.optString("picUrl", "");
                if (pic.startsWith("http://")) pic = "https://" + pic.substring(7);
                long dur = o.optLong("duration", 0L);
                Catalog.Track track = new Catalog.Track(name, artistSb.toString(), ChineseSources.NETEASE,
                        "netease:" + id, "audio/mpeg", pic, dur, "");
                out.add(new Catalog.Song(Collections.singletonList(track)));
            }
            return out;
        } finally {
            conn.disconnect();
        }
    }
}
