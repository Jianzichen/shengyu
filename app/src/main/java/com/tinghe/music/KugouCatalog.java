package com.tinghe.music;

import static com.tinghe.music.ChineseSources.*;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class KugouCatalog {
    private static final String SEARCH = "http://songsearch.kugou.com/song_search_v2?";
    private static final String CATALOG = "http://mobilecdn.kugou.com/api/v3/";
    private static final String HOME = "http://m.kugou.com/";
    private static final String MOBILE_AGENT = "Mozilla/5.0 (iPhone; CPU iPhone OS 13_2_3 like Mac OS X) "
            + "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/13.0.3 Mobile/15E148 Safari/604.1";
    private static final String ANDROID_AGENT = "Mozilla/5.0 (Linux; Android 10; Mobile) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    static Catalog.Page<Catalog.Track> search(String query, int page, int size) throws IOException, JSONException {
        JSONObject data = data(get(SEARCH + form("keyword", query, "platform", "WebFilter", "format", "json",
                "page", Integer.toString(page), "pagesize", Integer.toString(size), "userid", "-1", "clientver", "",
                "tag", "em", "filter", "2", "iscorrection", "1", "privilege_filter", "0"), ANDROID_AGENT));
        JSONArray rows = children(data, "lists");
        List<Catalog.Track> tracks = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            Catalog.Track track = track(rows.optJSONObject(i));
            if (track != null) tracks.add(track);
        }
        return new Catalog.Page<>(tracks, more(data, rows, page, size));
    }

    static Catalog.Page<RemotePlaylists.Listing> searchPlaylists(String query, int page, int size)
            throws IOException, JSONException {
        JSONObject data = data(get(CATALOG + "search/special?" + form("keyword", query, "platform", "WebFilter",
                "format", "json", "page", Integer.toString(page), "pagesize", Integer.toString(size), "filter", "0"),
                MOBILE_AGENT));
        JSONArray rows = children(data, "info");
        List<RemotePlaylists.Listing> lists = RemotePlaylists.listings(rows, KUGOU, "specialid", "specialname",
                "imgurl", "songcount");
        return new Catalog.Page<>(lists, more(data, rows, page, size));
    }

    static List<Catalog.Song> playlist(String id, int size) throws IOException, JSONException {
        JSONObject data = data(get(CATALOG + "special/song?" + form("specialid", id, "page", "1", "pagesize",
                Integer.toString(size), "version", "9108", "area_code", "1"), MOBILE_AGENT));
        List<Catalog.Song> songs = new ArrayList<>();
        JSONArray rows = children(data, "info");
        for (int i = 0; i < Math.min(rows.length(), size); i++) {
            Catalog.Track track = track(rows.optJSONObject(i));
            if (track != null) songs.add(new Catalog.Song(Collections.singletonList(track)));
        }
        return songs;
    }

    static List<Charts.Listing> charts() throws IOException, JSONException {
        JSONObject data = data(get(CATALOG + "rank/list?" + form("version", "9108", "plat", "0", "showtype", "2",
                "parentid", "0", "apiver", "2", "area_code", "1", "withsong", "1", "with_res_tag", "0",
                "page", "1", "pagesize", "100"), MOBILE_AGENT));
        List<Charts.Listing> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        JSONArray rows = children(data, "info");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            String id = value(row, "rankid");
            String name = value(row, "rankname");
            if (id.matches("[0-9]+") && !name.isEmpty() && seen.add(id)) {
                String cover = first(value(row, "img_cover"), value(row, "img_9")).replace("{size}", "240");
                result.add(new Charts.Listing(new Charts.Chart(KUGOU, clean(name), id), artworkUrl(cover)));
            }
        }
        return result;
    }

    static Catalog.Page<Charts.Entry> chart(String id, int page, int size) throws IOException, JSONException {
        JSONObject data = data(get(CATALOG + "rank/song?" + form("version", "9108", "plat", "0", "ranktype", "0",
                "area_code", "1", "rankid", id, "page", Integer.toString(page), "pagesize", Integer.toString(size),
                "with_res_tag", "0"), MOBILE_AGENT));
        List<Charts.Entry> entries = new ArrayList<>();
        JSONArray rows = children(data, "info");
        int offset = (page - 1) * size;
        for (int i = 0; i < rows.length(); i++) {
            Catalog.Track track = track(rows.optJSONObject(i));
            Charts.add(entries, KUGOU, id, offset + i + 1, track);
        }
        return new Catalog.Page<>(entries, more(data, rows, page, size));
    }

    private static Catalog.Track track(JSONObject row) throws JSONException {
        if (row == null) return null;
        String hash = hash(first(value(row, "FileHash"), value(row, "hash")));
        if (hash.isEmpty()) return null;
        String[] filename = value(row, "filename").split(" - ", 2);
        String title = first(value(row, "SongName"), value(row, "songname"), value(row, "remark"),
                filename[filename.length - 1]);
        String artist = first(value(row, "SingerName"), value(children(row, "authors").optJSONObject(0), "author_name"),
                filename.length > 1 ? filename[0] : "");
        if (title.isEmpty()) return null;
        long duration = row.optLong("Duration", row.optLong("duration"));
        boolean restricted = row.optInt("PayType", row.optInt("pay_type")) > 0
                || row.optInt("Privilege", row.optInt("privilege")) > 0;
        String artwork = first(value(row, "Image"), value(row, "album_sizable_cover"),
                value(object(row, "trans_param"), "union_cover")).replace("{size}", "240");
        JSONObject hashes = new JSONObject().put("128k", hash);
        putHash(hashes, "320k", first(value(row, "HQFileHash"), value(row, "320hash"), value(row, "hash_high")));
        putHash(hashes, "flac", first(value(row, "SQFileHash"), value(row, "sqhash")));
        if ("flac".equalsIgnoreCase(value(row, "extname_super"))) {
            putHash(hashes, "flac24bit", value(row, "hash_super"));
        }
        JSONObject details = new JSONObject().put("hash", hash).put("hashes", hashes)
                .put("albumId", first(value(row, "AlbumID"), value(row, "album_id")))
                .put("albumName", first(value(row, "AlbumName"), value(row, "album_name")))
                .put("songmid", first(value(row, "MixSongID"), value(row, "album_audio_id"), value(row, "Audioid"), hash));
        Catalog.Track base = ChineseSources.track(clean(title), clean(artist), KUGOU, "kugou:" + hash,
                restricted, artwork, duration * 1000);
        return new Catalog.Track(base.title(), base.artist(), base.source(), base.audio(), base.type(),
                base.artwork(), base.duration(), details.toString());
    }

    private static void putHash(JSONObject hashes, String type, String candidate) throws JSONException {
        String hash = hash(candidate);
        if (!hash.isEmpty()) hashes.put(type, hash);
    }

    private static String hash(String value) {
        return value.matches("[a-fA-F0-9]{32}") ? value.toLowerCase(Locale.ROOT) : "";
    }

    static Catalog.Media resolve(Catalog.Track track, String id, Catalog.Quality quality) throws IOException, JSONException {
        if (hash(id).isEmpty()) throw new IOException("酷狗歌曲标识无效");
        if (quality == Catalog.Quality.SONOS_STANDARD) return null;
        JSONObject song = get(HOME + "app/i/getSongInfo.php?" + form("cmd", "playInfo", "hash", id), MOBILE_AGENT);
        int error = song.optInt("errcode");
        if (error == 1002) throw new IOException("酷狗音乐暂时无法取流");
        long duration = song.optLong("timeLength") * 1000;
        String url = value(song, "url");
        if (song.optInt("status") != 1 || error != 0 || url.isEmpty()
                || song.optBoolean("is_free_part") || song.optInt("is_free_part") != 0
                || duration <= 0 || track.duration() <= 0 || Math.abs(track.duration() - duration) > 3_000) {
            throw new Catalog.Restricted();
        }
        try { LxSources.address(url); }
        catch (IllegalArgumentException invalid) { throw new IOException("酷狗播放地址无效", invalid); }
        int rate = song.optInt("bitRate");
        if (rate >= 1_000) rate /= 1_000;
        return quality.check(new Catalog.Media(track, url, audioType(value(song, "extName")), rate));
    }

    private static JSONObject get(String address, String agent) throws IOException, JSONException {
        return request(address, HOME, null, null, agent);
    }

    private static JSONObject data(JSONObject response) throws IOException {
        if (response.optInt("status") != 1 || response.optInt("errcode") != 0 || response.optJSONObject("data") == null) {
            throw new IOException("酷狗目录暂时不可用");
        }
        return response.optJSONObject("data");
    }

    private static boolean more(JSONObject data, JSONArray rows, int page, int size) {
        return rows.length() >= size && (long) page * size < data.optLong("total", Long.MAX_VALUE);
    }

    private KugouCatalog() {}
}
