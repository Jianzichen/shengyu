package com.tinghe.music;

import android.content.Context;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Looper;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowMediaPlayer;
import org.robolectric.shadows.ShadowToast;
import org.robolectric.shadows.util.DataSource;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.*;

@Config(sdk = 34)
@RunWith(RobolectricTestRunner.class)
public class PlaybackFallbackTest {
    private static final long FULL = 156_000;
    private static final String STREAM = "https://example.test/full.flac";
    private final ExecutorService executor = Executors.newFixedThreadPool(8);
    private final Fixture fixture = new Fixture();
    private Context context;
    private LxSources sources;
    private PlaybackFallback fallback;

    @Before public void setup() throws Exception {
        context = RuntimeEnvironment.getApplication();
        sources = new LxSources(context);
        fallback = new PlaybackFallback(context, sources, executor, fixture);
        install(source("first", "kw", "flac"), source("second", "wy", "flac"),
                source("unsupported", "kw", "aac"));
    }

    @After public void stop() { executor.shutdownNow(); }

    @Test public void directSuccessDoesNotTouchScriptsOrSearch() throws Exception {
        Catalog.Track song = track("Test Song", "Composer", "kuwo:direct", FULL);
        fixture.direct = FULL;
        var hit = fallback.select(session(song));
        assertEquals(PlaybackFallback.Tier.DIRECT, hit.route().tier());
        assertEquals(STREAM, hit.media().address());
        assertEquals(List.of("direct:kuwo:direct"), fixture.calls);
    }

    @Test public void triesKuwoDirectForTrialMarkedTracksAndPreviouslySavedEntries() throws Exception {
        var row = new JSONObject().put("id", "651621673").put("name", "无奈的思绪")
                .put("artist", "嘉慧").put("song_duration", 156).put("online", "1")
                .put("payInfo", new JSONObject().put("listen_fragment", 1));
        var song = ChineseSources.kuwoTrack(row);
        assertTrue(song.restricted());
        assertFalse(song.blocksDirectPlayback());
        assertFalse(Catalog.Track.from(song.json()).blocksDirectPlayback());
        fixture.direct = FULL;
        var hit = fallback.select(session(song));
        assertEquals(PlaybackFallback.Tier.DIRECT, hit.route().tier());
        assertEquals("kuwo:651621673", hit.route().target().providerReference());
        assertEquals(List.of("direct:restricted:kuwo:651621673"), fixture.calls);

        row.getJSONObject("payInfo").put("cannotOnlinePlay", 1);
        assertTrue(Catalog.Track.from(ChineseSources.kuwoTrack(row).json()).blocksDirectPlayback());
    }

    @Test public void sendsBothKuwoClientParametersForTheFlacRequest() {
        String user = "C_APK_guanwang_123456";
        var request = Uri.parse(ChineseSources.kuwoStreamAddress("651621673", "2000kflac", user));
        assertEquals("mobi.kuwo.cn", request.getHost());
        assertEquals("2000kflac", request.getQueryParameter("br"));
        assertEquals("651621673", request.getQueryParameter("rid"));
        assertEquals(user, request.getQueryParameter("user"));
        assertNotNull(request.getQueryParameter("source"));
        var previous = Uri.parse(ChineseSources.kuwoStreamAddress("651621673", "2000kflac", ""));
        assertNull(previous.getQueryParameter("source"));
        assertNull(previous.getQueryParameter("user"));
    }

    @Test public void missingDirectUsesOriginalIdAndThenCachesTheReplacement() throws Exception {
        Catalog.Track song = track("Test Song", "Composer", "kuwo:same", FULL);
        fixture.scripts.put("first:kuwo:same", FULL);
        var initial = session(song);
        var hit = fallback.select(initial);
        assertEquals(PlaybackFallback.Tier.SAME_PLATFORM, hit.route().tier());
        assertEquals("kuwo:same", LxSources.upstream(hit.route().target()));
        fallback.succeeded(initial, hit);
        assertEquals(List.of("direct:kuwo:same", "first:kuwo:same"), fixture.streamCalls());

        fixture.calls.clear();
        assertSame(hit, fallback.select(session(song)));
        assertEquals(List.of("direct:kuwo:same"), fixture.streamCalls());

        // Recreating the resolver discards the URL. The installed script and matching ID survive.
        fixture.calls.clear();
        fallback = new PlaybackFallback(context, sources, executor, fixture);
        assertEquals(hit.route(), fallback.select(session(song)).route());
        assertEquals(List.of("direct:kuwo:same", "first:kuwo:same"), fixture.streamCalls());
    }

