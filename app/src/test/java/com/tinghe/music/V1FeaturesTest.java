package com.tinghe.music;

import android.content.Context;
import android.content.SharedPreferences;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

@Config(sdk = 34)
@RunWith(RobolectricTestRunner.class)
public class V1FeaturesTest {

    @Test public void playHistoryRecordsDeduplicatesAndClears() {
        Context ctx = RuntimeEnvironment.getApplication();
        SharedPreferences prefs = ctx.getSharedPreferences("test_history", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        PlayHistoryStore store = new PlayHistoryStore(prefs);
        Catalog.Song s1 = new Catalog.Song(Collections.singletonList(
                new Catalog.Track("Song A", "Artist 1", ChineseSources.QQ, "qq:1", "audio/mpeg", "", 180_000)));
        Catalog.Song s2 = new Catalog.Song(Collections.singletonList(
                new Catalog.Track("Song B", "Artist 2", ChineseSources.KUWO, "kuwo:2", "audio/mpeg", "", 200_000)));

        store.record(s1);
        store.record(s2);
        assertEquals(2, store.all().size());
        assertEquals("Song B", store.all().get(0).first().title());

        store.record(s1);
        assertEquals(2, store.all().size());
        assertEquals("Song A", store.all().get(0).first().title());

        PlayHistoryStore reloaded = new PlayHistoryStore(prefs);
        assertEquals(2, reloaded.all().size());
        assertEquals("Song A", reloaded.all().get(0).first().title());

        reloaded.clear();
        assertTrue(reloaded.all().isEmpty());
    }

    @Test public void qualityPreferencesPersistAndRespectSonos() {
        Context ctx = RuntimeEnvironment.getApplication();
        QualityPreferences.setWifiLevel(ctx, QualityPreferences.Level.LOSSLESS);
        QualityPreferences.setCellularLevel(ctx, QualityPreferences.Level.STANDARD);

        assertEquals(QualityPreferences.Level.LOSSLESS, QualityPreferences.wifiLevel(ctx));
        assertEquals(QualityPreferences.Level.STANDARD, QualityPreferences.cellularLevel(ctx));
        assertEquals(Catalog.Quality.SONOS, QualityPreferences.resolveQuality(ctx, true));
        assertTrue(QualityPreferences.summary(ctx).contains("省流 128k"));
    }

    @Test public void audioDiskCacheTrimsOldestFilesByLru() throws Exception {
        Context ctx = RuntimeEnvironment.getApplication();
        File dir = new File(ctx.getCacheDir(), "lru_test_dir");
        dir.mkdirs();
        File f1 = new File(dir, "a.aud");
        File f2 = new File(dir, "b.aud");
        File f3 = new File(dir, "c.aud");
        writeBytes(f1, 2000, 1000L);
        writeBytes(f2, 2000, 2000L);
        writeBytes(f3, 2000, 3000L);

        AudioDiskCache.trim(dir, 4500L);
        assertFalse(f1.exists());
        assertTrue(f2.exists());
        assertTrue(f3.exists());
        f2.delete();
        f3.delete();
        dir.delete();
    }

    @Test public void remotePlaylistShareLinkParserRecognizesPlatforms() throws Exception {
        var wy = RemotePlaylists.parseShareLink("分享歌单 https://y.music.163.com/m/playlist?id=3778678&userid=1");
        assertEquals(ChineseSources.NETEASE, wy.platform());
        assertEquals("3778678", wy.id());

        var qq = RemotePlaylists.parseShareLink("https://y.qq.com/n/ryqq/playlist/7654321");
        assertEquals(ChineseSources.QQ, qq.platform());
        assertEquals("7654321", qq.id());

        var kw = RemotePlaylists.parseShareLink("https://www.kuwo.cn/playlist_detail/987654");
        assertEquals(ChineseSources.KUWO, kw.platform());
        assertEquals("987654", kw.id());

        assertThrows(IOException.class, () -> RemotePlaylists.parseShareLink("https://example.com/not-a-playlist"));
    }

    @Test public void lyricsOffsetShiftsActiveLineAndDetectsTranslation() {
        Lyrics.Document doc = new Lyrics.Document(List.of(
                new Lyrics.Line(1000L, "Hello", "你好"),
                new Lyrics.Line(5000L, "World", "世界")
        ), true);
        assertTrue(doc.hasTranslation());
        assertEquals(0, Lyrics.activeIndex(doc, 4000L, 0L));
        assertEquals(1, Lyrics.activeIndex(doc, 4000L, 1000L));
        assertEquals(0, Lyrics.activeIndex(doc, 5200L, -500L));
    }

    private static void writeBytes(File file, int size, long lastModified) throws IOException {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(new byte[size]);
        }
        file.setLastModified(lastModified);
    }
}
