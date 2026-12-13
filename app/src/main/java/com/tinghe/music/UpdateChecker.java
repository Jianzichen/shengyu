package com.tinghe.music;

import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Lightweight update checker (zero third-party dependencies).
 * Queries the mainland-direct Cloudflare Worker proxy first (5s timeout),
 * and falls back to GitHub version.json / Releases API only if primary fails.
 */
final class UpdateChecker {
    static final String PRIMARY_VERSION_JSON_URL =
            "https://dl.chenzijian.cn/shengyu/version.json";
    static final String GITHUB_VERSION_JSON_URL =
            "https://raw.githubusercontent.com/Jianzichen/shengyu/main/version.json";
    static final String GITHUB_RELEASE_API_URL =
            "https://api.github.com/repos/Jianzichen/shengyu/releases/latest";
    static final String REPO_HOME_URL = "https://github.com/Jianzichen/shengyu";

    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final int READ_TIMEOUT_MS = 5_000;

    interface Fetcher {
        String get(String url) throws IOException;
    }

    record Release(long versionCode, String versionName, String notes, String downloadUrl, String pageUrl) {
        String bestUrl() {
            if (downloadUrl != null && !downloadUrl.isEmpty()) return downloadUrl;
            if (pageUrl != null && !pageUrl.isEmpty()) return pageUrl;
            return REPO_HOME_URL;
        }
    }

    interface Progress {
        void onProgress(long downloaded, long total);
    }

    static Intent installIntent(Context context, File apkFile) {
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(UpdateApkProvider.uriFor(context, apkFile), "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return intent;
    }

    static File downloadApk(Context context, String downloadUrl, String versionName, Progress progress) throws IOException {
        if (downloadUrl == null || downloadUrl.trim().isEmpty()) throw new IOException("缺少安装包下载地址");
        File dir = new File(context.getCacheDir(), "updates");
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建更新缓存目录");
        String safeVer = normalizeVersion(versionName).replaceAll("[^0-9A-Za-z._-]", "_");
        if (safeVer.isEmpty()) safeVer = "latest";
        File target = new File(dir, "shengyu-" + safeVer + ".apk");
        File part = new File(dir, "shengyu-" + safeVer + ".apk.part");

        File[] existing = dir.listFiles();
        if (existing != null) {
            for (File f : existing) {
                if (!f.equals(target) && !f.equals(part)) f.delete();
            }
        }
        if (part.exists()) part.delete();

        String currentUrl = downloadUrl.trim();
        HttpURLConnection conn = null;
        try {
            for (int hop = 0; hop < 8; hop++) {
                conn = (HttpURLConnection) new URL(currentUrl).openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(10_000);
                conn.setReadTimeout(20_000);
                conn.setRequestProperty("User-Agent", "Shengyu-Android");
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400) {
                    String location = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (location == null || location.isEmpty()) throw new IOException("下载重定向无效");
                    currentUrl = new URL(new URL(currentUrl), location).toString();
                    continue;
                }
                if (code != 200) throw new IOException("下载失败 (HTTP " + code + ")");
                long total = conn.getContentLengthLong();
                long downloaded = 0L;
                byte[] magic = new byte[2];
                int magicRead = 0;
                try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(part)) {
                    byte[] buf = new byte[16 * 1024];
                    int n;
                    long lastReport = 0L;
                    while ((n = in.read(buf)) >= 0) {
                        if (Thread.currentThread().isInterrupted()) throw new IOException("下载已取消");
                        if (magicRead < 2) {
                            int copy = Math.min(2 - magicRead, n);
                            System.arraycopy(buf, 0, magic, magicRead, copy);
                            magicRead += copy;
                        }
                        out.write(buf, 0, n);
                        downloaded += n;
                        long now = System.currentTimeMillis();
                        if (progress != null && (now - lastReport >= 120L || (total > 0 && downloaded >= total))) {
                            lastReport = now;
                            progress.onProgress(downloaded, total);
                        }
                    }
                }
                if (downloaded < 100 * 1024 || magicRead < 2 || magic[0] != 'P' || magic[1] != 'K') {
                    part.delete();
                    throw new IOException("下载文件不是有效的 APK 安装包");
                }
                if (target.exists()) target.delete();
                if (!part.renameTo(target)) throw new IOException("保存安装包失败");
                if (progress != null) progress.onProgress(downloaded, downloaded);
                return target;
            }
            throw new IOException("下载重定向次数过多");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private UpdateChecker() {}

    static Release checkLatest() throws IOException {
        return checkLatest(UpdateChecker::fetchText);
    }

    static Release checkLatest(Fetcher fetcher) throws IOException {
        IOException lastError = null;
        try {
            Release primary = parseManifestJson(fetcher.get(PRIMARY_VERSION_JSON_URL));
            if (primary != null) return primary;
        } catch (IOException | JSONException e) {
            if (e instanceof IOException io) lastError = io;
        }

        Release fromManifest = null;
        Release fromGithub = null;
        try {
            fromManifest = parseManifestJson(fetcher.get(GITHUB_VERSION_JSON_URL));
        } catch (IOException | JSONException e) {
            if (e instanceof IOException io) lastError = io;
        }
        try {
            fromGithub = parseGithubReleaseJson(fetcher.get(GITHUB_RELEASE_API_URL));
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
