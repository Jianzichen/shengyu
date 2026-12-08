package com.tinghe.music;

import android.net.Uri;
import android.text.Html;

import com.tinghe.music.Catalog.Quality;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

final class ChineseSources {
    static final String NETEASE = "网易云音乐";
    static final String QQ = "QQ 音乐";
    static final String KUWO = "酷我音乐";
    static final String KUGOU = "酷狗音乐";
    static final String KUWO_BLOCKED_DETAILS = "{\"playbackBlocked\":true}";
    static final List<String> PLATFORMS = Collections.unmodifiableList(Arrays.asList(NETEASE, QQ, KUWO, KUGOU));
    private static final String MP3 = "audio/mpeg";
    private static final String NETEASE_BASE = "https://music.163.com";
    private static final String QQ_HOME = "https://y.qq.com/";
    private static final String KUWO_HOME = "https://www.kuwo.cn/";
    private static final String KUWO_STREAM = "https://mobi.kuwo.cn/mobi.s?";
    // The client identity pair is used by myMusic's native Kuwo provider.
    private static final String KUWO_STREAM_CLIENT = "kwplayercar_ar_6.0.0.9_B_jiakong_vh.apk";
    private static final int LIMIT = 30;
    private static final String JSON = "application/json";
    private static final String FORM = "application/x-www-form-urlencoded";

    static Catalog.Page<Catalog.Track> search(String platform, String query, int page) throws IOException, JSONException {
        return switch (platform) {
            case NETEASE -> netease(query, page);
            case QQ -> qq(query, page);
            case KUWO -> kuwo(query, page);
            case KUGOU -> KugouCatalog.search(query, page, LIMIT);
            default -> throw new IOException("未知的搜索平台");
        };
    }

    static List<String> suggest(String query) {
        if (query == null || query.trim().isEmpty()) return Collections.emptyList();
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        try {
            String url = NETEASE_BASE + "/api/search/suggest/web?" + form("s", query.trim(), "limit", "8");
            JSONObject root = get(url, NETEASE_BASE + "/");
            JSONObject res = root.optJSONObject("result");
            if (res != null) {
                JSONArray artists = res.optJSONArray("artists");
                if (artists != null) {
                    for (int i = 0; i < artists.length() && out.size() < 8; i++) {
                        String n = clean(value(artists.optJSONObject(i), "name")).trim();
                        if (!n.isEmpty()) out.add(n);
                    }
                }
                JSONArray songs = res.optJSONArray("songs");
                if (songs != null) {
                    for (int i = 0; i < songs.length() && out.size() < 8; i++) {
                        JSONObject s = songs.optJSONObject(i);
                        if (s == null) continue;
                        String n = clean(value(s, "name")).trim();
                        String a = names(s.optJSONArray("artists"));
                        if (!n.isEmpty()) out.add(a.isEmpty() ? n : n + " " + a);
                    }
                }
                JSONArray playlists = res.optJSONArray("playlists");
                if (playlists != null) {
                    for (int i = 0; i < playlists.length() && out.size() < 8; i++) {
                        String n = clean(value(playlists.optJSONObject(i), "name")).trim();
                        if (!n.isEmpty()) out.add(n);
                    }
                }
            }
        } catch (Exception ignored) {}
        return new ArrayList<>(out);
    }

