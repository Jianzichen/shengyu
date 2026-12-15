package com.tinghe.music;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
public class UpdateCheckerTest {

    @Test
    public void comparesVersionCodeAndSemverCorrectly() {
        assertTrue(UpdateChecker.isNewer(36, "0.8.6", 35, "0.8.5"));
        assertFalse(UpdateChecker.isNewer(35, "0.8.5", 35, "0.8.5"));
        assertFalse(UpdateChecker.isNewer(34, "0.8.4", 35, "0.8.5"));

        assertTrue(UpdateChecker.isNewer(0, "v0.10.0", 35, "0.8.5"));
        assertTrue(UpdateChecker.isNewer(0, "1.0.0", 35, "0.9.9"));
        assertFalse(UpdateChecker.isNewer(0, "v0.8.5", 35, "0.8.5"));
    }

    @Test
    public void parsesManifestAndGithubReleaseJson() throws Exception {
        String manifest = "{\"versionCode\":37,\"versionName\":\"0.8.7\",\"notes\":\"修复问题\",\"downloadUrl\":\"https://example.com/a.apk\",\"pageUrl\":\"https://example.com\"}";
        UpdateChecker.Release parsed = UpdateChecker.parseManifestJson(manifest);
        assertNotNull(parsed);
        assertEquals(37L, parsed.versionCode());
        assertEquals("0.8.7", parsed.versionName());
        assertEquals("修复问题", parsed.notes());
        assertEquals("https://example.com/a.apk", parsed.bestUrl());

        String gh = "{\"tag_name\":\"v0.9.0\",\"body\":\"新特性\",\"html_url\":\"https://github.com/Jianzichen/shengyu/releases/tag/v0.9.0\",\"assets\":[{\"name\":\"shengyu-0.9.0-release.apk\",\"browser_download_url\":\"https://github.com/Jianzichen/shengyu/releases/download/v0.9.0/shengyu-0.9.0-release.apk\"}]}";
        UpdateChecker.Release release = UpdateChecker.parseGithubReleaseJson(gh);
        assertNotNull(release);
        assertEquals("0.9.0", release.versionName());
        assertEquals("新特性", release.notes());
        assertEquals("https://github.com/Jianzichen/shengyu/releases/download/v0.9.0/shengyu-0.9.0-release.apk", release.bestUrl());
    }

    @Test
    public void usesPrimaryDirectUrlWithoutTouchingGithubWhenReachable() throws Exception {
        java.util.List<String> requested = new java.util.ArrayList<>();
        UpdateChecker.Release release = UpdateChecker.checkLatest(url -> {
            requested.add(url);
            if (UpdateChecker.PRIMARY_VERSION_JSON_URL.equals(url)) {
                return "{\"versionCode\":56,\"versionName\":\"2.0.4\",\"notes\":\"直连更新\",\"downloadUrl\":\"https://dl.chenzijian.cn/shengyu/latest.apk\",\"pageUrl\":\"https://github.com/Jianzichen/shengyu/releases/latest\"}";
            }
            throw new java.io.IOException("Should not call fallback when primary succeeds");
        });
        assertNotNull(release);
        assertEquals(56L, release.versionCode());
        assertEquals("2.0.4", release.versionName());
        assertEquals("https://dl.chenzijian.cn/shengyu/latest.apk", release.downloadUrl());
        assertEquals(java.util.List.of(UpdateChecker.PRIMARY_VERSION_JSON_URL), requested);
    }

    @Test
    public void fallsBackToGithubWhenPrimaryUnreachable() throws Exception {
        java.util.List<String> requested = new java.util.ArrayList<>();
        UpdateChecker.Release release = UpdateChecker.checkLatest(url -> {
            requested.add(url);
            if (UpdateChecker.PRIMARY_VERSION_JSON_URL.equals(url)) {
                throw new java.net.SocketTimeoutException("primary timeout");
            }
            if (UpdateChecker.GITHUB_VERSION_JSON_URL.equals(url)) {
                return "{\"versionCode\":55,\"versionName\":\"2.0.3\",\"notes\":\"GitHub 兜底\",\"downloadUrl\":\"https://github.com/Jianzichen/shengyu/releases/latest/download/shengyu-2.0.3-release.apk\"}";
            }
            throw new java.io.IOException("api rate limited");
        });
        assertNotNull(release);
        assertEquals(55L, release.versionCode());
        assertEquals("2.0.3", release.versionName());
        assertEquals("https://github.com/Jianzichen/shengyu/releases/latest/download/shengyu-2.0.3-release.apk", release.downloadUrl());
        assertTrue(requested.contains(UpdateChecker.PRIMARY_VERSION_JSON_URL));
        assertTrue(requested.contains(UpdateChecker.GITHUB_VERSION_JSON_URL));
    }