    @Test public void crossDirectRespectsPlatformOrderAndRejectsPreviewsWithoutScripts() throws Exception {
        install();
        var original = track("Test Song", "Composer", "restricted:netease:original", FULL);
        var qq = track("Test Song", "Composer", "qq:alternate", FULL + 1_000);
        var kuwo = track("Test Song", "Composer", "kuwo:alternate", FULL);
        var kugou = track("Test Song", "Composer", "kugou:alternate", FULL);
        fixture.matches.put(ChineseSources.QQ, List.of(qq));
        fixture.matches.put(ChineseSources.KUWO, List.of(kuwo));
        fixture.matches.put(ChineseSources.KUGOU, List.of(kugou));
        fixture.directDurations.put(qq.audio(), FULL);
        fixture.directDurations.put(kuwo.audio(), FULL);
        fixture.directDurations.put(kugou.audio(), FULL);
        assertTrue(fallback.canRecover(original));
        var first = fallback.select(session(original));
        assertEquals(PlaybackFallback.Tier.OTHER_DIRECT, first.route().tier());
        assertEquals(qq, first.route().target());
        assertEquals(List.of("direct:qq:alternate"), fixture.streamCalls());

        fixture.calls.clear();
        fixture.directDurations.put(qq.audio(), 11_000L);
        var second = fallback.select(session(original));
        assertEquals(kuwo, second.route().target());
        assertEquals(List.of("direct:qq:alternate", "direct:kuwo:alternate"), fixture.streamCalls());
    }

    @Test public void verifiedCrossDirectTakesPriorityOverCachedLx() throws Exception {
        var original = track("Test Song", "Composer", "kuwo:original", FULL);
        fixture.scripts.put("first:kuwo:original", FULL);
        var initial = session(original);
        var script = fallback.select(initial);
        assertEquals(PlaybackFallback.Tier.SAME_PLATFORM, script.route().tier());
        fallback.succeeded(initial, script);
        fixture.calls.clear();

        var alternative = track("Test Song", "Composer", "qq:alternate", FULL);
        fixture.matches.put(ChineseSources.QQ, List.of(alternative));
        fixture.directDurations.put(alternative.audio(), FULL);
        var switched = fallback.select(session(original));
        assertEquals(PlaybackFallback.Tier.OTHER_DIRECT, switched.route().tier());
        assertEquals(List.of("direct:kuwo:original", "direct:qq:alternate"), fixture.streamCalls());
    }

    @Test public void crossesPlatformsWithStrictTitleArtistAndNearestDuration() throws Exception {
        Catalog.Track song = track("Ｔｅｓｔ　Ｓｏｎｇ（现场版） feat. Someone", "ＣＯＭＰＯＳＥＲ", "kuwo:cross", FULL);
        var wrongArtist = track("Test Song", "Cover Artist", "netease:cover", FULL);
        var wrongDuration = track("Test Song", "Composer", "netease:edit", FULL - 5_001);
        var wrongTitle = track("Test Song 2", "Composer", "netease:other", FULL);
        var farther = track("Test Song - 伴奏", "Composer", "netease:far", FULL + 3_000);
        var nearest = track("Test Song (Live)", "Composer", "restricted:netease:near", FULL + 400);
        fixture.matches.put(ChineseSources.NETEASE, List.of(wrongArtist, wrongDuration, wrongTitle, farther, nearest));
        fixture.scripts.put("second:netease:far", FULL);
        fixture.scripts.put("second:netease:near", FULL);

        var hit = fallback.select(session(song));
        assertEquals(PlaybackFallback.Tier.OTHER_PLATFORM, hit.route().tier());
        assertEquals(nearest, hit.route().target());
        assertTrue(fixture.calls.contains("search:" + ChineseSources.NETEASE));
        assertEquals(List.of("direct:kuwo:cross", "direct:netease:far",
                "first:kuwo:cross", "second:netease:near"), fixture.streamCalls());
    }