    private static Catalog.Page<Catalog.Track> netease(String query, int page) throws IOException, JSONException {
        String parameters = form("s", query, "type", "1", "limit", String.valueOf(LIMIT),
                "offset", Integer.toString((page - 1) * LIMIT));
        JSONObject root = null;
        try {
            JSONObject cloud = request(NETEASE_BASE + "/api/cloudsearch/pc?" + parameters,
                    NETEASE_BASE + "/", parameters, FORM);
            if (cloud.optInt("code") == 200 && children(cloud.optJSONObject("result"), "songs").length() > 0) {
                root = cloud;
            }
        } catch (Exception ignored) {}
        if (root == null) {
            root = request(NETEASE_BASE + "/api/search/get/web?" + parameters,
                    NETEASE_BASE + "/", parameters, FORM);
        }
        if (root.optInt("code") != 200) throw new IOException("网易云音乐搜索请求失败");
        JSONArray rows = children(root.optJSONObject("result"), "songs");
        List<Catalog.Track> results = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            Catalog.Track track = neteaseTrack(row, row);
            if (track != null) results.add(track);
        }
        return new Catalog.Page<>(results, rows.length() >= LIMIT);
    }

    static Catalog.Track neteaseTrack(JSONObject row, JSONObject permission) {
        String title = value(row, "name");
        long id = row.optLong("id");
        if (title.isEmpty() || id <= 0) return null;
        JSONObject access = permission == null ? row : permission;
        int fee = access.optInt("fee", row.optInt("fee"));
        boolean restricted = fee == 1 || fee == 4 || row.optInt("status") < 0
                || access.optInt("st") < 0 || access.has("pl") && access.optInt("pl") == 0;
        JSONArray performers = row.has("ar") ? row.optJSONArray("ar") : row.optJSONArray("artists");
        return track(title, names(performers), NETEASE, "netease:" + id, restricted,
                value(row.optJSONObject(row.has("al") ? "al" : "album"), "picUrl"),
                row.optLong("dt", row.optLong("duration")));
    }

    private static Catalog.Page<Catalog.Track> qq(String query, int page) throws IOException, JSONException {
        JSONObject root = get("https://c.y.qq.com/soso/fcgi-bin/search_for_qq_cp?"
                + form("w", query, "format", "json", "p", Integer.toString(page), "n", String.valueOf(LIMIT)), "https://m.y.qq.com/");
        if (!root.has("code") || root.optInt("code") != 0) throw new IOException("QQ 音乐搜索请求失败");
        JSONArray rows = children(object(object(root, "data"), "song"), "list");
        List<Catalog.Track> results = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            Catalog.Track track = qqTrack(rows.getJSONObject(i));
            if (track != null) results.add(track);
        }
        return new Catalog.Page<>(results, rows.length() >= LIMIT);
    }

    static Catalog.Track qqTrack(JSONObject row) {
        String id = first(value(row, "songmid"), value(row, "mid"));
        String title = first(value(row, "songname"), value(row, "name"), value(row, "title"));
        if (title.isEmpty() || !id.matches("[A-Za-z0-9]+")) return null;
        JSONObject albumObj = object(row, "album");
        String albumMid = first(value(row, "albummid"), value(albumObj, "mid"));
        String albumName = first(value(row, "albumname"), value(albumObj, "name"));
        String albumId = first(value(row, "albumid"), value(albumObj, "id"));
        String art = qqAlbumArtwork(albumMid);
        JSONObject payObj = object(row, "pay");
        boolean restricted = payObj.optInt("payplay") == 1 || payObj.optInt("pay_play") == 1;
        Catalog.Track track = track(title, names(row.optJSONArray("singer")), QQ, "qq:" + id,
                restricted, art, row.optLong("interval") * 1000);
        String media = first(value(object(row, "file"), "media_mid"), value(row, "strMediaMid"));
        if (media.isEmpty()) return track;
        try {
            JSONObject details = new JSONObject().put("strMediaMid", media).put("media_mid", media)
                    .put("albumName", albumName).put("album_mid", albumMid)
                    .put("albumId", albumId);
            return new Catalog.Track(track.title(), track.artist(), track.source(), track.audio(), track.type(),
                    track.artwork(), track.duration(), details.toString());
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static Catalog.Page<Catalog.Track> kuwo(String query, int page) throws IOException, JSONException {
        JSONObject root = get("https://www.kuwo.cn/search/searchMusicBykeyWord?"
                + form("vipver", "1", "client", "kt", "ft", "music", "cluster", "0", "strategy", "2012",
                "encoding", "utf8", "rformat", "json", "mobi", "1", "issubtitle", "1", "show_copyright_off", "1",
                "rn", String.valueOf(LIMIT), "pn", Integer.toString(page - 1), "all", query), KUWO_HOME);
        if (!root.has("abslist") && !root.has("TOTAL")) throw new IOException("酷我音乐搜索请求失败");
        JSONArray rows = children(root, "abslist");
        List<Catalog.Track> results = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            Catalog.Track track = kuwoTrack(rows.getJSONObject(i));
            if (track != null) results.add(track);
        }
        return new Catalog.Page<>(results, rows.length() >= LIMIT);
    }

    static Catalog.Track kuwoTrack(JSONObject row) {
        String id = first(value(row, "MUSICRID"), value(row, "id"), value(row, "musicrid")).replaceFirst("^MUSIC_", "");
        String title = clean(first(value(row, "SONGNAME"), value(row, "name"), value(row, "song_name"), value(row, "FSONGNAME")));
        if (title.isEmpty() || !id.matches("\\d+")) return null;
        JSONObject pay = object(row, "payInfo");
        boolean blocked = row.optInt("ONLINE", row.optInt("online", 1)) == 0
                || pay.optInt("cannotOnlinePlay") != 0;
        boolean restricted = blocked || pay.optInt("listen_fragment") > 0;
        long seconds = row.optLong("DURATION", row.optLong("song_duration", row.optLong("duration")));
        Catalog.Track entry = track(title, clean(first(value(row, "ARTIST"), value(row, "artist"), value(row, "artist_name"), value(row, "FARTIST"))), KUWO, "kuwo:" + id,
                restricted, first(value(row, "albumpic"), value(row, "web_albumpic"),
                        value(row, "hts_MVPIC"), value(row, "pic")), seconds * 1000);
        if (!blocked) return entry;
        return new Catalog.Track(entry.title(), entry.artist(), entry.source(), entry.audio(), entry.type(),
                entry.artwork(), entry.duration(), KUWO_BLOCKED_DETAILS);
    }

    static String detailArtwork(String audio) throws IOException, JSONException {
        String[] ref = audio.split(":", 2);
        if (ref.length < 2 || !ref[1].matches("[A-Za-z0-9]+")) return "";
        String id = ref[1];
        return switch (ref[0]) {
            case "netease" -> {
                JSONObject detail = get(NETEASE_BASE + "/api/song/detail?" + form("id", id, "ids", "[" + id + "]"),
                        NETEASE_BASE + "/");
                JSONObject song = children(detail, "songs").optJSONObject(0);
                yield song == null ? "" : artworkUrl(value(object(song, "album"), "picUrl"));
            }
            case "qq" -> {
                JSONObject song = qqDetails(id);
                yield song == null ? "" : qqAlbumArtwork(value(object(song, "album"), "mid"));
            }
            case "kuwo" -> kuwoDetailArtwork(id);
            default -> "";
        };
    }

    private static String kuwoDetailArtwork(String id) throws IOException, JSONException {
        String home = "https://www.kuwo.cn/";
        try {
            JSONObject root = get("https://wapi.kuwo.cn/api/www/music/musicInfo?" + form("mid", id), home);
            String cover = kuwoCover(object(root, "data"));
            if (!cover.isEmpty()) return cover;
        } catch (IOException | JSONException unavailable) {
            if (Thread.currentThread().isInterrupted()) return "";
        }
        if (Thread.currentThread().isInterrupted()) return "";
        JSONObject detail = get("https://m.kuwo.cn/newh5/singles/songinfoandlrc?"
                + form("musicId", id, "httpsStatus", "1"), home);
        JSONObject data = object(detail, "data");
        return kuwoCover(object(data, data.has("songinfo") ? "songinfo" : "songInfo"));
    }

    private static String kuwoCover(JSONObject song) {
        return artworkUrl(first(value(song, "albumPic"), value(song, "albumpic"),
                value(song, "web_albumpic"), value(song, "pic")));
    }

    private static String qqAlbumArtwork(String album) {
        return album.matches("[A-Za-z0-9]+")
                ? "https://y.gtimg.cn/music/photo_new/T002R300x300M000" + album + ".jpg" : "";
    }

    private static JSONObject qqDetails(String id) throws IOException, JSONException {
        JSONObject detail = get("https://c.y.qq.com/v8/fcg-bin/fcg_play_single_song.fcg?"
                + form("songmid", id, "format", "json"), QQ_HOME);
        return children(detail, "data").optJSONObject(0);
    }

    static JSONObject songDetails(String ref) {
        JSONObject details = new JSONObject();
        if (!ref.startsWith("qq:") || !ref.substring(3).matches("[A-Za-z0-9]+")) return details;
        try {
            JSONObject song = qqDetails(ref.substring(3));
            if (song != null) {
                JSONObject album = object(song, "album");
                String media = first(value(object(song, "file"), "media_mid"), ref.substring(3));
                details.put("albumName", value(album, "name")).put("album_mid", value(album, "mid"))
                        .put("albumId", value(album, "id")).put("strMediaMid", media).put("media_mid", media);
            }
        } catch (IOException | JSONException unavailable) {
            // Most scripts can resolve a QQ track from its song ID alone.
        }
        return details;
    }



    static Catalog.Media resolve(Catalog.Track track, Quality quality) throws IOException, JSONException {
        String ref = track.providerReference();
        int separator = ref.indexOf(':');
        if (separator < 1) throw new IOException("无效的音源");
        String id = ref.substring(separator + 1);
        return switch (ref.substring(0, separator)) {
            case "netease" -> neteaseAudio(track, id, quality);
            case "qq" -> qqAudio(track, id, quality);
            case "kuwo" -> kuwoAudio(track, id, quality);
            case "kugou" -> KugouCatalog.resolve(track, id, quality);
            default -> throw new IOException("未知的音源");
        };
    }

    private static Catalog.Media neteaseAudio(Catalog.Track track, String id, Quality quality) throws IOException, JSONException {
        Catalog.Media best = null;
        IOException failure = null;
        if (quality.wantsFlac()) {
            String[] levels = quality.wantsHighFlac() ? new String[] {"hires", "lossless"} : new String[] {"lossless"};
            for (String level : levels) {
                try {
                    String form = form("ids", "[" + id + "]", "level", level, "encodeType", "flac");
                    JSONObject root = request(NETEASE_BASE + "/api/song/enhance/player/url/v1", NETEASE_BASE + "/", form, FORM);
                    Catalog.Media candidate = quality.check(neteaseMedia(track, root));
                    if (candidate == null) continue;
                    best = higher(best, candidate);
                    if (best.lossless()) return best;
                } catch (IOException | JSONException unsupported) {
                    failure = new IOException("网易云音乐无损取流暂时失败", unsupported);
                }
            }
        }
        String[] rates = switch (quality) {
            case SONOS_STANDARD -> new String[] {"999000"};
            case COMPATIBLE -> new String[] {"320000", "128000"};
            default -> new String[] {"999000", "320000", "128000"};
        };
        for (String rate : rates) {
            if (!rate.equals("999000") && best != null && best.rate() >= 320) break;
            String form = form("ids", "[" + id + "]", "br", rate);
            try {
                JSONObject root = request(NETEASE_BASE + "/api/song/enhance/player/url", NETEASE_BASE + "/", form, FORM);
                if (root.optInt("code") != 200) throw new IOException("网易云音乐取流暂时失败");
                Catalog.Media candidate = quality.check(neteaseMedia(track, root));
                if (candidate == null) continue;
                best = higher(best, candidate);
                if (best.lossless() || rate.equals("320000")) break;
            } catch (IOException | JSONException unavailable) {
                failure = new IOException("网易云音乐取流暂时失败", unavailable);
            }
        }
        if (best != null) return best;
        if (failure != null) throw failure;
        throw new Catalog.Restricted();
    }

    private static Catalog.Media neteaseMedia(Catalog.Track track, JSONObject root) {
        JSONObject data = children(root, "data").optJSONObject(0);
        String url = value(data, "url");
        if (data == null || data.optInt("code") != 200 || !data.isNull("freeTrialInfo") || !http(url)) return null;
        return media(track, url, audioType(first(value(data, "type"), extension(url))), data.optInt("br") / 1000);
    }

    private static Catalog.Media qqAudio(Catalog.Track track, String mid, Quality quality) throws IOException, JSONException {
        Catalog.Media best = null;
        IOException failure = null;
        try {
            best = qqAudio(track, mid, mid, quality);
            if (best.lossless() || !quality.wantsFlac()) return best;
        } catch (IOException unavailable) {
            failure = unavailable;
        }
        String mediaMid = songDetails("qq:" + mid).optString("strMediaMid");
        if (!mid.equals(mediaMid) && mediaMid.matches("[A-Za-z0-9]+")) {
            try {
                best = higher(best, qqAudio(track, mid, mediaMid, quality));
            } catch (IOException unavailable) {
                failure = unavailable;
            }
        }
        if (best != null) return best;
        if (failure != null) throw failure;
        throw new Catalog.Restricted();
    }

    private static Catalog.Media qqAudio(Catalog.Track track, String mid, String mediaMid, Quality quality)
            throws IOException, JSONException {
        String[] prefixes = switch (quality) {
            case BEST -> new String[] {"AI00", "F000", "O801", "M800", "M500"};
            case SONOS -> new String[] {"AI00", "F000", "M800", "M500"};
            case SONOS_STANDARD -> new String[] {"F000"};
            case COMPATIBLE -> new String[] {"M800", "M500"};
            case STANDARD -> new String[] {"M500", "M800"};
        };
        JSONArray mids = new JSONArray();
        JSONArray kinds = new JSONArray();
        JSONArray files = new JSONArray();
        for (String prefix : prefixes) {
            String ext = switch (prefix) {
                case "AI00", "F000" -> "flac";
                case "O801" -> "ogg";
                default -> "mp3";
            };
            mids.put(mid);
            kinds.put(0);
            files.put(prefix + mediaMid + "." + ext);
        }
        JSONObject params = new JSONObject()
                .put("guid", String.valueOf(1_000_000_000L + new Random().nextInt(1_000_000_000)))
                .put("songmid", mids).put("songtype", kinds)
                .put("uin", "0").put("loginflag", 0).put("platform", "20")
                .put("filename", files);
        JSONObject payload = new JSONObject()
                .put("comm", new JSONObject().put("ct", 24).put("format", "json").put("platform", "yqq.json").put("uin", 0))
                .put("req_1", new JSONObject().put("module", "music.vkey.GetVkey").put("method", "UrlGetVkey").put("param", params));
        JSONObject root = request("https://u.y.qq.com/cgi-bin/musicu.fcg", QQ_HOME, payload.toString(), JSON);
        JSONObject reply = object(root, "req_1");
        JSONArray rows = children(object(reply, "data"), "midurlinfo");
        if (reply.optInt("code", -1) != 0 && reply.optInt("code") != 1000) throw new IOException("QQ 音乐取流暂时失败");
        IOException failure = null;
        for (int tier = 0; tier < files.length(); tier++) {
            for (int row = 0; row < rows.length(); row++) {
                JSONObject file = rows.optJSONObject(row);
                String name = value(file, "filename");
                String path = value(file, "purl");
                if (!name.equals(files.optString(tier)) || path.isEmpty()) continue;
                int rate = switch (prefixes[tier]) {
                    case "O801" -> 640;
                    case "M800" -> 320;
                    case "M500" -> 128;
                    default -> 0;
                };
                try {
                    return quality.check(media(track, "https://ws.stream.qqmusic.qq.com/" + path, audioType(extension(name)), rate));
                } catch (IOException unavailable) {
                    failure = unavailable;
                }
            }
        }
        if (failure != null) throw failure;
        throw new Catalog.Restricted();
    }

    // Adapted from mytv-android/myMusic's native KuwoProvider.kt (AGPL-3.0).
    // Tinghe 0.6.0 (2026-11-24) ports the request and quality selection to Java
    // and integrates Tinghe's media validation and Sonos quality policy.
    private static Catalog.Media kuwoAudio(Catalog.Track track, String rid, Quality quality) throws IOException, JSONException {
        Catalog.Media best = null;
        IOException failure = null;
        String[] qualities = switch (quality) {
            case SONOS_STANDARD -> new String[] {"flac"};
            case COMPATIBLE -> new String[] {"320kmp3", "128kmp3"};
            default -> new String[] {"2000kflac", "flac", "320kmp3", "128kmp3"};
        };
        String user = "C_APK_guanwang_" + (System.currentTimeMillis() * 1_000_000L
                + ThreadLocalRandom.current().nextLong(1_000_000L));
        for (String tier : qualities) {
            if (!tier.endsWith("flac") && best != null && best.rate() >= 320) break;
            Catalog.Media candidate = null;
            try {
                candidate = kuwoCandidate(track, quality, kuwoStreamAddress(rid, tier, user));
            } catch (IOException | JSONException unavailable) {
                failure = new IOException("酷我音乐取流暂时失败", unavailable);
            }
            if (candidate == null && !track.restricted()) {
                try {
                    candidate = kuwoCandidate(track, quality, kuwoStreamAddress(rid, tier, ""));
                } catch (IOException | JSONException unavailable) {
                    failure = new IOException("酷我音乐取流暂时失败", unavailable);
                }
            }
            if (candidate == null) continue;
            best = higher(best, candidate);
            if (best.lossless()) break;
        }
        if (best != null) return best;
        if (failure != null) throw failure;
        throw new Catalog.Restricted();
    }

    static String kuwoStreamAddress(String rid, String tier, String user) {
        String query = form("f", "web", "from", "PC", "type", "convert_url_with_sign", "br", tier, "rid", rid);
        if (!user.isEmpty()) query += "&" + form("source", KUWO_STREAM_CLIENT, "user", user);
        return KUWO_STREAM + query;
    }

    private static Catalog.Media kuwoCandidate(Catalog.Track track, Quality quality, String request)
            throws IOException, JSONException {
        JSONObject root = get(request, KUWO_HOME);
        JSONObject data = object(root, "data");
        String uri = value(data, "url");
        if (root.optInt("code") != 200 || data.optBoolean("isTrial") || data.optInt("trial") > 0 || !http(uri)) return null;
        String format = first(value(data, "format"), extension(uri)).toLowerCase(java.util.Locale.ROOT);
        if (format.equals("mgg") || format.equals("mflac")) return null;
        try {
            Catalog.Media candidate = quality.check(media(track, uri, audioType(format), data.optInt("bitrate")));
            if (candidate.flac() != null && candidate.flac().totalSamples() > 0) {
                MediaProbe.verify(candidate, track.duration());
            } else {
                MediaProbe.verifyDuration(track.duration(), data.optLong("duration") * 1_000);
            }
            return candidate;
        } catch (Catalog.Restricted rejected) {
            return null;
        }
    }



    static Catalog.Track track(String title, String artist, String source, String id, boolean restricted,
                                       String artwork, long duration) {
        return new Catalog.Track(title, artist, source, restricted ? "restricted:" + id : id, MP3, artworkUrl(artwork), duration);
    }

    static String artworkUrl(String url) {
        String clean = url.trim().replaceFirst("(?i)^(?:https?:)?//(img[1-4])\\.kwcdn\\.kuwo\\.cn(?=/)",
                "https://$1.kuwo.cn");
        if (clean.startsWith("http://")) return "https://" + clean.substring(7);
        if (clean.startsWith("//")) return "https:" + clean;
        return clean.startsWith("https://") ? clean : "";
    }

    private static Catalog.Media media(Catalog.Track track, String address, String mimeType, int rate) {
        return new Catalog.Media(track, address, mimeType, Math.max(0, rate));
    }

    private static Catalog.Media higher(Catalog.Media current, Catalog.Media offered) {
        return current == null || offered.priority() > current.priority() ? offered : current;
    }

    private static String extension(String address) {
        String path = address.split("[?#]", 2)[0];
        int dot = path.lastIndexOf('.');
        return dot > path.lastIndexOf('/') ? path.substring(dot + 1) : "";
    }

    private static boolean http(String address) {
        if (!address.startsWith("https://") && !address.startsWith("http://")) return false;
        try {
            URI uri = URI.create(address);
            return uri.getHost() != null && uri.getUserInfo() == null;
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    static String audioType(String extension) {
        return switch (extension.toLowerCase(java.util.Locale.ROOT)) {
            case "m4a", "mp4" -> "audio/mp4";
            case "aac" -> "audio/aac";
            case "flac" -> "audio/flac";
            case "alac" -> "audio/alac";
            case "wav" -> "audio/wav";
            case "ogg" -> "audio/ogg";
            default -> MP3;
        };
    }

    static JSONObject get(String address, String referer) throws IOException, JSONException {
        return request(address, referer, null, null);
    }

    static JSONObject request(String address, String referer, String body, String contentType) throws IOException, JSONException {
        return request(address, referer, body, contentType, null);
    }

    static JSONObject request(String address, String referer, String body, String contentType, String userAgent)
            throws IOException, JSONException {
        HttpURLConnection connection = Catalog.connect(address);
        connection.setRequestProperty("Accept", JSON);
        if (referer != null) connection.setRequestProperty("Referer", referer);
        if (userAgent != null) connection.setRequestProperty("User-Agent", userAgent);


        try {
            if (body != null) {
                byte[] raw = body.getBytes(StandardCharsets.UTF_8);
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", contentType + "; charset=utf-8");
                connection.setFixedLengthStreamingMode(raw.length);
                try (var output = connection.getOutputStream()) { output.write(raw); }
            }
            try (InputStream input = connection.getInputStream()) {
                return new JSONObject(Catalog.read(input, 2_000_000));
            }
        } finally {
            connection.disconnect();
        }
    }

    static String form(String... pairs) {
        StringBuilder query = new StringBuilder();
        for (int i = 0; i < pairs.length; i += 2) {
            if (query.length() > 0) query.append('&');
            query.append(pairs[i]).append('=').append(Uri.encode(pairs[i + 1]));
        }
        return query.toString();
    }

    static JSONObject object(JSONObject root, String key) {
        JSONObject child = root.optJSONObject(key);
        return child == null ? new JSONObject() : child;
    }

    static JSONArray children(JSONObject root, String key) {
        JSONArray rows = root == null ? null : root.optJSONArray(key);
        return rows == null ? new JSONArray() : rows;
    }

    static String value(JSONObject object, String key) {
        return object == null || object.isNull(key) ? "" : object.optString(key).trim();
    }

    private static String names(JSONArray artists) {
        if (artists == null) return "";
        List<String> names = new ArrayList<>();
        for (int i = 0; i < artists.length(); i++) {
            String name = value(artists.optJSONObject(i), "name");
            if (!name.isEmpty()) names.add(name);
        }
        return String.join(" / ", names);
    }

    static String clean(String value) {
        return Html.fromHtml(value, Html.FROM_HTML_MODE_LEGACY).toString().replace('\u00a0', ' ').trim();
    }

    static String first(String... variants) {
        for (String value : variants) if (!value.isEmpty()) return value;
        return "";
    }
}
