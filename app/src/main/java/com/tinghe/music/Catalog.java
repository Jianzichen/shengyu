package com.tinghe.music;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONArray;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.regex.Pattern;

final class Catalog {
    static final String AUDIO_USER_AGENT = "Tinghe/0.2";
    private static final Pattern RESTRICTED_KUWO = Pattern.compile("restricted:kuwo:[0-9]+");

    record Track(String title, String artist, String source, String audio, String type,
                 String artwork, long duration, String sourceDetails) {
        Track(String title, String artist, String source, String audio, String type, String artwork, long duration) {
            this(title, artist, source, audio, type, artwork, duration, "");
        }
        boolean restricted() { return audio.startsWith("restricted:"); }
        boolean blocksDirectPlayback() {
            return restricted() && (duration <= 0 || !RESTRICTED_KUWO.matcher(audio).matches()
                    || ChineseSources.KUWO_BLOCKED_DETAILS.equals(sourceDetails));
        }
        String providerReference() { return restricted() ? audio.substring("restricted:".length()) : audio; }
        boolean needsSearch() { return audio.equals("refind:"); }
        boolean hasPlaybackReference() { return !needsSearch() && !providerReference().startsWith("chart:"); }

        JSONObject json() throws JSONException {
            JSONObject data = new JSONObject().put("title", title).put("artist", artist)
                    .put("source", source).put("audio", audio).put("type", type)
                    .put("artwork", artwork).put("duration", duration);
            if (!sourceDetails.isEmpty()) data.put("sourceDetails", sourceDetails);
            return data;
        }

        static Track from(JSONObject json) throws JSONException {
            String source = json.getString("source");
            String title = json.getString("title");
            String artist = json.optString("artist");
            long duration = json.optLong("duration");
            switch (source) {
                case "Audius", "互联网档案馆", "维基共享资源", "咪咕音乐", "5sing":
                    return new Track(title, artist, "查找新版音源", "refind:", "", "", duration);
                default:
                    return new Track(title, artist, source, json.getString("audio"),
                            json.optString("type", "audio/mpeg"), json.optString("artwork"), duration,
                            json.optString("sourceDetails"));
            }
        }
    }

