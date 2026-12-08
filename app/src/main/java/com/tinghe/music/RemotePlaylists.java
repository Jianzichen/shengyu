package com.tinghe.music;

import static com.tinghe.music.ChineseSources.*;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

final class RemotePlaylists {
    static final int TRACK_LIMIT = 200;
    private static final int PAGE_SIZE = 16;
    private static final String NETEASE_HOME = "https://music.163.com/";
    private static final String QQ_HOME = "https://y.qq.com/";
    private static final String KUWO_HOME = "https://www.kuwo.cn/";
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}]+");

    record Listing(String platform, String id, String title, String artwork, int count) {}
    record ParsedLink(String platform, String id) {}
    record ImportedPlaylist(String platform, String id, String title, List<Catalog.Song> songs) {}
    private record Match(Listing item, int score) {}
    private static final Pattern URL_PATTERN = Pattern.compile("https?://[^\\s\"'<>]+");
    private static final Pattern NETEASE_ID = Pattern.compile("(?:[?&#]id=|/playlist/)(\\d+)");
    private static final Pattern QQ_ID = Pattern.compile("(?:[?&#](?:id|disstid)=|/playlist/|/taoge\\.html\\?[^\\s]*id=)(\\d+)");
    private static final Pattern KUWO_ID = Pattern.compile("(?:playlist_detail/|pid=)(\\d+)");

    static ParsedLink parseShareLink(String input) throws IOException {
        if (input == null || input.trim().isEmpty()) throw new IOException("请粘贴网易云、QQ 或酷我歌单分享链接");
        String text = input.trim();
        var urlMatcher = URL_PATTERN.matcher(text);
        String url = urlMatcher.find() ? urlMatcher.group() : text;
        if (url.contains("163cn.tv/") || url.contains("c6.y.qq.com/") || url.contains("y.qq.com/base/")) {
            url = resolveRedirect(url);
        }
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.contains("163.com") || lower.contains("163cn.tv")) {
            var m = NETEASE_ID.matcher(url);
            if (m.find()) return new ParsedLink(NETEASE, m.group(1));
        } else if (lower.contains("qq.com")) {
            var m = QQ_ID.matcher(url);
            if (m.find()) return new ParsedLink(QQ, m.group(1));
        } else if (lower.contains("kuwo.cn")) {
            var m = KUWO_ID.matcher(url);
            if (m.find()) return new ParsedLink(KUWO, m.group(1));
        }
        throw new IOException("未识别到有效的网易云、QQ 或酷我歌单链接");
    }

    static ImportedPlaylist importByLink(String input) throws IOException, JSONException {
        ParsedLink parsed = parseShareLink(input);
        String title = fetchPlaylistTitle(parsed.platform(), parsed.id());
        List<Catalog.Song> songs = tracks(new Listing(parsed.platform(), parsed.id(), title, "", 0));
        if (songs.isEmpty()) throw new IOException("该歌单暂无可导入曲目");
        return new ImportedPlaylist(parsed.platform(), parsed.id(),
                title.isEmpty() ? parsed.platform() + "导入歌单" : title, songs);
    }

    private static String resolveRedirect(String shortUrl) throws IOException {
        java.net.HttpURLConnection conn = Catalog.connect(shortUrl);
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(4_000);
            conn.setReadTimeout(4_000);
            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = conn.getHeaderField("Location");
                if (loc != null && !loc.isEmpty()) return loc;
            }
            return shortUrl;
        } finally {
            conn.disconnect();
        }
    }

    private static String fetchPlaylistTitle(String platform, String id) {
        try {
            if (NETEASE.equals(platform)) {
                JSONObject root = get(NETEASE_HOME + "api/v6/playlist/detail?" + form("id", id, "n", "1", "s", "0"), NETEASE_HOME);
                JSONObject pl = root.optJSONObject("playlist");
                return pl == null ? "" : clean(pl.optString("name")).trim();
            }
            if (QQ.equals(platform)) {
                JSONObject root = get("https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg?"
                        + form("type", "1", "json", "1", "utf8", "1", "onlysong", "0", "disstid", id, "format", "json",
                        "g_tk", "5381", "loginUin", "0", "hostUin", "0", "inCharset", "utf8", "outCharset", "utf-8",
                        "notice", "0", "platform", "yqq", "needNewCode", "0"), QQ_HOME);
                JSONObject pl = children(root, "cdlist").optJSONObject(0);
                return pl == null ? "" : clean(pl.optString("dissname")).trim();
            }
            if (KUWO.equals(platform)) {
                JSONObject root = get("https://nplserver.kuwo.cn/pl.svc?"
                        + form("op", "getlistinfo", "pid", id, "pn", "0", "rn", "1",
                        "encode", "utf8", "keyset", "pl2012", "identity", "kuwo", "pcmp4", "1", "vipver", "1", "newver", "1"), KUWO_HOME);
                return clean(root.optString("title")).trim();
            }
        } catch (Exception ignored) {}
        return "";
    }

    static Catalog.Page<Listing> search(String platform, String query, int page) throws IOException, JSONException {
        return switch (platform) {
            case NETEASE -> searchNetEase(query, page);
            case QQ -> searchQQ(query, page);
            case KUWO -> searchKuwo(query, page);
            case KUGOU -> KugouCatalog.searchPlaylists(query, page, PAGE_SIZE);
            default -> throw new IOException("未知歌单平台");
        };
    }

    static List<Listing> mergeSearch(List<Listing> existing, List<List<Listing>> groups, String query) {
        Set<String> seen = new HashSet<>();
        List<Match> matches = new ArrayList<>();
        List<Listing> listings = new ArrayList<>(existing);
        for (Listing item : existing) seen.add(item.platform() + ":" + item.id());
        for (List<Listing> group : groups) {
            for (Listing item : group) {
                int score = matchScore(item.title(), query);
                if (score > 0 && seen.add(item.platform() + ":" + item.id())) matches.add(new Match(item, score));
            }
        }
        matches.sort(Comparator.comparingInt(Match::score).reversed());
        for (Match match : matches) listings.add(match.item());
        return listings;
    }

    static int matchScore(String title, String query) {
        String name = key(title);
        String term = key(query);
        if (term.isEmpty()) return 0;
        if (name.equals(term)) return 200;
        if (name.contains(term)) return 100;
        String[] words = SEPARATORS.split(query.toLowerCase(Locale.ROOT).trim());
        if (words.length > 1 && Arrays.stream(words).filter(word -> !word.isEmpty()).allMatch(name::contains)) return 80;
        if (term.length() < 6 || !term.codePoints().allMatch(Character::isIdeographic)) return 0;
        Set<String> common = new HashSet<>();
        for (int i = 0; i + 1 < term.length(); i++) {
            String pair = term.substring(i, i + 2);
            if (name.contains(pair)) common.add(pair);
        }
        return common.size() >= term.length() / 2 ? common.size() : 0;
    }

    private static String key(String title) {
        return SEPARATORS.matcher(title.toLowerCase(Locale.ROOT)).replaceAll("");
    }

    private static Catalog.Page<Listing> searchNetEase(String query, int page) throws IOException, JSONException {
        String params = form("s", query, "type", "1000", "limit", Integer.toString(PAGE_SIZE),
                "offset", Integer.toString((page - 1) * PAGE_SIZE));
        JSONObject root = request(NETEASE_HOME + "api/search/get/web?" + params, NETEASE_HOME, params,
                "application/x-www-form-urlencoded");
        if (root.optInt("code") != 200) throw new IOException("网易云歌单搜索失败");
        JSONArray rows = children(object(root, "result"), "playlists");
        return new Catalog.Page<>(listings(rows, NETEASE, "id", "name", "coverImgUrl", "trackCount"), rows.length() >= PAGE_SIZE);
    }

    private static Catalog.Page<Listing> searchQQ(String query, int page) throws IOException, JSONException {
        JSONObject root = get("https://c.y.qq.com/soso/fcgi-bin/client_music_search_songlist?"
                + form("query", query, "page_no", Integer.toString(page - 1), "num_per_page", Integer.toString(PAGE_SIZE), "format", "json",
                "remoteplace", "txt.yqq.playlist", "flag_qc", "0"), QQ_HOME + "portal/search.html");
        if (root.optInt("code", -1) != 0) throw new IOException("QQ 音乐歌单搜索失败");
        JSONArray rows = children(object(root, "data"), "list");
        return new Catalog.Page<>(listings(rows, QQ, "dissid", "dissname", "imgurl", "song_count"), rows.length() >= PAGE_SIZE);
    }

    private static Catalog.Page<Listing> searchKuwo(String query, int page) throws IOException, JSONException {
        JSONObject root = get("https://search.kuwo.cn/r.s?"
                + form("all", query, "ft", "playlist", "itemset", "web_2013", "client", "kt",
                "pcmp4", "1", "geo", "c", "vipver", "1", "pn", Integer.toString(page - 1), "rn", Integer.toString(PAGE_SIZE), "rformat", "json",
                "encoding", "utf8"), KUWO_HOME);
        if (!root.has("TOTAL") && !root.has("abslist")) throw new IOException("酷我音乐歌单搜索失败");
        JSONArray rows = children(root, "abslist");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row != null && value(row, "hts_pic").isEmpty()) row.put("hts_pic", value(row, "pic"));
        }
        return new Catalog.Page<>(listings(rows, KUWO, "playlistid", "name", "hts_pic", "songnum"), rows.length() >= PAGE_SIZE);
    }

    static List<Listing> listings(JSONArray rows, String platform, String idKey, String titleKey,
                                          String coverKey, String countKey) {
        List<Listing> lists = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            String id = value(row, idKey);
            String title = clean(value(row, titleKey)).trim();
            if (!id.matches("\\d+") || title.isEmpty()) continue;
            lists.add(new Listing(platform, id, title, artworkUrl(value(row, coverKey).replace("{size}", "240")),
                    row.optInt(countKey)));
        }
        return lists;
    }

    static List<Catalog.Song> tracks(Listing list) throws IOException, JSONException {
        if (!list.id().matches("\\d+")) throw new IOException("歌单地址无效");
        return switch (list.platform()) {
            case NETEASE -> netEaseTracks(list.id());
            case QQ -> qqTracks(list.id());
            case KUWO -> kuwoTracks(list.id());
            case KUGOU -> KugouCatalog.playlist(list.id(), TRACK_LIMIT);
            default -> throw new IOException("未知歌单平台");
        };
    }

    private static List<Catalog.Song> netEaseTracks(String id) throws IOException, JSONException {
        JSONObject root = get(NETEASE_HOME + "api/v6/playlist/detail?" + form("id", id, "n", "200", "s", "0"), NETEASE_HOME);
        JSONObject playlist = root.optJSONObject("playlist");
        if (root.optInt("code") != 200 || playlist == null) throw new IOException("网易云歌单暂时不可用");
        JSONArray ids = children(playlist, "trackIds");
        Map<Long, Catalog.Track> songs = new HashMap<>();
        collectNetEase(songs, children(playlist, "tracks"), children(root, "privileges"));
        if (ids.length() == 0) {
            List<Catalog.Song> result = new ArrayList<>();
            append(result, children(playlist, "tracks"), row -> songs.get(row.optLong("id")));
            return result;
        }
        List<Long> order = new ArrayList<>();
        JSONArray missing = new JSONArray();
        for (int i = 0; i < Math.min(ids.length(), TRACK_LIMIT); i++) {
            JSONObject item = ids.optJSONObject(i);
            if (item == null || item.optLong("id") <= 0) continue;
            long trackId = item.optLong("id");
            order.add(trackId);
            if (!songs.containsKey(trackId)) missing.put(new JSONObject().put("id", trackId));
            if (missing.length() == 50) {
                loadNetEaseBatch(songs, missing);
                missing = new JSONArray();
            }
        }
        if (missing.length() > 0) loadNetEaseBatch(songs, missing);
        List<Catalog.Song> result = new ArrayList<>();
        for (long trackId : order) add(result, songs.get(trackId));
        return result;
    }

    static void loadNetEaseBatch(Map<Long, Catalog.Track> songs, JSONArray ids) throws IOException, JSONException {
        JSONObject root = get(NETEASE_HOME + "api/v3/song/detail?" + form("c", ids.toString()), NETEASE_HOME);
        if (root.optInt("code") != 200) throw new IOException("网易云歌单曲目加载失败");
        collectNetEase(songs, children(root, "songs"), children(root, "privileges"));
    }

    static void collectNetEase(Map<Long, Catalog.Track> songs, JSONArray rows, JSONArray rights) {
        Map<Long, JSONObject> permissions = new HashMap<>();
        for (int i = 0; i < rights.length(); i++) {
            JSONObject item = rights.optJSONObject(i);
            if (item != null) permissions.put(item.optLong("id"), item);
        }
        for (int i = 0; i < rows.length(); i++) {
            JSONObject item = rows.optJSONObject(i);
            if (item == null) continue;
            long id = item.optLong("id");
            Catalog.Track track = neteaseTrack(item, permissions.get(id));
            if (track != null) songs.put(id, track);
        }
    }

    private static List<Catalog.Song> qqTracks(String id) throws IOException, JSONException {
        try {
            JSONObject param = new JSONObject()
                    .put("disstid", Long.parseLong(id))
                    .put("song_begin", 0)
                    .put("song_num", TRACK_LIMIT)
                    .put("onlysonglist", 0)
                    .put("userinfo", 0)
                    .put("tag", 1);
            JSONObject payload = new JSONObject()
                    .put("comm", new JSONObject().put("ct", 24).put("cv", 4747474))
                    .put("req", new JSONObject()
                            .put("module", "music.srfDissInfo.aiDissInfo")
                            .put("method", "uniform_get_Dissinfo")
                            .put("param", param));
            JSONObject root = request("https://u.y.qq.com/cgi-bin/musicu.fcg", QQ_HOME,
                    payload.toString(), "application/json");
            JSONObject data = object(object(root, "req"), "data");
            JSONArray songlist = children(data, "songlist");
            if (songlist.length() > 0) {
                List<Catalog.Song> result = new ArrayList<>();
                append(result, songlist, ChineseSources::qqTrack);
                if (!result.isEmpty()) return result;
            }
        } catch (Exception ignored) {}

        JSONObject root = get("https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg?"
                + form("type", "1", "json", "1", "utf8", "1", "onlysong", "0", "disstid", id, "format", "json",
                "g_tk", "5381", "loginUin", "0", "hostUin", "0", "inCharset", "utf8", "outCharset", "utf-8",
                "notice", "0", "platform", "yqq", "needNewCode", "0"), QQ_HOME);
        JSONObject playlist = children(root, "cdlist").optJSONObject(0);
        if (root.optInt("code", -1) != 0 || root.optInt("subcode") != 0 || playlist == null) {
            throw new IOException("QQ 音乐歌单暂时不可用");
        }
        List<Catalog.Song> result = new ArrayList<>();
        append(result, children(playlist, "songlist"), ChineseSources::qqTrack);
        return result;
    }

    private static List<Catalog.Song> kuwoTracks(String id) throws IOException, JSONException {
        List<Catalog.Song> result = new ArrayList<>();
        for (int page = 0; page < TRACK_LIMIT / 100; page++) {
            JSONObject root = get("https://nplserver.kuwo.cn/pl.svc?"
                    + form("op", "getlistinfo", "pid", id, "pn", Integer.toString(page), "rn", "100",
                    "encode", "utf8", "keyset", "pl2012", "identity", "kuwo", "pcmp4", "1", "vipver", "1", "newver", "1"), KUWO_HOME);
            if (!root.has("musiclist")) throw new IOException("酷我音乐歌单暂时不可用");
            JSONArray rows = children(root, "musiclist");
            append(result, rows, ChineseSources::kuwoTrack);
            if (rows.length() < 100) break;
        }
        return result;
    }

    private static void append(List<Catalog.Song> result, JSONArray rows, Function<JSONObject, Catalog.Track> parse) {
        for (int i = 0; i < Math.min(rows.length(), TRACK_LIMIT); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row != null) add(result, parse.apply(row));
        }
    }

    private static void add(List<Catalog.Song> songs, Catalog.Track track) {
        if (track != null) songs.add(new Catalog.Song(java.util.Collections.singletonList(track)));
    }
}
