package com.tinghe.music;

import static com.tinghe.music.ChineseSources.*;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

final class Charts {
    record Chart(String platform, String title, String id) {}
    record Platform(String name, List<Chart> charts) {}
    record Entry(int rank, Catalog.Song song) {}
    record Listing(Chart chart, String artwork) {}

    private static final int MAX_ROWS = 50;


    static final List<Platform> PLATFORMS = Arrays.asList(
            new Platform(NETEASE, Arrays.asList(new Chart(NETEASE, "热歌榜", "3778678"),
                    new Chart(NETEASE, "飙升榜", "19723756"), new Chart(NETEASE, "新歌榜", "3779629"),
                    new Chart(NETEASE, "抖音排行榜", "2250011882"))),
            new Platform(QQ, Arrays.asList(new Chart(QQ, "热歌榜", "26"), new Chart(QQ, "飙升榜", "62"),
                    new Chart(QQ, "新歌榜", "27"))),
            new Platform(KUWO, Arrays.asList(new Chart(KUWO, "热歌榜", "16"), new Chart(KUWO, "飙升榜", "93"),
                    new Chart(KUWO, "抖音热歌榜", "158"))),
            new Platform(KUGOU, Arrays.asList(new Chart(KUGOU, "TOP500", "8888"), new Chart(KUGOU, "飙升榜", "6666"),
                    new Chart(KUGOU, "新歌榜", "74534"))));

    static Catalog.Page<Entry> page(Chart chart, int page) throws IOException, JSONException {
        int offset = (page - 1) * MAX_ROWS;
        return switch (chart.platform()) {
            case NETEASE -> netease(chart.id(), offset);
            case QQ -> qq(chart.id(), offset);
            case KUWO -> kuwo(chart.id(), offset);
            case KUGOU -> KugouCatalog.chart(chart.id(), page, MAX_ROWS);
            default -> throw new IOException("未知歌单");
        };
    }

    private static Catalog.Page<Entry> netease(String id, int offset) throws IOException, JSONException {
        JSONObject root = get("https://music.163.com/api/v6/playlist/detail?id=" + id + "&n=" + MAX_ROWS + "&s=0",
                "https://music.163.com/");
        if (root.optInt("code") != 200 || root.optJSONObject("playlist") == null) throw new IOException("榜单暂时不可用");
        JSONObject playlist = root.getJSONObject("playlist");
        JSONArray tracks = children(playlist, "tracks");
        JSONArray ids = children(playlist, "trackIds");
        JSONArray order = ids.length() > 0 ? ids : tracks;
        var songs = new HashMap<Long, Catalog.Track>();
        RemotePlaylists.collectNetEase(songs, tracks, children(root, "privileges"));
        int end = Math.min(order.length(), offset + MAX_ROWS);
        JSONArray missing = new JSONArray();
        for (int i = offset; i < end; i++) {
            JSONObject item = order.optJSONObject(i);
            long trackId = item == null ? 0 : item.optLong("id");
            if (trackId > 0 && !songs.containsKey(trackId)) missing.put(new JSONObject().put("id", trackId));
        }
        if (missing.length() > 0) RemotePlaylists.loadNetEaseBatch(songs, missing);
        List<Entry> entries = new ArrayList<>();
        for (int i = offset; i < end; i++) {
            JSONObject track = order.optJSONObject(i);
            add(entries, NETEASE, id, i + 1, track == null ? null : songs.get(track.optLong("id")));
        }
        return new Catalog.Page<>(entries, end < order.length());
    }

    private static Catalog.Page<Entry> qq(String id, int offset) throws IOException, JSONException {
        JSONObject root = get("https://c.y.qq.com/v8/fcg-bin/fcg_v8_toplist_cp.fcg?"
                + form("topid", id, "song_begin", Integer.toString(offset), "song_num", String.valueOf(MAX_ROWS),
                "format", "json", "tpl", "3", "page", "detail", "type", "top"), "https://y.qq.com/");
        if (root.optInt("code", -1) != 0) throw new IOException("榜单暂时不可用");
        JSONArray tracks = children(root, "songlist");
        List<Entry> entries = new ArrayList<>();
        for (int i = 0; i < tracks.length() && i < MAX_ROWS; i++) {
            JSONObject row = tracks.optJSONObject(i);
            add(entries, QQ, id, offset + i + 1, row == null ? null : qqTrack(object(row, "data")));
        }
        return new Catalog.Page<>(entries, more(tracks, root.optInt("total_song_num", Integer.MAX_VALUE), offset));
    }

    private static Catalog.Page<Entry> kuwo(String id, int offset) throws IOException, JSONException {
        JSONObject root = get("https://kbangserver.kuwo.cn/ksong.s?"
                + form("from", "pc", "fmt", "json", "pn", Integer.toString(offset / MAX_ROWS),
                "rn", String.valueOf(MAX_ROWS), "type", "bang",
                "data", "content", "id", id, "show_copyright_off", "1", "pcmp4", "1"), "https://www.kuwo.cn/rankList");
        if (!root.has("musiclist")) throw new IOException("榜单暂时不可用");
        JSONArray tracks = children(root, "musiclist");
        List<Entry> entries = new ArrayList<>();
        for (int i = 0; i < tracks.length() && i < MAX_ROWS; i++) {
            JSONObject row = tracks.optJSONObject(i);
            add(entries, KUWO, id, offset + i + 1, row == null ? null : kuwoTrack(row));
        }
        return new Catalog.Page<>(entries, more(tracks, root.optInt("num", Integer.MAX_VALUE), offset));
    }

    private static boolean more(JSONArray rows, int total, int offset) {
        return rows.length() >= MAX_ROWS && offset + MAX_ROWS < total;
    }
    static void add(List<Entry> entries, String platform, String chart, int rank, Catalog.Track track) {
        if (track == null || track.title().isEmpty()) {
            track = ChineseSources.track("曲目信息不可用", "", platform, "chart:" + chart + ":" + rank, true, "", 0);
        }
        entries.add(new Entry(rank, new Catalog.Song(Collections.singletonList(track))));
    }
}