    record Song(List<Track> tracks) {
        Track first() { return tracks.get(0); }
        JSONArray json() throws JSONException {
            JSONArray array = new JSONArray();
            for (Track track : tracks) array.put(track.json());
            return array;
        }
        static Song from(JSONArray array) {
            List<Track> tracks = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject entry = array.optJSONObject(i);
                if (entry == null) continue;
                try { tracks.add(Track.from(entry)); } catch (JSONException ignored) {}
            }
            if (tracks.stream().anyMatch(track -> !track.needsSearch() && !track.blocksDirectPlayback())) {
                tracks.removeIf(Track::needsSearch);
            }
            return new Song(tracks);
        }
    }

    enum Quality {
        BEST, SONOS, SONOS_STANDARD, COMPATIBLE, STANDARD;

        boolean wantsFlac() { return this != COMPATIBLE && this != STANDARD; }
        boolean wantsHighFlac() { return this == BEST || this == SONOS; }

        Media check(Media candidate) throws IOException {
            if (candidate == null) return null;
            if ("audio/flac".equals(candidate.type())) {
                if (!wantsFlac()) throw new IOException("已切换到兼容音质");
                FlacInfo info = FlacInfo.read(candidate.address());
                if ((this == SONOS && !info.fitsSonos(24))
                        || (this == SONOS_STANDARD && !info.fitsSonos(16))) {
                    throw new IOException("FLAC 规格超出当前 Sonos 档位");
                }
                return new Media(candidate.track(), candidate.address(), candidate.type(), candidate.rate(), info);
            }
            if (this == SONOS_STANDARD || ((this == COMPATIBLE || this == STANDARD) && candidate.lossless())
                    || (this != BEST && !candidate.lossless() && candidate.rate() > 320)) {
                throw new IOException("音频规格超出当前播放档位");
            }
            return candidate;
        }
    }

    record Media(Track track, String address, String type, int rate, FlacInfo flac) {
        Media(Track track, String address, String type, int rate) {
            this(track, address, type, rate, null);
        }

        Track forRelay() {
            return new Track(track.title(), track.artist(), track.source(), address, type, track.artwork(), track.duration());
        }
        int priority() {
            if (flac != null) return 100_000 + flac.bitDepth() * 1_000 + Math.min(999, flac.sampleRate() / 1_000);
            return (lossless() ? 10_000 : 0) + rate;
        }
        boolean lossless() {
            return "audio/flac".equals(type) || "audio/alac".equals(type) || "audio/wav".equals(type);
        }
        String label() {
            if (flac != null) return flac.label();
            String format = switch (type) {
                case "audio/flac" -> "FLAC";
                case "audio/alac" -> "ALAC";
                case "audio/aac" -> "AAC";
                case "audio/ogg" -> "OGG";
                case "audio/mp4" -> "M4A";
                case "audio/wav" -> "WAV";
                default -> "MP3";
            };
            return rate > 0 ? format + " · " + rate + " kbps" : format;
        }
    }

    static final class Restricted extends IOException {
        Restricted() { super("没有可免登录播放的整首音源"); }
    }

    record Page<T>(List<T> items, boolean more) {}
    record SearchBatch<T>(List<List<T>> groups, Map<String, Integer> nextPages, List<String> offline) {
        boolean allOffline() { return groups.isEmpty() && !offline.isEmpty(); }
    }

    interface PageLoader<T> {
        Page<T> load(String platform, int page) throws IOException, JSONException;
    }

    static Map<String, Integer> firstPages() {
        Map<String, Integer> pages = new LinkedHashMap<>();
        for (String platform : ChineseSources.PLATFORMS) pages.put(platform, 1);
        return pages;
    }

    static <T> SearchBatch<T> searchPages(Map<String, Integer> pages, ExecutorService pool, PageLoader<T> loader)
            throws InterruptedException {
        List<String> platforms = new ArrayList<>(pages.keySet());
        List<Callable<Page<T>>> requests = new ArrayList<>();
        for (String platform : platforms) {
            int page = pages.get(platform);
            requests.add(() -> loader.load(platform, page));
        }
        List<Future<Page<T>>> replies = pool.invokeAll(requests);
        List<List<T>> groups = new ArrayList<>();
        Map<String, Integer> next = new LinkedHashMap<>();
        List<String> offline = new ArrayList<>();
        for (int i = 0; i < replies.size(); i++) {
            String platform = platforms.get(i);
            int page = pages.get(platform);
            try {
                Page<T> result = replies.get(i).get();
                groups.add(result.items());
                if (result.more()) next.put(platform, page + 1);
            } catch (ExecutionException failure) {
                offline.add(platform);
                next.put(platform, page);
            }
        }
        return new SearchBatch<>(groups, next, offline);
    }

    static List<Song> mergeSearch(List<Song> existing, List<List<Track>> results) {
        List<Song> songs = new ArrayList<>(existing.size());
        for (Song song : existing) songs.add(new Song(new ArrayList<>(song.tracks())));
        int length = results.stream().mapToInt(List::size).max().orElse(0);
        for (int offset = 0; offset < length; offset++) {
            for (List<Track> provider : results) {
                if (offset < provider.size()) add(songs, provider.get(offset), null);
            }
        }
        return songs;
    }

    /**
     * Append-only O(N) merge used when multiple platforms return asynchronously:
     * matching tracks attach to existing songs in-place without reordering;
     * new songs are appended to the end.
     */
    static List<Song> appendMerge(List<Song> existing, List<Track> incoming, List<String> priorityOrder) {
        List<Song> songs = new ArrayList<>(existing.size() + incoming.size());
        Map<String, List<Song>> buckets = new java.util.HashMap<>(Math.max(16, existing.size() * 2));
        java.util.Set<String> seenAudio = new java.util.HashSet<>(Math.max(32, existing.size() * 2));
        for (Song song : existing) {
            Song copy = new Song(new ArrayList<>(song.tracks()));
            songs.add(copy);
            for (Track t : copy.tracks()) seenAudio.add(t.audio());
            String bucketKey = bucketKey(copy.first());
            if (!bucketKey.isEmpty()) {
                buckets.computeIfAbsent(bucketKey, k -> new ArrayList<>(2)).add(copy);
            }
        }
        for (Track track : incoming) {
            if (!seenAudio.add(track.audio())) continue;
            String bucketKey = bucketKey(track);
            List<Song> candidates = bucketKey.isEmpty() ? null : buckets.get(bucketKey);
            Song matched = null;
            if (candidates != null) {
                for (Song song : candidates) {
                    if (song.tracks().stream().allMatch(ex -> sameRecording(ex, track))) {
                        matched = song;
                        break;
                    }
                }
            }
            if (matched != null) {
                if (shouldLead(track, matched.first(), priorityOrder)) matched.tracks().add(0, track);
                else matched.tracks().add(track);
            } else {
                List<Track> variants = new ArrayList<>();
                variants.add(track);
                Song created = new Song(variants);
                songs.add(created);
                if (!bucketKey.isEmpty()) {
                    buckets.computeIfAbsent(bucketKey, k -> new ArrayList<>(2)).add(created);
                }
            }
        }
        return songs;
    }

    private static String bucketKey(Track track) {
        String title = key(track.title());
        String artist = key(track.artist());
        if (title.isEmpty() || artist.isEmpty()) return "";
        return title + "|" + artist;
    }

    private static void add(List<Song> songs, Track track, List<String> priorityOrder) {
        for (Song song : songs) {
            if (song.tracks().stream().anyMatch(existing -> existing.audio().equals(track.audio()))) return;
            if (!song.tracks().stream().allMatch(existing -> sameRecording(existing, track))) continue;
            if (shouldLead(track, song.first(), priorityOrder)) song.tracks().add(0, track);
            else song.tracks().add(track);
            return;
        }
        List<Track> variants = new ArrayList<>();
        variants.add(track);
        songs.add(new Song(variants));
    }

    private static boolean shouldLead(Track candidate, Track current, List<String> priorityOrder) {
        if (current.restricted() && !candidate.restricted()) return true;
        if (!current.restricted() && candidate.restricted()) return false;
        if (priorityOrder == null || priorityOrder.isEmpty()) return false;
        int cIdx = priorityOrder.indexOf(candidate.source());
        int curIdx = priorityOrder.indexOf(current.source());
        if (cIdx < 0) cIdx = priorityOrder.size();
        if (curIdx < 0) curIdx = priorityOrder.size();
        return cIdx < curIdx;
    }

    private static final Pattern VERSION_TOKEN = Pattern.compile(
            "(live|现场版?|演唱会版?|伴奏版?|instrumental|inst|dj|remix|cover|翻唱|纯音乐|钢琴版?|吉他版?|acoustic|demo|sped\\s*up|slowed|nightcore|清唱|原声|完整版|合唱版?|粤语版?|国语版?|英文版?|日文版?|韩文版?)",
            Pattern.CASE_INSENSITIVE);

    static String versionTag(String title) {
        if (title == null || title.isEmpty()) return "";
        String norm = Normalizer.normalize(title, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        var matcher = VERSION_TOKEN.matcher(norm);
        List<String> tags = new ArrayList<>();
        while (matcher.find()) {
            String token = matcher.group(1).replaceAll("\\s+", "");
            if (token.startsWith("现场") || token.startsWith("演唱会")) token = "live";
            else if (token.startsWith("伴奏") || token.equals("inst")) token = "instrumental";
            else if (token.equals("翻唱")) token = "cover";
            if (!tags.contains(token)) tags.add(token);
        }
        if (tags.isEmpty()) return "";
        java.util.Collections.sort(tags);
        return String.join("+", tags);
    }

    static boolean sameRecording(Track first, Track second) {
        String title = key(first.title());
        String artist = key(first.artist());
        if (title.isEmpty() || artist.isEmpty() || !title.equals(key(second.title()))
                || !artist.equals(key(second.artist()))) return false;
        if (!versionTag(first.title()).equals(versionTag(second.title()))) return false;
        return first.duration() <= 0 || second.duration() <= 0
                || Math.abs(first.duration() - second.duration()) <= 5_000;
    }

    static boolean sameSong(Song first, Song second) {
        if (sameRecording(first.first(), second.first())) return true;
        return first.tracks().stream().anyMatch(a -> !a.needsSearch() && second.tracks().stream().anyMatch(b -> a.audio().equals(b.audio())));
    }

    static Media resolve(Track track, Quality quality) throws IOException, JSONException {
        if (track.blocksDirectPlayback()) throw new Restricted();
        if (track.needsSearch()) throw new IOException("请重新搜索该歌曲");
        return ChineseSources.resolve(track, quality);
    }

    static HttpURLConnection connect(String address) throws IOException {
        int remaining = PlaybackFallback.remainingNetworkTime();
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(Math.min(5_000, remaining));
        connection.setReadTimeout(Math.min(6_000, remaining));
        connection.setRequestProperty("User-Agent", AUDIO_USER_AGENT);
        return connection;
    }

    static String read(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8_192];
        for (int count; (count = in.read(buffer)) != -1;) {
            if (count + output.size() > limit) throw new IOException("Response too large");
            output.write(buffer, 0, count);
        }
        return output.toString(StandardCharsets.UTF_8.name());
    }

    private static String key(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", "");
    }
}