    @Test public void matchesBilingualParentheticalTitlesWithoutAcceptingRemixesOrInstrumentals() {
        var qq = track("연애의 조건 (LOVE OPTIONS) (恋爱的条件)", "BESTie", "restricted:qq:0008rnAh3oSbcW", 194_000);
        var kuwo = track("연애의 조건 (LOVE OPTIONS)", "BESTie", "kuwo:10647865", 194_000);
        var kugou = track("연애의 조건", "BESTie (베스티)", "kugou:ccd13609", 194_000);
        var inst = track("연애의 조건 (LOVE OPTIONS) (INST)", "BESTie", "kuwo:39007138", 192_000);
        var remix = track("연애의 조건 (LOVE OPTIONS) (孟仔 Remix)", "BESTie", "netease:3418643152", 194_000);
        var dj = track("연애의 조건 (恋爱的条件) (动感旋律版)", "BESTie", "kuwo:623478290", 194_000);

        assertTrue(PlaybackFallback.matches(qq, kuwo));
        assertTrue(PlaybackFallback.matches(qq, kugou));
        assertFalse(PlaybackFallback.matches(qq, inst));
        assertFalse(PlaybackFallback.matches(qq, remix));
        assertFalse(PlaybackFallback.matches(qq, dj));
    }

    @Test public void autoSwitchesAcrossPlatformsWhenDurationDiffersBetweenThreeAndFiveSeconds() throws Exception {
        install();
        var netease = track("secret base ~君がくれたもの~ (10 years after Ver.)",
                "茅野愛衣 / 戸松遥 / 早見沙織", "restricted:netease:28188425", 355_218);
        var qq = track("secret base ~君がくれたもの~ (10 years after Ver.)",
                "茅野愛衣 / 戸松遥 / 早見沙織", "qq:001234567890", 352_000);
        var tooFar = track("secret base ~君がくれたもの~ (10 years after Ver.)",
                "茅野愛衣 / 戸松遥 / 早見沙織", "kuwo:999999", 349_000);
        assertTrue(PlaybackFallback.matches(netease, qq));
        assertFalse(PlaybackFallback.matches(netease, tooFar));

        fixture.matches.put(ChineseSources.QQ, List.of(qq));
        fixture.directDurations.put(qq.audio(), 352_000L);
        var hit = fallback.select(session(netease));
        assertNotNull(hit);
        assertEquals(PlaybackFallback.Tier.OTHER_DIRECT, hit.route().tier());
        assertEquals(qq, hit.route().target());
    }

    @Test public void replaysRememberedCrossDirectRouteWithoutRedoingCrossPlatformSearch() throws Exception {
        install();
        var original = track("연애의 조건 (LOVE OPTIONS) (恋爱的条件)", "BESTie", "restricted:qq:0008rnAh3oSbcW", 194_000);
        var kuwo = track("연애의 조건 (LOVE OPTIONS)", "BESTie", "kuwo:10647865", 194_000);
        fixture.matches.put(ChineseSources.KUWO, List.of(kuwo));
        fixture.directDurations.put(kuwo.audio(), 194_000L);

        var firstSession = session(original);
        var firstHit = fallback.select(firstSession);
        assertNotNull(firstHit);
        assertEquals(PlaybackFallback.Tier.OTHER_DIRECT, firstHit.route().tier());
        assertEquals(kuwo, firstHit.route().target());
        fallback.succeeded(firstSession, firstHit);

        fixture.calls.clear();
        fixture.matches.clear();
        var secondHit = fallback.select(session(original));
        assertNotNull(secondHit);
        assertEquals(PlaybackFallback.Tier.OTHER_DIRECT, secondHit.route().tier());
        assertEquals(kuwo, secondHit.route().target());
        assertEquals(List.of("direct:kuwo:10647865"), fixture.calls);
    }

