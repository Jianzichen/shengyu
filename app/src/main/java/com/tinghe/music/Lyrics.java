package com.tinghe.music;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Multi-platform login-free lyric fetcher and LRC parser (NetEase, Kuwo, QQ, Kugou)
 * with cross-platform NetEase fallback and in-memory LRU caching.
 */
final class Lyrics {
    record Line(long timeMs, String text, String translation) {}

    record Document(List<Line> lines, boolean synced) {
        static final Document EMPTY = new Document(Collections.emptyList(), false);

        boolean isEmpty() {
            return lines == null || lines.isEmpty();
        }
    }

    private static final int MAX_CACHE = 40;
    private static final int CONNECT_TIMEOUT_MS = 2_500;
    private static final int READ_TIMEOUT_MS = 3_500;
    private static final Pattern TIME_TAG = Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]");
    private static final Pattern OFFSET_TAG = Pattern.compile("\\[offset:([+-]?\\d+)]", Pattern.CASE_INSENSITIVE);
    private static final Pattern META_TAG = Pattern.compile("^\\[(?:ti|ar|al|by|re|ve|id|hash|sign|qq|total|offset):.*]$", Pattern.CASE_INSENSITIVE);

    private static final LinkedHashMap<String, Document> CACHE = new LinkedHashMap<>(MAX_CACHE + 2, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Document> eldest) {
            return size() > MAX_CACHE;
        }
    };

    private Lyrics() {}

    static Document cached(String key) {
        if (key == null || key.isEmpty()) return null;
        synchronized (CACHE) {
            return CACHE.get(key);
        }
    }

    static Document fetch(Catalog.Track track) {
        if (track == null) return Document.EMPTY;
        String key = cacheKey(track);
        Document hit = cached(key);
        if (hit != null) return hit;

        Document result = fetchByTrackRef(track);
        if (result.isEmpty()) {
            result = fetchByNetEaseSearch(track);
        }
        synchronized (CACHE) {
            CACHE.put(key, result);
        }
        return result;
    }

    static String cacheKey(Catalog.Track track) {
        String audio = track.audio();
        if (audio != null && !audio.isEmpty()) return audio;
        return track.title() + "|" + track.artist();
    }

    static int activeIndex(Document doc, long positionMs) {
        if (doc == null || doc.isEmpty() || !doc.synced()) return -1;
        List<Line> lines = doc.lines();
        int lo = 0;
        int hi = lines.size() - 1;
        int ans = 0;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (lines.get(mid).timeMs() <= positionMs + 150L) {
                ans = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return ans;
    }

    private static Document fetchByTrackRef(Catalog.Track track) {
        String ref = track.audio();
        if (ref == null) return Document.EMPTY;
        if (ref.startsWith("restricted:")) ref = ref.substring("restricted:".length());
        int sep = ref.indexOf(':');
        if (sep <= 0) return Document.EMPTY;
        String platform = ref.substring(0, sep);
        String id = ref.substring(sep + 1);
        try {
            return switch (platform) {
                case "netease" -> fetchNetEase(id);
                case "kuwo" -> fetchKuwo(id);
                case "qq" -> fetchQq(id);
                case "kugou" -> fetchKugou(id, track);
                default -> Document.EMPTY;
            };
        } catch (Exception ignored) {
            return Document.EMPTY;
        }
    }

    private static Document fetchNetEase(String id) throws Exception {
        String url = "https://music.163.com/api/song/lyric?id=" + encode(id) + "&lv=1&kv=1&tv=-1";
        JSONObject root = new JSONObject(httpGet(url, "https://music.163.com/"));
        JSONObject lrc = root.optJSONObject("lrc");
        JSONObject tlrc = root.optJSONObject("tlyric");
        String mainText = lrc == null ? "" : lrc.optString("lyric", "");
        String transText = tlrc == null ? "" : tlrc.optString("lyric", "");
        return parseLrc(mainText, transText);
    }

    private static Document fetchKuwo(String id) throws Exception {
        String url = "https://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=" + encode(id);
        JSONObject root = new JSONObject(httpGet(url, "https://www.kuwo.cn/"));
        JSONObject data = root.optJSONObject("data");
        if (data == null) return Document.EMPTY;
        return parseKuwoLrcList(data.optJSONArray("lrclist"));
    }

    private static Document fetchQq(String mid) throws Exception {
        String url = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=" + encode(mid)
                + "&format=json&nobase64=1";
        JSONObject root = new JSONObject(httpGet(url, "https://y.qq.com/"));
        String mainText = unescapeHtml(root.optString("lyric", ""));
        String transText = unescapeHtml(root.optString("trans", ""));
        return parseLrc(mainText, transText);
    }

    private static Document fetchKugou(String rawId, Catalog.Track track) throws Exception {
        String hash = rawId.contains("|") ? rawId.substring(0, rawId.indexOf('|')) : rawId;
        String keyword = (track.artist().isEmpty() ? "" : track.artist() + " - ") + track.title();
        String searchUrl = "https://krcs.kugou.com/search?ver=1&man=yes&client=mobi&keyword="
                + encode(keyword) + "&duration=" + Math.max(0, track.duration()) + "&hash=" + encode(hash);
        JSONObject search = new JSONObject(httpGet(searchUrl, "https://www.kugou.com/"));
        JSONArray candidates = search.optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) return Document.EMPTY;
        JSONObject best = candidates.optJSONObject(0);
        if (best == null) return Document.EMPTY;
        String id = best.optString("id", "");
        String accesskey = best.optString("accesskey", "");
        if (id.isEmpty() || accesskey.isEmpty()) return Document.EMPTY;
        String dlUrl = "https://lyrics.kugou.com/download?ver=1&client=pc&id=" + encode(id)
                + "&accesskey=" + encode(accesskey) + "&fmt=lrc&charset=utf8";
        JSONObject dl = new JSONObject(httpGet(dlUrl, "https://www.kugou.com/"));
        String encoded = dl.optString("content", "");
        if (encoded.isEmpty()) return Document.EMPTY;
        String decoded = new String(Base64.decode(encoded, Base64.DEFAULT), StandardCharsets.UTF_8);
        return parseLrc(decoded, "");
    }

    private static Document fetchByNetEaseSearch(Catalog.Track track) {
        if (track.title().isEmpty()) return Document.EMPTY;
        try {
            String query = track.artist().isEmpty() ? track.title() : track.title() + " " + track.artist();
            Catalog.Page<Catalog.Track> results = ChineseSources.search(ChineseSources.NETEASE, query, 1);
            if (results == null || results.items().isEmpty()) return Document.EMPTY;
            for (Catalog.Track candidate : results.items()) {
                if (Catalog.sameRecording(track, candidate)) {
                    String ref = candidate.audio();
                    if (ref.startsWith("restricted:")) ref = ref.substring("restricted:".length());
                    if (ref.startsWith("netease:")) {
                        Document doc = fetchNetEase(ref.substring("netease:".length()));
                        if (!doc.isEmpty()) return doc;
                    }
                }
            }
            Catalog.Track first = results.items().get(0);
            String ref = first.audio();
            if (ref.startsWith("restricted:")) ref = ref.substring("restricted:".length());
            if (ref.startsWith("netease:")) {
                return fetchNetEase(ref.substring("netease:".length()));
            }
        } catch (Exception ignored) {}
        return Document.EMPTY;
    }

    static Document parseKuwoLrcList(JSONArray array) {
        if (array == null || array.length() == 0) return Document.EMPTY;
        List<Line> lines = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject obj = array.optJSONObject(i);
            if (obj == null) continue;
            String text = obj.optString("lineLyric", "").trim();
            if (text.isEmpty()) continue;
            double seconds = obj.optDouble("time", -1.0);
            if (seconds < 0) continue;
            lines.add(new Line((long) (seconds * 1000.0), text, ""));
        }
        if (lines.isEmpty()) return Document.EMPTY;
        lines.sort(Comparator.comparingLong(Line::timeMs));
        return new Document(lines, true);
    }

    static Document parseLrc(String mainLrc, String translationLrc) {
        if (mainLrc == null || mainLrc.trim().isEmpty()) return Document.EMPTY;
        long offsetMs = parseOffset(mainLrc);
        List<Line> mainLines = parseTimedLines(mainLrc, offsetMs);
        if (mainLines.isEmpty()) {
            List<Line> plain = new ArrayList<>();
            for (String raw : mainLrc.split("\\r?\\n")) {
                String trimmed = raw.trim();
                if (trimmed.isEmpty() || META_TAG.matcher(trimmed).matches()) continue;
                plain.add(new Line(0L, trimmed, ""));
            }
            return plain.isEmpty() ? Document.EMPTY : new Document(plain, false);
        }
        List<Line> transLines = translationLrc == null || translationLrc.trim().isEmpty()
                ? Collections.emptyList() : parseTimedLines(translationLrc, parseOffset(translationLrc));
        if (!transLines.isEmpty()) {
            List<Line> merged = new ArrayList<>(mainLines.size());
            for (Line line : mainLines) {
                String trans = findClosestTranslation(transLines, line.timeMs());
                merged.add(new Line(line.timeMs(), line.text(), trans));
            }
            mainLines = merged;
        }
        return new Document(mainLines, true);
    }

    private static long parseOffset(String lrc) {
        Matcher m = OFFSET_TAG.matcher(lrc);
        if (m.find()) {
            try { return Long.parseLong(m.group(1)); } catch (NumberFormatException ignored) {}
        }
        return 0L;
    }

    private static List<Line> parseTimedLines(String lrc, long offsetMs) {
        List<Line> result = new ArrayList<>();
        for (String raw : lrc.split("\\r?\\n")) {
            String trimmed = raw.trim();
            if (trimmed.isEmpty() || META_TAG.matcher(trimmed).matches()) continue;
            Matcher m = TIME_TAG.matcher(trimmed);
            List<Long> times = new ArrayList<>();
            int lastEnd = 0;
            while (m.find()) {
                long min = Long.parseLong(m.group(1));
                long sec = Long.parseLong(m.group(2));
                String frac = m.group(3);
                long ms = 0L;
                if (frac != null && !frac.isEmpty()) {
                    if (frac.length() == 1) ms = Long.parseLong(frac) * 100L;
                    else if (frac.length() == 2) ms = Long.parseLong(frac) * 10L;
                    else ms = Long.parseLong(frac.substring(0, 3));
                }
                times.add(Math.max(0L, min * 60_000L + sec * 1_000L + ms + offsetMs));
                lastEnd = m.end();
            }
            if (times.isEmpty()) continue;
            String text = trimmed.substring(lastEnd).trim();
            if (text.isEmpty()) continue;
            for (long t : times) {
                result.add(new Line(t, text, ""));
            }
        }
        result.sort(Comparator.comparingLong(Line::timeMs));
        return result;
    }

    private static String findClosestTranslation(List<Line> transLines, long targetMs) {
        String best = "";
        long bestDiff = 350L;
        for (Line t : transLines) {
            long diff = Math.abs(t.timeMs() - targetMs);
            if (diff <= bestDiff) {
                bestDiff = diff;
                best = t.text();
            }
        }
        return best;
    }

    private static String unescapeHtml(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        return raw.replace("&apos;", "'")
                .replace("&#39;", "'")
                .replace("&quot;", "\"")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">");
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8.name());
        } catch (java.io.UnsupportedEncodingException impossible) {
            return "";
        }
    }

    private static String httpGet(String url, String referer) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", Catalog.AUDIO_USER_AGENT);
            if (referer != null && !referer.isEmpty()) conn.setRequestProperty("Referer", referer);
            int code = conn.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    out.write(buf, 0, n);
                    if (out.size() > 512 * 1024) break;
                }
                return out.toString(StandardCharsets.UTF_8.name());
            }
        } finally {
            conn.disconnect();
        }
    }
}
