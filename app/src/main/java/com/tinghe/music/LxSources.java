package com.tinghe.music;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

final class LxSources {
    private static final String PREFIX = "lx:";
    private static final String LOCAL_URL_PREFIX = "https://local.shengyu.invalid/";
    private static final int MAX_SCRIPT = 1024 * 1024;
    private static final String[] PLATFORM_KEYS = {"wy", "tx", "kw", "kg"};
    private static final int CATALOG_VERSION = 2;
    private static final Object STORE_LOCK = new Object();

    record Source(String id, String name, String url, JSONObject platforms) {
        JSONArray qualities(String platform) { return ChineseSources.children(platforms, platform); }
    }

    private final Context context;
    private final SharedPreferences stored;
    private String cachedEntries;
    private List<Source> cachedSources;

    LxSources(Context context) {
        this.context = context.getApplicationContext();
        stored = context.getSharedPreferences("lx_sources", Context.MODE_PRIVATE);
    }

    synchronized List<Source> all() {
        String value = configuration();
        if (value.equals(cachedEntries)) return cachedSources;
        List<Source> result = new ArrayList<>();
        JSONArray entries = readEntries(value);
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null || entry.optJSONObject("platforms") == null) continue;
            result.add(new Source(entry.optString("id"), entry.optString("name"),
                    entry.optString("url"), entry.optJSONObject("platforms")));
        }
        cachedEntries = value;
        cachedSources = java.util.Collections.unmodifiableList(result);
        return cachedSources;
    }

    String configuration() { return stored.getString("entries", "[]"); }

    Source find(String id) {
        for (Source source : all()) if (source.id().equals(id)) return source;
        return null;
    }

    Source install(String name, String input) throws IOException, JSONException {
        String url = importAddress(input).toString();
        synchronized (STORE_LOCK) { checkNewSource(name, url); }
        String script = downloadScript(url);
        JSONObject supported = capabilities(script, url);
        if (supported.length() == 0) throw new IOException("脚本需支持网易云音乐、QQ 音乐、酷我音乐或酷狗音乐");
        synchronized (STORE_LOCK) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("已取消添加音源");
            checkNewSource(name, url);
            Source source = new Source(UUID.randomUUID().toString(), name, url, supported);
            String file = scriptFile(source.id());
            try (var out = context.openFileOutput(file, Context.MODE_PRIVATE)) {
                out.write(script.getBytes(StandardCharsets.UTF_8));
            }
            if (Thread.currentThread().isInterrupted()) {
                context.deleteFile(file);
                throw new IOException("已取消添加音源");
            }
            JSONArray entries = readEntries().put(new JSONObject()
                    .put("id", source.id()).put("name", name).put("url", url).put("platforms", supported)
                    .put("catalogVersion", CATALOG_VERSION));
            if (!stored.edit().putString("entries", entries.toString()).commit()) {
                context.deleteFile(file);
                throw new IOException("无法保存音源");
            }
            return source;
        }
    }

    static boolean isLocal(Source source) {
        return source != null && source.url().startsWith(LOCAL_URL_PREFIX);
    }

    Source installLocal(String name, String rawScript) throws IOException, JSONException {
        if (rawScript == null) throw new IOException("脚本文件为空");
        String script = !rawScript.isEmpty() && rawScript.charAt(0) == '\ufeff' ? rawScript.substring(1) : rawScript;
        String trimmed = script.trim();
        if (trimmed.isEmpty() || trimmed.startsWith("<")) throw new IOException("所选文件不是有效的洛雪脚本");
        if (script.length() > MAX_SCRIPT) throw new IOException("脚本文件过大（上限 1 MB）");
        String id = UUID.randomUUID().toString();
        String url = LOCAL_URL_PREFIX + id + ".js";
        synchronized (STORE_LOCK) { checkNewSource(name, url); }
        JSONObject supported = capabilities(script, url);
        if (supported.length() == 0) throw new IOException("脚本需支持网易云音乐、QQ 音乐、酷我音乐或酷狗音乐");
        synchronized (STORE_LOCK) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("已取消添加音源");
            checkNewSource(name, url);
            Source source = new Source(id, name, url, supported);
            String file = scriptFile(source.id());
            try (var out = context.openFileOutput(file, Context.MODE_PRIVATE)) {
                out.write(script.getBytes(StandardCharsets.UTF_8));
            }
            JSONArray entries = readEntries().put(new JSONObject()
                    .put("id", source.id()).put("name", name).put("url", url).put("platforms", supported)
                    .put("catalogVersion", CATALOG_VERSION));
            if (!stored.edit().putString("entries", entries.toString()).commit()) {
                context.deleteFile(file);
                throw new IOException("无法保存音源");
            }
            return source;
        }
    }

    Source updateRemote(Source source) throws IOException, JSONException {
        if (source == null || isLocal(source)) throw new IOException("本地导入的脚本无法在线更新");
        String script = downloadScript(source.url());
        JSONObject supported = capabilities(script, source.url());
        if (supported.length() == 0) throw new IOException("更新后的脚本未声明可用音乐平台");
        synchronized (STORE_LOCK) {
            String file = scriptFile(source.id());
            try (var out = context.openFileOutput(file, Context.MODE_PRIVATE)) {
                out.write(script.getBytes(StandardCharsets.UTF_8));
            }
            JSONArray entries = readEntries();
            for (int i = 0; i < entries.length(); i++) {
                JSONObject entry = entries.optJSONObject(i);
                if (entry != null && source.id().equals(entry.optString("id"))) {
                    entry.put("platforms", supported).put("catalogVersion", CATALOG_VERSION);
                    stored.edit().putString("entries", entries.toString()).commit();
                    return new Source(source.id(), source.name(), source.url(), supported);
                }
            }
        }
        throw new IOException("未找到该音源记录");
    }

    String diagnose(Source source) {
        if (source == null) return "音源无效";
        StringBuilder report = new StringBuilder();
        try {
            long t0 = System.nanoTime();
            String script = readScript(source.id());
            JSONObject caps = capabilities(script, source.url());
            long initMs = (System.nanoTime() - t0) / 1_000_000L;
            List<String> names = new ArrayList<>();
            for (int i = 0; i < PLATFORM_KEYS.length; i++) {
                if (caps.has(PLATFORM_KEYS[i])) names.add(ChineseSources.PLATFORMS.get(i));
            }
            report.append("脚本初始化：正常（").append(initMs).append(" ms）\n");
            report.append("支持平台：").append(names.isEmpty() ? "无" : String.join(" / ", names));
            List<Catalog.Track> probes = new ArrayList<>();
            if (caps.has("wy")) {
                probes.add(new Catalog.Track("晴天", "周杰伦", ChineseSources.NETEASE, "netease:186016", "audio/mpeg", "", 269_000));
            }
            if (caps.has("tx")) {
                probes.add(new Catalog.Track("晴天", "周杰伦", ChineseSources.QQ, "qq:0039MnYb0qxYhV", "audio/mpeg", "", 269_000));
            }
            if (caps.has("kw")) {
                probes.add(new Catalog.Track("晴天", "周杰伦", ChineseSources.KUWO, "kuwo:228908", "audio/mpeg", "", 269_000));
            }
            if (caps.has("kg")) {
                probes.add(new Catalog.Track("晴天", "周杰伦", ChineseSources.KUGOU, "kugou:CB7EE97F4CC11C4EA7A1FA4B516A5D97", "audio/mpeg", "", 269_000));
            }
            for (Catalog.Track probe : probes) {
                report.append('\n');
                long t1 = System.nanoTime();
                try {
                    Catalog.Media media = resolve(source, probe, Catalog.Quality.COMPATIBLE, null);
                    long resolveMs = (System.nanoTime() - t1) / 1_000_000L;
                    report.append("· ").append(SourcePreferences.shortName(probe.source())).append("：成功（")
                            .append(resolveMs).append(" ms，").append(media.label()).append("）");
                } catch (Exception e) {
                    long resolveMs = (System.nanoTime() - t1) / 1_000_000L;
                    String msg = e.getMessage();
                    report.append("· ").append(SourcePreferences.shortName(probe.source())).append("：失败（")
                            .append(resolveMs).append(" ms，").append(msg == null || msg.isEmpty() ? e.getClass().getSimpleName() : msg).append("）");
                }
            }
        } catch (Exception e) {
            report.append("诊断失败：").append(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
        return report.toString();
    }

    private void checkNewSource(String name, String url) throws IOException {
        List<Source> sources = all();
        if (sources.size() >= 12) throw new IOException("自定义音源已达到上限");
        for (Source item : sources) {
            if (item.name().equalsIgnoreCase(name) || item.url().equals(url)) {
                throw new IOException("已添加相同名称或地址的音源");
            }
        }
    }

    void refreshOldSources() {
        JSONArray snapshot = readEntries();
        for (int i = 0; i < snapshot.length() && !Thread.currentThread().isInterrupted(); i++) {
            JSONObject old = snapshot.optJSONObject(i);
            if (old == null || old.optInt("catalogVersion") >= CATALOG_VERSION) continue;
            String id = old.optString("id");
            try {
                JSONObject supported = capabilities(readScript(id), old.optString("url"));
                if (supported.length() == 0) continue;
                synchronized (STORE_LOCK) {
                    JSONArray entries = readEntries();
                    for (int j = 0; j < entries.length(); j++) {
                        JSONObject entry = entries.optJSONObject(j);
                        if (entry != null && id.equals(entry.optString("id"))
                                && entry.optInt("catalogVersion") < CATALOG_VERSION) {
                            entry.put("platforms", supported).put("catalogVersion", CATALOG_VERSION);
                            stored.edit().putString("entries", entries.toString()).apply();
                            break;
                        }
                    }
                }
            } catch (IOException | JSONException unavailable) {
                // Keep the old capabilities if this source is temporarily offline.
            }
        }
    }

    private JSONObject capabilities(String script, String url) throws IOException, JSONException {
        JSONObject declared = LxRuntime.run(context, script, url, null).optJSONObject("sources");
        JSONObject supported = new JSONObject();
        if (declared == null) return supported;
        for (String platform : PLATFORM_KEYS) {
            JSONObject capability = declared.optJSONObject(platform);
            if (capability == null || !"music".equals(capability.optString("type"))) continue;
            JSONArray actions = ChineseSources.children(capability, "actions");
            for (int i = 0; i < actions.length(); i++) {
                if (!"musicUrl".equals(actions.optString(i))) continue;
                supported.put(platform, ChineseSources.children(capability, "qualitys"));
                break;
            }
        }
        return supported;
    }

    void remove(Source source) {
        synchronized (STORE_LOCK) {
            JSONArray entries = readEntries();
            for (int i = 0; i < entries.length(); i++) {
                JSONObject entry = entries.optJSONObject(i);
                if (entry != null && source.id().equals(entry.optString("id"))) {
                    entries.remove(i);
                    if (stored.edit().putString("entries", entries.toString()).commit()) {
                        context.deleteFile(scriptFile(source.id()));
                    }
                    return;
                }
            }
        }
    }

    void move(Source source, int direction) {
        synchronized (STORE_LOCK) {
            JSONArray entries = readEntries();
            for (int i = 0; i < entries.length(); i++) {
                JSONObject item = entries.optJSONObject(i);
                if (item == null || !source.id().equals(item.optString("id"))) continue;
                int target = i + direction;
                JSONObject neighbor = entries.optJSONObject(target);
                if (neighbor == null) return;
                try {
                    entries.put(i, neighbor).put(target, item);
                    stored.edit().putString("entries", entries.toString()).apply();
                } catch (JSONException invalid) {
                    throw new IllegalStateException(invalid);
                }
                return;
            }
        }
    }

    private JSONArray readEntries() { return readEntries(configuration()); }

    private static JSONArray readEntries(String value) {
        try { return new JSONArray(value); }
        catch (JSONException unreadable) { return new JSONArray(); }
    }

    static URI address(String input) {
        String value = input.trim();
        if (value.length() > 4096) throw new IllegalArgumentException("音源地址过长");
        URI url = URI.create(value);
        if (url.getHost() == null || url.getUserInfo() != null || url.getFragment() != null
                || (!"https".equalsIgnoreCase(url.getScheme()) && !"http".equalsIgnoreCase(url.getScheme()))) {
            throw new IllegalArgumentException("请输入 HTTP 或 HTTPS 地址");
        }
        return url;
    }

    static URI importAddress(String input) {
        String copy = input.trim();
        if (copy.endsWith("\\")) copy = copy.substring(0, copy.length() - 1);
        return address(copy.replace("\\:", ":").replace("\\.", ".").replace("\\/", "/"));
    }

    private static String downloadScript(String url) throws IOException {
        HttpURLConnection request = Catalog.connect(url);
        try (var input = request.getInputStream()) {
            String script = Catalog.read(input, MAX_SCRIPT);
            if (!script.isEmpty() && script.charAt(0) == '\ufeff') script = script.substring(1);
            String trimmed = script.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("<")) throw new IOException("地址没有返回洛雪脚本");
            return script;
        } finally { request.disconnect(); }
    }

    private static String scriptFile(String id) { return "lx-" + id + ".js"; }

    private String readScript(String id) throws IOException {
        try (var input = context.openFileInput(scriptFile(id))) { return Catalog.read(input, MAX_SCRIPT); }
    }

    static boolean provided(Catalog.Track track) { return track.audio().startsWith(PREFIX); }

    static String upstream(Catalog.Track track) {
        String ref = track.audio();
        if (provided(track)) {
            int separator = ref.indexOf(':', PREFIX.length());
            if (separator < 0) return "";
            ref = ref.substring(separator + 1);
        }
        return ref.startsWith("restricted:") ? ref.substring("restricted:".length()) : ref;
    }

    static boolean supports(Source source, Catalog.Track track, Catalog.Quality policy) {
        return !supportedTiers(source.qualities(platform(upstream(track))), policy).isEmpty();
    }

    Catalog.Media resolve(Source source, Catalog.Track track, Catalog.Quality policy, String rejectedAddress)
            throws IOException, JSONException {
        String upstream = upstream(track);
        String platform = platform(upstream);
        JSONArray available = source.qualities(platform);
        List<String> tiers = supportedTiers(available, policy);
        if (tiers.isEmpty()) throw new Catalog.Restricted();
        String id = upstream.substring(upstream.indexOf(':') + 1);
        String script = readScript(source.id());
        JSONObject musicInfo = musicInfo(track, upstream, platform, id, available);
        if (platform.equals("kg")) tiers.removeIf(tier -> !musicInfo.optJSONObject("_types").has(tier));
        IOException inconclusive = null;
        for (String tier : tiers) {
            PlaybackFallback.remainingNetworkTime();
            try {
                JSONObject info = new JSONObject().put("type", tier).put("musicInfo", musicInfo);
                JSONObject url = LxRuntime.run(context, script, source.url(),
                        new JSONObject().put("source", platform).put("action", "musicUrl").put("info", info));
                URI media = LxRuntime.mediaAddress(url.optString("url"), source.url());
                if (media.toString().equals(rejectedAddress)) continue;
                String extension = extension(media.getPath());
                String type = !extension.isEmpty() && (extension.equals("mp3") || extension.equals("flac")
                        || extension.equals("aac") || extension.equals("m4a") || extension.equals("wav") || extension.equals("ogg"))
                        ? ChineseSources.audioType(extension)
                        : (tier.startsWith("flac") || tier.equals("hires")) ? "audio/flac" : "audio/mpeg";
                int rate = type.equals("audio/mpeg") ? tier.equals("320k") ? 320 : tier.equals("128k") ? 128 : 0 : 0;
                Catalog.Media selected = policy.check(new Catalog.Media(track, media.toString(), type, rate));
                MediaProbe.verify(selected, track.duration());
                return selected;
            } catch (Catalog.Restricted | IllegalArgumentException rejected) {
                // A different declared quality may still contain a complete recording.
            } catch (IOException unavailable) {
                inconclusive = unavailable;
            }
        }
        if (inconclusive != null) throw inconclusive;
        throw new Catalog.Restricted();
    }

    static List<String> supportedTiers(JSONArray offered, Catalog.Quality policy) {
        List<String> choices = new ArrayList<>();
        String[] preferred = switch (policy) {
            case SONOS_STANDARD -> new String[] {"flac"};
            case COMPATIBLE -> new String[] {"320k", "128k"};
            case STANDARD -> new String[] {"128k", "320k"};
            default -> new String[] {"hires", "flac24bit", "flac", "320k", "128k"};
        };
        for (String tier : preferred) {
            for (int i = 0; i < offered.length(); i++) {
                if (tier.equals(offered.optString(i))) { choices.add(tier); break; }
            }
        }
        return choices;
    }

    private static JSONObject musicInfo(Catalog.Track track, String upstream, String platform, String id, JSONArray offered)
            throws JSONException {
        long seconds = track.duration() / 1_000;
        String clock = String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
        boolean kugou = platform.equals("kg");
        JSONObject extras = !track.sourceDetails().isEmpty()
                ? new JSONObject(track.sourceDetails()) : ChineseSources.songDetails(upstream);
        JSONObject hashes = ChineseSources.object(extras, "hashes");
        JSONObject qualities = new JSONObject();
        JSONArray qualityList = new JSONArray();
        for (int i = 0; i < offered.length(); i++) {
            String tier = offered.optString(i);
            if (tier.isEmpty()) continue;
            JSONObject item = new JSONObject();
            if (kugou) {
                String hash = hashes.optString(tier, tier.equals("128k") ? id : "");
                if (hash.isEmpty()) continue;
                item.put("hash", hash);
            }
            qualities.put(tier, item);
            qualityList.put(new JSONObject(item.toString()).put("type", tier));
        }
        String album = extras.optString("albumName");
        String songmid = kugou ? extras.optString("songmid", id) : id;
        if (kugou) extras.put("hash", id).put("types", qualityList).put("_types", qualities);
        return extras.put("id", id).put("songmid", songmid).put("rid", id).put("source", platform)
                .put("name", track.title()).put("songname", track.title()).put("singer", track.artist())
                .put("artist", track.artist()).put("album", album).put("albumname", album)
                .put("duration", seconds).put("interval", clock).put("img", track.artwork()).put("cover", track.artwork())
                .put("_qualitys", qualities).put("qualitys", qualityList);
    }

    static String platform(String audio) {
        if (audio.startsWith("netease:")) return "wy";
        if (audio.startsWith("qq:")) return "tx";
        if (audio.startsWith("kuwo:")) return "kw";
        if (audio.startsWith("kugou:")) return "kg";
        return "";
    }

    static String platformKey(String title) {
        int index = ChineseSources.PLATFORMS.indexOf(title);
        return index < 0 ? "" : PLATFORM_KEYS[index];
    }

    private static String extension(String path) {
        if (path == null) return "";
        int dot = path.lastIndexOf('.');
        return dot > path.lastIndexOf('/') ? path.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
    }
}