    @Test
    public void buildsCandidateUrlsStrictlyFromRemoteMirrors() throws Exception {
        String manifest = "{"
                + "\"versionCode\":57,\"versionName\":\"2.0.5\","
                + "\"downloadUrl\":\"https://dl.chenzijian.cn/shengyu/latest.apk\","
                + "\"originUrl\":\"https://github.com/Jianzichen/shengyu/releases/latest/download/shengyu-2.0.5-release.apk\","
                + "\"sha256\":\"abcdef1234567890\","
                + "\"mirrors\":[\"https://gh-proxy.com/\",\"https://cdn.example.com/shengyu.apk\"]"
                + "}";
        UpdateChecker.Release release = UpdateChecker.parseManifestJson(manifest);
        assertNotNull(release);
        assertEquals("abcdef1234567890", release.sha256());
        java.util.List<String> urls = release.candidateDownloadUrls();
        assertEquals(java.util.List.of(
                "https://dl.chenzijian.cn/shengyu/latest.apk",
                "https://gh-proxy.com/https://github.com/Jianzichen/shengyu/releases/latest/download/shengyu-2.0.5-release.apk",
                "https://cdn.example.com/shengyu.apk",
                "https://github.com/Jianzichen/shengyu/releases/latest/download/shengyu-2.0.5-release.apk"
        ), urls);
    }

    @Test
    public void racesFastestMirrorReusesFirst128KbAndDownloadsWith4RangeThreads() throws Exception {
        byte[] payload = makeMockApk(512 * 1024, (byte) 0x3A);
        String expectedSha = sha256(payload);
        java.util.List<String> fastRanges = java.util.Collections.synchronizedList(new java.util.ArrayList<>());

        java.util.Map<String, RouteSpec> routes = new java.util.HashMap<>();
        routes.put("/fast.apk", new RouteSpec(payload, 0, fastRanges));
        routes.put("/slow.apk", new RouteSpec(payload, 600, null));
        java.io.File tmpDir = java.nio.file.Files.createTempDirectory("shengyu-race-test").toFile();
        try (RangeTestServer server = new RangeTestServer(routes)) {
            String base = "http://127.0.0.1:" + server.port();
            UpdateChecker.Release release = new UpdateChecker.Release(
                    57, "2.0.5", "test", base + "/slow.apk", base,
                    expectedSha, base + "/fast.apk", java.util.List.of());
            java.io.File out = UpdateChecker.downloadApk(tmpDir, release, null,
                    (file, rel) -> UpdateChecker.verifySha256(file, rel.sha256()));
            assertTrue(out.isFile());
            assertEquals(payload.length, out.length());
            assertEquals(expectedSha, UpdateChecker.sha256Hex(out));
            // Verify first 128 KB probe was requested ONCE and reused (not re-downloaded), plus 4 Range chunks
            long zeroProbeCount = fastRanges.stream().filter(r -> r.startsWith("bytes=0-")).count();
            assertEquals("First 128KB probe must be reused without re-downloading", 1L, zeroProbeCount);
            assertEquals("Expected 1 probe + 4 concurrent Range chunks", 5, fastRanges.size());
        } finally {
            deleteRec(tmpDir);
        }
    }

    @Test
    public void discardsCorruptedMirrorAndFailsOverToVerifiedSource() throws Exception {
        byte[] goodPayload = makeMockApk(320 * 1024, (byte) 0x55);
        byte[] badPayload = makeMockApk(320 * 1024, (byte) 0x77);
        String goodSha = sha256(goodPayload);

        java.util.Map<String, RouteSpec> routes = new java.util.HashMap<>();
        routes.put("/tampered.apk", new RouteSpec(badPayload, 0, null));
        routes.put("/good.apk", new RouteSpec(goodPayload, 180, null));
        java.io.File tmpDir = java.nio.file.Files.createTempDirectory("shengyu-failover-test").toFile();
        try (RangeTestServer server = new RangeTestServer(routes)) {
            String base = "http://127.0.0.1:" + server.port();
            UpdateChecker.Release release = new UpdateChecker.Release(
                    57, "2.0.5", "test", base + "/tampered.apk", base,
                    goodSha, base + "/good.apk", java.util.List.of());
            java.io.File out = UpdateChecker.downloadApk(tmpDir, release, null,
                    (file, rel) -> UpdateChecker.verifySha256(file, rel.sha256()));
            assertTrue(out.isFile());
            assertEquals(goodSha, UpdateChecker.sha256Hex(out));
        } finally {
            deleteRec(tmpDir);
        }
    }