    @Test public void multipleCrossPlatformMatchesDoNotStarveTheFirstScriptOfTime() throws Exception {
        install(source("first", "kw", "flac"), source("second", "wy", "flac"), source("third", "wy", "flac"));
        Catalog.Track song = track("Test Song", "Composer", "restricted:kuwo:cross", FULL);
        var nearest = track("Test Song", "Composer", "netease:near", FULL);
        var farther = track("Test Song", "Composer", "netease:far", FULL + 100);
        fixture.matches.put(ChineseSources.NETEASE, List.of(farther, nearest));
        fixture.scripts.put("second:netease:near", FULL);
        fixture.minimumBudget.put("second:netease:near", 1_950);

        var hit = fallback.select(session(song));
        assertNotNull(hit);
        assertEquals(nearest, hit.route().target());
        assertEquals("second", hit.route().source());
    }

    @Test public void lxBridgeEncodesJsonQueryWithoutEscapingExistingPercentCodes() {
        var address = LxRuntime.scriptRequestAddress("https://example.test/api?fmt=json&data={\"id\":\"a%2Fb\"}");
        assertEquals("fmt=json&data=%7B%22id%22:%22a%2Fb%22%7D", address.getRawQuery());
        assertEquals("fmt=json&data={\"id\":\"a/b\"}", address.getQuery());
        assertThrows(IllegalArgumentException.class, () -> LxRuntime.scriptRequestAddress(
                "https://example.test/api?data={\"id\":1}#fragment"));
    }

    @Test public void replacesPreviewWithFullTrackIncludingCatalogFlaggedSongs() throws Exception {
        Catalog.Track song = track("Test Song", "Composer", "kuwo:vip", FULL);
        fixture.direct = 11_000;
        fixture.scripts.put("first:kuwo:vip", FULL);
        var hit = fallback.select(session(song));
        assertEquals(PlaybackFallback.Tier.SAME_PLATFORM, hit.route().tier());
        assertEquals(FULL, hit.media().flac().totalSamples() * 1_000 / hit.media().flac().sampleRate());
        var flagged = track("Test Song", "Composer", "restricted:kuwo:vip", FULL);
        assertTrue(fallback.canRecover(flagged));
        fixture.calls.clear();
        assertEquals(PlaybackFallback.Tier.SAME_PLATFORM, fallback.select(session(flagged)).route().tier());
        assertEquals(List.of("first:kuwo:vip"), fixture.streamCalls());
        MediaProbe.verifyDuration(FULL, FULL * 85 / 100);
        assertThrows(Catalog.Restricted.class, () -> MediaProbe.verifyDuration(FULL, FULL * 85 / 100 - 1));
    }

    @Test public void cachesDefinitivelyUnavailableTracksForOneDay() throws Exception {
        Catalog.Track song = track("Gone Song", "Composer", "kuwo:removed", FULL);
        var initial = session(song);
        assertNull(fallback.select(initial));
        assertTrue(fallback.rememberUnavailable(initial));
        assertTrue(fallback.unavailable(song));
        int requests = fixture.calls.size();
        assertNull(fallback.select(session(song)));
        assertEquals(requests, fixture.calls.size());
        var store = context.getSharedPreferences("playback_fallback", Context.MODE_PRIVATE);
        String entry = store.getString("missing:kuwo:removed", "");
        int separator = entry.indexOf(':');
        long expires = Long.parseLong(entry.substring(0, separator));
        assertTrue(Math.abs(expires - System.currentTimeMillis() - TimeUnit.HOURS.toMillis(24)) < 10_000);
        store.edit().putString("missing:kuwo:removed", "0" + entry.substring(separator)).apply();
        assertFalse(fallback.unavailable(song));
        assertNull(fallback.select(session(song)));
        assertTrue(fixture.calls.size() > requests);
    }

