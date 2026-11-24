package com.tinghe.music;

import static com.tinghe.music.ChineseSources.*;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class DiscoveryCatalog {
    private static final int PAGE_SIZE = 24;
    private static final String NETEASE_HOME = "https://music.163.com/";
    private static final String QQ_GATEWAY = "https://u.y.qq.com/cgi-bin/musicu.fcg";
    private static final String QQ_HOME = "https://y.qq.com/";
    private static final String KUWO_HOME = "https://www.kuwo.cn/";

    static List<Charts.Listing> charts(String platform) throws IOException, JSONException {
        List<Charts.Listing> charts = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        switch (platform) {
            case NETEASE -> {
                JSONObject root = get(NETEASE_HOME + "api/toplist", NETEASE_HOME);
                addCharts(charts, ids, root.getJSONArray("list"), platform, "id", "name", "coverImgUrl");
            }
            case QQ -> {
                JSONObject query = qqQuery("topList", "musicToplist.ToplistInfoServer", "GetAll", new JSONObject());
                JSONObject root = get(QQ_GATEWAY + "?" + form("format", "json", "data", query.toString()), QQ_HOME);
                JSONArray groups = qqData(root, "topList").getJSONArray("group");
                for (int i = 0; i < groups.length(); i++) {
                    addCharts(charts, ids, children(groups.getJSONObject(i), "toplist"), platform,
                            "topId", "title", "frontPicUrl");
                }
            }
            case KUWO -> {
                JSONObject root = get("https://qukudata.kuwo.cn/q.k?"
                        + form("op", "query", "cont", "ninfo", "node", "2", "pn", "0", "rn", "80", "fmt", "json"),
                        KUWO_HOME);
                addCharts(charts, ids, root.getJSONArray("child"), platform, "sourceid", "name", "pic");
            }
            case KUGOU -> charts = KugouCatalog.charts();
            default -> throw new IOException("未知榜单平台");
        }
        if (charts.isEmpty()) throw new IOException("榜单目录暂时不可用");
        return charts;
    }

    static Catalog.Page<RemotePlaylists.Listing> recommendations(String platform, int page)
            throws IOException, JSONException {
        int offset = (page - 1) * PAGE_SIZE;
        return switch (platform) {
            case NETEASE -> {
                JSONObject root = get(NETEASE_HOME + "api/playlist/list?" + form("cat", "全部", "order", "hot",
                        "limit", String.valueOf(PAGE_SIZE), "offset", String.valueOf(offset), "total", "true"), NETEASE_HOME);
                yield playlistPage(root.getJSONArray("playlists"), platform, "id", "name", "coverImgUrl",
                        "trackCount", root.optBoolean("more"));
            }
            case QQ -> qqRecommendations(offset);
            case KUWO -> {
                JSONObject root = get("https://wapi.kuwo.cn/api/pc/classify/playlist/getRcmPlayList?"
                        + form("pn", String.valueOf(page - 1), "rn", String.valueOf(PAGE_SIZE), "order", "hot"), KUWO_HOME);
                JSONObject data = root.getJSONObject("data");
                yield playlistPage(data.getJSONArray("data"), platform, "id", "name", "img", "songnum",
                        offset + PAGE_SIZE < data.optInt("total"));
            }
            case KUGOU -> {
                String home = "https://m.kugou.com/";
                JSONObject root = get(home + "plist/index/?" + form("page", String.valueOf(page), "json", "true"), home);
                JSONObject list = root.getJSONObject("plist").getJSONObject("list");
                JSONArray rows = list.getJSONArray("info");
                yield playlistPage(rows, platform, "specialid", "specialname", "imgurl", "songcount",
                        page * root.optInt("pagesize", 30) < list.optInt("total"));
            }
            default -> throw new IOException("未知歌单平台");
        };
    }

    private static Catalog.Page<RemotePlaylists.Listing> qqRecommendations(int offset)
            throws IOException, JSONException {
        JSONObject reply = get("https://c.y.qq.com/splcloud/fcgi-bin/fcg_get_diss_by_tag.fcg?"
                + form("categoryId", "10000000", "sortId", "5", "sin", String.valueOf(offset),
                "ein", String.valueOf(offset + PAGE_SIZE - 1), "format", "json", "picmid", "1",
                "inCharset", "utf8", "outCharset", "utf-8"), QQ_HOME);
        JSONObject data = reply.getJSONObject("data");
        return playlistPage(data.getJSONArray("list"), QQ, "dissid", "dissname", "imgurl",
                "song_count", offset + PAGE_SIZE < data.optInt("sum"));
    }

    private static JSONObject qqQuery(String key, String module, String method, JSONObject params) throws JSONException {
        return new JSONObject().put("comm", new JSONObject().put("ct", 24).put("cv", 4747474).put("uin", 0))
                .put(key, new JSONObject().put("module", module).put("method", method).put("param", params));
    }

    private static JSONObject qqData(JSONObject root, String key) throws IOException, JSONException {
        JSONObject reply = root.getJSONObject(key);
        if (reply.optInt("code", -1) != 0) throw new IOException("QQ 音乐目录暂时不可用");
        return reply.getJSONObject("data");
    }

    private static void addCharts(List<Charts.Listing> charts, Set<String> ids, JSONArray rows, String platform,
                                  String idKey, String titleKey, String coverKey) {
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            // QQ's editorial sections have no track list in the chart endpoint.
            if (row != null && QQ.equals(platform) && row.optInt("recType") == 10010) continue;
            String id = value(row, idKey);
            String title = clean(value(row, titleKey)).trim();
            if (!id.matches("\\d+") || title.isEmpty() || !ids.add(id)) continue;
            String cover = artworkUrl(value(row, coverKey).replace("{size}", "240"));
            charts.add(new Charts.Listing(new Charts.Chart(platform, title, id), cover));
        }
    }

    private static Catalog.Page<RemotePlaylists.Listing> playlistPage(JSONArray rows, String platform,
            String id, String title, String cover, String count, boolean more) {
        return new Catalog.Page<>(RemotePlaylists.listings(rows, platform, id, title, cover, count), more && rows.length() > 0);
    }

    private DiscoveryCatalog() {}
}