    private record RouteSpec(byte[] payload, long delayMs, java.util.List<String> recordedRanges) {}

    private static final class RangeTestServer implements AutoCloseable {
        private final java.net.ServerSocket socket;
        private final java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newCachedThreadPool();

        RangeTestServer(java.util.Map<String, RouteSpec> routes) throws java.io.IOException {
            socket = new java.net.ServerSocket(0, 32, java.net.InetAddress.getByName("127.0.0.1"));
            pool.execute(() -> {
                while (!socket.isClosed()) {
                    try {
                        java.net.Socket client = socket.accept();
                        pool.execute(() -> handle(client, routes));
                    } catch (java.io.IOException ignored) {
                        break;
                    }
                }
            });
        }

        int port() { return socket.getLocalPort(); }

        private static void handle(java.net.Socket client, java.util.Map<String, RouteSpec> routes) {
            try (client) {
                java.io.BufferedReader reader = new java.io.BufferedReader(
                        new java.io.InputStreamReader(client.getInputStream(), java.nio.charset.StandardCharsets.US_ASCII));
                String requestLine = reader.readLine();
                if (requestLine == null) return;
                String[] tokens = requestLine.split(" ");
                String path = tokens.length > 1 ? tokens[1] : "/";
                String range = null;
                String line;
                while ((line = reader.readLine()) != null && !line.isEmpty()) {
                    if (line.toLowerCase(java.util.Locale.ROOT).startsWith("range:")) {
                        range = line.substring(6).trim();
                    }
                }
                RouteSpec spec = routes.get(path);
                java.io.OutputStream out = client.getOutputStream();
                if (spec == null) {
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                    return;
                }
                if (spec.delayMs() > 0) {
                    try { Thread.sleep(spec.delayMs()); } catch (InterruptedException e) { return; }
                }
                if (spec.recordedRanges() != null && range != null) spec.recordedRanges().add(range);
                byte[] payload = spec.payload();
                int start = 0;
                int end = payload.length - 1;
                if (range != null && range.startsWith("bytes=")) {
                    String[] parts = range.substring(6).split("-");
                    start = Integer.parseInt(parts[0]);
                    if (parts.length > 1 && !parts[1].isEmpty()) end = Math.min(end, Integer.parseInt(parts[1]));
                    int len = end - start + 1;
                    String headers = "HTTP/1.1 206 Partial Content\r\n"
                            + "Content-Range: bytes " + start + "-" + end + "/" + payload.length + "\r\n"
                            + "Content-Length: " + len + "\r\nConnection: close\r\n\r\n";
                    out.write(headers.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                    out.write(payload, start, len);
                } else {
                    String headers = "HTTP/1.1 200 OK\r\nContent-Length: " + payload.length + "\r\nConnection: close\r\n\r\n";
                    out.write(headers.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                    out.write(payload);
                }
                out.flush();
            } catch (Exception ignored) {}
        }

        @Override public void close() throws java.io.IOException {
            socket.close();
            pool.shutdownNow();
        }
    }

    private static byte[] makeMockApk(int size, byte seed) {
        byte[] data = new byte[size];
        data[0] = 'P';
        data[1] = 'K';
        data[2] = 3;
        data[3] = 4;
        for (int i = 4; i < size; i++) data[i] = (byte) ((i * 31 + seed) & 0xFF);
        return data;
    }

    private static String sha256(byte[] data) throws Exception {
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder sb = new StringBuilder();
        for (byte b : digest) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static void deleteRec(java.io.File f) {
        if (f.isDirectory()) {
            java.io.File[] children = f.listFiles();
            if (children != null) for (java.io.File c : children) deleteRec(c);
        }
        f.delete();
    }
}
