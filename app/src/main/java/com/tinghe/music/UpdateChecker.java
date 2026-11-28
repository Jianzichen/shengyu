package com.tinghe.music;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lightweight GitHub update checker (zero third-party dependencies).
 * Checks the repository's version.json on main first, then falls back to
 * GitHub Releases API, and picks whichever advertises a newer version.
 */
final class UpdateChecker {
    static final String VERSION_JSON_URL =
            "https://raw.githubusercontent.com/Jianzichen/shengyu/main/version.json";
    static final String GITHUB_RELEASE_API_URL =
            "https://api.github.com/repos/Jianzichen/shengyu/releases/latest";
    static final String REPO_HOME_URL = "https://github.com/Jianzichen/shengyu";

    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final int READ_TIMEOUT_MS = 6_000;

    record Release(long versionCode, String versionName, String notes, String downloadUrl, String pageUrl) {
        String bestUrl() {
            if (downloadUrl != null && !downloadUrl.isEmpty()) return downloadUrl;
            if (pageUrl != null && !pageUrl.isEmpty()) return pageUrl;
            return REPO_HOME_URL;
        }
    }

    private UpdateChecker() {}

    static Release checkLatest() throws IOException {
        Release fromManifest = null;
        Release fromGithub = null;
        IOException lastError = null;
        try {
            fromManifest = parseManifestJson(fetchText(VERSION_JSON_URL));
        } catch (IOException | JSONException e) {
            if (e instanceof IOException io) lastError = io;
        }
        try {
            fromGithub = parseGithubReleaseJson(fetchText(GITHUB_RELEASE_API_URL));
        } catch (IOException | JSONException e) {
            if (e instanceof IOException io) lastError = io;
        }
        if (fromManifest != null && fromGithub != null) {
            return isNewer(fromGithub.versionCode(), fromGithub.versionName(),
                    fromManifest.versionCode(), fromManifest.versionName()) ? fromGithub : fromManifest;
        }
        if (fromManifest != null) return fromManifest;
        if (fromGithub != null) return fromGithub;
        if (lastError != null) throw lastError;
        throw new IOException("无法获取版本信息");
    }

    static Release parseManifestJson(String body) throws JSONException {
        JSONObject json = new JSONObject(body);
        long code = json.optLong("versionCode", 0L);
        String name = normalizeVersion(json.optString("versionName", ""));
        if (name.isEmpty() && code <= 0) return null;
        String notes = json.optString("notes", "").trim();
        String download = json.optString("downloadUrl", "").trim();
        String page = json.optString("pageUrl", REPO_HOME_URL).trim();
        return new Release(code, name, notes, download, page);
    }

    static Release parseGithubReleaseJson(String body) throws JSONException {
        JSONObject json = new JSONObject(body);
        String tag = normalizeVersion(json.optString("tag_name", ""));
        if (tag.isEmpty()) return null;
        String notes = json.optString("body", "").trim();
        String page = json.optString("html_url", REPO_HOME_URL).trim();
        String apkUrl = "";
        JSONArray assets = json.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset == null) continue;
                String name = asset.optString("name", "");
                String url = asset.optString("browser_download_url", "");
                if (name.endsWith(".apk") && !url.isEmpty()) {
                    apkUrl = url;
                    break;
                }
            }
        }
        return new Release(0L, tag, notes, apkUrl, page);
    }

    static boolean isNewer(long candidateCode, String candidateName, long currentCode, String currentName) {
        if (candidateCode > 0 && currentCode > 0 && candidateCode != currentCode) {
            return candidateCode > currentCode;
        }
        return compareSemver(normalizeVersion(candidateName), normalizeVersion(currentName)) > 0;
    }

    static String normalizeVersion(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.startsWith("v") || trimmed.startsWith("V")) {
            trimmed = trimmed.substring(1).trim();
        }
        return trimmed;
    }

    static int compareSemver(String a, String b) {
        if (a.isEmpty() && b.isEmpty()) return 0;
        if (a.isEmpty()) return -1;
        if (b.isEmpty()) return 1;
        String[] pa = a.split("[^0-9]+");
        String[] pb = b.split("[^0-9]+");
        int max = Math.max(pa.length, pb.length);
        for (int i = 0; i < max; i++) {
            int va = i < pa.length && !pa[i].isEmpty() ? parseIntSafe(pa[i]) : 0;
            int vb = i < pb.length && !pb[i].isEmpty() ? parseIntSafe(pb[i]) : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }

    private static int parseIntSafe(String token) {
        try {
            return Integer.parseInt(token);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    interface ProgressListener {
        void onProgress(long downloaded, long total);
    }

    static File downloadApk(String url, File destination, AtomicBoolean cancelled, ProgressListener listener)
            throws IOException {
        File parent = destination.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("无法创建更新缓存目录");
        }
        File temp = new File(destination.getParentFile(), destination.getName() + ".part");
        String current = url;
        for (int redirect = 0; redirect < 8; redirect++) {
            if (cancelled != null && cancelled.get()) throw new IOException("已取消下载");
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            try {
                conn.setConnectTimeout(10_000);
                conn.setReadTimeout(20_000);
                conn.setInstanceFollowRedirects(false);
                conn.setRequestProperty("User-Agent", "Shengyu-Android");
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) throw new IOException("重定向地址无效");
                    current = URI.create(current).resolve(loc).toString();
                    continue;
                }
                if (code != 200) throw new IOException("下载失败 (HTTP " + code + ")");
                long total = conn.getContentLengthLong();
                long downloaded = 0L;
                boolean checkedMagic = false;
                try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(temp)) {
                    byte[] buf = new byte[16_384];
                    int n;
                    while ((n = in.read(buf)) >= 0) {
                        if (cancelled != null && cancelled.get()) {
                            throw new IOException("已取消下载");
                        }
                        if (!checkedMagic && n >= 2) {
                            checkedMagic = true;
                            if (buf[0] != 'P' || buf[1] != 'K') {
                                throw new IOException("下载的文件不是有效的 APK 安装包");
                            }
                        }
                        out.write(buf, 0, n);
                        downloaded += n;
                        if (listener != null) listener.onProgress(downloaded, total);
                    }
                }
                if (downloaded < 4096) throw new IOException("安装包不完整");
                if (destination.exists() && !destination.delete()) {
                    throw new IOException("无法覆盖旧缓存包");
                }
                if (!temp.renameTo(destination)) {
                    throw new IOException("无法保存安装包");
                }
                return destination;
            } catch (IOException e) {
                if (temp.exists()) temp.delete();
                throw e;
            } finally {
                conn.disconnect();
            }
        }
        throw new IOException("下载重定向次数过多");
    }

    private static String fetchText(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", "Shengyu-Android");
            conn.setRequestProperty("Accept", "application/json");
            int code = conn.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    out.write(buf, 0, n);
                    if (out.size() > 256 * 1024) break;
                }
                return out.toString(StandardCharsets.UTF_8.name());
            }
        } finally {
            conn.disconnect();
        }
    }
}