    @Test public void timesOutOneStepAndRecoversWithoutNegativeCachingNetworkFailures() throws Exception {
        var song = track("Test Song", "Composer", "kuwo:timeout", FULL);
        fixture.delay = 10_000;
        fixture.scripts.put("first:kuwo:timeout", FULL);
        long start = System.nanoTime();
        var hit = fallback.select(session(song));
        assertEquals(PlaybackFallback.Tier.SAME_PLATFORM, hit.route().tier());
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 4_000);
        fixture.delay = 0;
        fixture.error = new IOException("Temporary network failure");
        fixture.scripts.clear();
        var next = session(song);
        assertNull(fallback.select(next));
        assertFalse(fallback.rememberUnavailable(next));
    }

    @Test public void streamRejectionAdvancesTheChainAndRefreshesAnExpiredCachedLink() throws Exception {
        var song = track("Test Song", "Composer", "kuwo:stream", FULL);
        fixture.direct = FULL;
        fixture.scripts.put("first:kuwo:stream", FULL);
        var initial = session(song);
        var direct = fallback.select(initial);
        assertEquals(PlaybackFallback.Tier.DIRECT, direct.route().tier());
        fallback.failed(initial, direct);
        var lx = fallback.select(initial);
        assertEquals(PlaybackFallback.Tier.SAME_PLATFORM, lx.route().tier());
        fallback.succeeded(initial, lx);
        fixture.direct = 0;
        var repeat = session(song);
        assertSame(lx, fallback.select(repeat));
        fallback.failed(repeat, lx);
        fixture.link = "https://example.test/refreshed.flac";
        assertEquals(fixture.link, fallback.select(repeat).media().address());
        for (int status : new int[] {403, 404}) {
            assertThrows(Catalog.Restricted.class, () -> MediaProbe.checkStatus(status));
        }
    }

    @Test public void probesRangeAndRejectsActualHttpErrorsAndClipLength() throws Exception {
        var range = new AtomicReference<String>();
        byte[] preview = flacHeader(11_000);
        try (var server = new ServerSocket()) {
            server.bind(new InetSocketAddress("127.0.0.1", 0));
            server.setSoTimeout(3_000);
            var responses = executor.submit(() -> {
                for (int i = 0; i < 3; i++) {
                    try (var client = server.accept()) {
                        client.setSoTimeout(3_000);
                        var request = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII));
                        String endpoint = request.readLine().split(" ")[1];
                        for (String line; (line = request.readLine()) != null && !line.isEmpty();) {
                            if (endpoint.equals("/preview") && line.regionMatches(true, 0, "Range:", 0, 6)) {
                                range.set(line.substring(6).trim());
                            }
                        }
                        var response = client.getOutputStream();
                        String headers = switch (endpoint) {
                            case "/preview" -> "206 Partial Content\r\nContent-Range: bytes 0-41/42\r\n"
                                    + "Content-Type: audio/flac\r\nContent-Length: 42";
                            case "/forbidden" -> "403 Forbidden\r\nContent-Length: 0";
                            default -> "404 Not Found\r\nContent-Length: 0";
                        };
                        response.write(("HTTP/1.1 " + headers + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                        if (endpoint.equals("/preview")) response.write(preview);
                    }
                }
                return null;
            });
            var song = track("Test Song", "Composer", "kuwo:probe", FULL);
            String base = "http://127.0.0.1:" + server.getLocalPort();
            var probe = Catalog.Quality.BEST.check(new Catalog.Media(song, base + "/preview", "audio/flac", 0));
            assertEquals("bytes=0-41", range.get());
            assertThrows(Catalog.Restricted.class, () -> MediaProbe.verify(probe, FULL));
            for (String endpoint : List.of("/forbidden", "/missing")) {
                var failed = new Catalog.Media(song, base + endpoint, "audio/mpeg", 128);
                assertThrows(Catalog.Restricted.class, () -> MediaProbe.verify(failed, FULL));
            }
            responses.get(3, TimeUnit.SECONDS);
        }
    }

    @Test public void playbackServiceRejectsShortPreparedMediaAndStartsFullReplacement() throws Exception {
        var controller = Robolectric.buildService(PlaybackService.class).create();
        try {
            var service = controller.get();
            var resolver = PlaybackService.class.getDeclaredField("fallback");
            resolver.setAccessible(true);
            resolver.set(service, fallback);
            var song = track("Test Song", "Composer", "kuwo:actual", FULL);
            var recording = new Catalog.Song(List.of(song));
            fixture.direct = FULL;
            fixture.directLink = "https://example.test/trial.flac";
            fixture.scripts.put("first:kuwo:actual", FULL);
            var headers = Map.of("User-Agent", Catalog.AUDIO_USER_AGENT);
            ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(service, Uri.parse(fixture.directLink), headers),
                    new ShadowMediaPlayer.MediaInfo(11_000, 0));
            ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(service, Uri.parse(STREAM), headers),
                    new ShadowMediaPlayer.MediaInfo((int) FULL, 0));

            var latest = new AtomicReference<PlaybackService.Snapshot>();
            service.observe(latest::set);
            service.play(List.of(recording), 0, PlaybackOrder.Mode.SEQUENTIAL);
            await(() -> latest.get().state() == PlaybackState.STATE_PLAYING);
            assertEquals(FULL, latest.get().duration());
            assertEquals("first", service.replacementSource(recording));
            assertEquals(List.of("direct:kuwo:actual", "first:kuwo:actual"), fixture.streamCalls());
        } finally { controller.destroy(); }
    }

    @Test public void showsShortToastWhenCrossPlatformAudioStartsAndOnlyOnceOnResume() throws Exception {
        install();
        var controller = Robolectric.buildService(PlaybackService.class).create();
        try {
            var service = controller.get();
            var resolver = PlaybackService.class.getDeclaredField("fallback");
            resolver.setAccessible(true);
            resolver.set(service, fallback);
            var original = track("Test Song", "Composer", "restricted:netease:original", FULL);
            var alternate = track("Test Song", "Composer", "kuwo:alternate", FULL);
            fixture.matches.put(ChineseSources.KUWO, List.of(alternate));
            fixture.directDurations.put(alternate.audio(), FULL);
            var headers = Map.of("User-Agent", Catalog.AUDIO_USER_AGENT);
            ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(service, Uri.parse(STREAM), headers),
                    new ShadowMediaPlayer.MediaInfo((int) FULL, 0));

            var recording = new Catalog.Song(List.of(original));
            var latest = new AtomicReference<PlaybackService.Snapshot>();
            service.observe(latest::set);
            service.play(List.of(recording), 0, PlaybackOrder.Mode.SEQUENTIAL);
            await(() -> latest.get().state() == PlaybackState.STATE_PLAYING);
            assertEquals("原音源不可用，已自动切换到酷我音乐音源", ShadowToast.getTextOfLatestToast());
            assertEquals(Toast.LENGTH_SHORT, ShadowToast.getLatestToast().getDuration());
            assertEquals(ChineseSources.KUWO, service.replacementSource(recording));
            ShadowToast.reset();
            service.toggle();
            service.toggle();
            assertNull(ShadowToast.getLatestToast());
        } finally { controller.destroy(); }
    }

    @Test public void demotesUnhealthySourcesAndKeepsManagerOrderForHealthySources() throws Exception {
        install(source("first", "kw", "flac"), source("second", "kw", "flac"), source("other", "kw", "flac"));
        for (int i = 0; i < 3; i++) {
            var song = track("Test Song", "Composer", "kuwo:" + i, FULL);
            fixture.scripts.put("second:" + song.audio(), FULL);
            var initial = session(song);
            var hit = fallback.select(initial);
            assertEquals("second", hit.route().source());
            fallback.succeeded(initial, hit);
        }
        assertEquals(new PlaybackFallback.Health(0, 3, true), fallback.health(sources.find("first")));
        assertEquals("second", session(track("Order", "Composer", "kuwo:order", FULL)).installed.get(0).id());
        sources.move(sources.find("other"), -1);
        assertEquals("other", session(track("Order", "Composer", "kuwo:order", FULL)).installed.get(0).id());
        var failed = track("Recover", "Composer", "kuwo:recover", FULL);
        fixture.scripts.put("first:kuwo:recover", FULL);
        var initial = session(failed);
        var hit = fallback.select(initial);
        assertEquals("first", hit.route().source());
        fallback.succeeded(initial, hit);
        assertFalse(fallback.health(sources.find("first")).abnormal());
    }

    private PlaybackFallback.Session session(Catalog.Track track) {
        return fallback.session(track, Catalog.Quality.BEST);
    }

    private void install(JSONObject... entries) {
        var list = new JSONArray();
        for (JSONObject entry : entries) list.put(entry);
        context.getSharedPreferences("lx_sources", Context.MODE_PRIVATE).edit()
                .putString("entries", list.toString()).apply();
    }

    private static JSONObject source(String id, String platform, String quality) throws Exception {
        return new JSONObject().put("id", id).put("name", id).put("url", "https://example.test/" + id)
                .put("platforms", new JSONObject().put(platform, new JSONArray().put(quality)));
    }

    private static Catalog.Track track(String title, String artist, String ref, long duration) {
        String platform = ref.contains("netease:") ? ChineseSources.NETEASE
                : ref.contains("qq:") ? ChineseSources.QQ
                : ref.contains("kugou:") ? ChineseSources.KUGOU : ChineseSources.KUWO;
        return new Catalog.Track(title, artist, platform, ref, "audio/flac", "", duration);
    }

    private static byte[] flacHeader(long duration) {
        byte[] header = new byte[42];
        header[0] = 'f';
        header[1] = 'L';
        header[2] = 'a';
        header[3] = 'C';
        header[7] = 34;
        long info = (44_100L << 44) | (1L << 41) | (15L << 36) | (44_100 * duration / 1_000);
        for (int i = 25; i >= 18; i--, info >>= 8) header[i] = (byte) info;
        return header;
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (System.nanoTime() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            if (condition.getAsBoolean()) return;
            Thread.sleep(10);
        }
        assertTrue("Playback did not reach its expected state", condition.getAsBoolean());
    }

    private static final class Fixture implements PlaybackFallback.Access {
        final List<String> calls = Collections.synchronizedList(new ArrayList<>());
        final Map<String, Long> scripts = new HashMap<>();
        final Map<String, Long> directDurations = new HashMap<>();
        final Map<String, List<Catalog.Track>> matches = new HashMap<>();
        final Map<String, Integer> minimumBudget = new HashMap<>();
        long direct;
        long delay;
        String link = STREAM;
        String directLink = STREAM;
        IOException error;

        @Override public Catalog.Media direct(Catalog.Track track, Catalog.Quality quality) throws Exception {
            calls.add("direct:" + track.audio());
            if (delay > 0) Thread.sleep(delay);
            if (error != null) throw error;
            return media(track, directDurations.getOrDefault(track.audio(), direct), directLink);
        }

        @Override public Catalog.Media lx(LxSources.Source source, Catalog.Track track, Catalog.Quality quality,
                                           String rejected) throws Exception {
            String key = source.id() + ":" + LxSources.upstream(track);
            calls.add(key);
            if (PlaybackFallback.remainingNetworkTime() < minimumBudget.getOrDefault(key, 0)) {
                throw new java.net.SocketTimeoutException();
            }
            if (link.equals(rejected)) return null;
            return media(track, scripts.getOrDefault(key, 0L), link);
        }

        @Override public Catalog.Page<Catalog.Track> search(String platform, String query) {
            calls.add("search:" + platform);
            return new Catalog.Page<>(matches.getOrDefault(platform, List.of()), false);
        }

        List<String> streamCalls() {
            return calls.stream().filter(call -> !call.startsWith("search:")).collect(java.util.stream.Collectors.toList());
        }

        private static Catalog.Media media(Catalog.Track track, long duration, String address) throws IOException {
            if (duration <= 0) throw new Catalog.Restricted();
            int hertz = 44_100;
            var media = new Catalog.Media(track, address, "audio/flac", 0,
                    new FlacInfo(hertz, 16, 2, duration * hertz / 1_000));
            MediaProbe.verify(media, track.duration());
            return media;
        }
    }
}
