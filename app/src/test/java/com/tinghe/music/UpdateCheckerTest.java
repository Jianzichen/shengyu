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
}
