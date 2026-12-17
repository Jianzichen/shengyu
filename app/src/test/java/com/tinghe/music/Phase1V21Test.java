package com.tinghe.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.view.MotionEvent;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class Phase1V21Test {

    private static Catalog.Song song(String title, String artist, String id) {
        Catalog.Track track = new Catalog.Track(title, artist, ChineseSources.NETEASE,
                "netease:" + id, "audio/mpeg", "", 210_000L, "");
        return new Catalog.Song(Collections.singletonList(track));
    }

    @Test
    public void playbackOrderInsertMoveRemoveSequential() {
        PlaybackOrder order = new PlaybackOrder();
        order.reset(3, 0, PlaybackOrder.Mode.SEQUENTIAL);
        assertEquals(Arrays.asList(0, 1, 2), order.indices());

        // Insert new song at queue index 1 (after current 0)
        order.onInsertAfter(0, 1);
        assertEquals(Arrays.asList(0, 1, 2, 3), order.indices());

        // Move queue index 3 to be next after current 0
        order.onMoveNext(0, 3);
        assertEquals(Arrays.asList(0, 3, 1, 2), order.indices());

        // Remove queue index 1 -> indices > 1 shift down by 1
        order.onRemove(1);
        assertEquals(Arrays.asList(0, 2, 1), order.indices());

        order.clear();
        assertTrue(order.indices().isEmpty());
    }

    @Test
    public void playbackOrderInsertAndMoveInShuffle() {
        PlaybackOrder order = new PlaybackOrder();
        order.reset(4, 2, PlaybackOrder.Mode.SHUFFLE);
        assertEquals(Integer.valueOf(2), order.indices().get(0));

        // Insert at index 3 (right after 2 in queue list)
        order.onInsertAfter(2, 3);
        assertEquals(5, order.indices().size());
        assertEquals(Integer.valueOf(2), order.indices().get(0));
        assertEquals(Integer.valueOf(3), order.indices().get(1));

        // Move index 0 to be next after 2
        order.onMoveNext(2, 0);
        assertEquals(Integer.valueOf(2), order.indices().get(0));
        assertEquals(Integer.valueOf(0), order.indices().get(1));
    }

    @Test
    public void backupExportAndFullRestoreRoundTrip() throws Exception {
        Context ctx = RuntimeEnvironment.getApplication();
        SharedPreferences prefs = ctx.getSharedPreferences("backup_test_src", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();

        List<Catalog.Song> favs = new ArrayList<>();
        favs.add(song("晴天", "周杰伦", "101"));
        favs.add(song("夜曲", "周杰伦", "102"));

        PlaylistLibrary lib = new PlaylistLibrary(prefs);
        PlaylistLibrary.Playlist p1 = lib.create("深夜听歌");
        lib.add(p1, song("稻香", "周杰伦", "103"));
        lib.add(p1, song("七里香", "周杰伦", "104"));

        SavedRemotePlaylists remote = new SavedRemotePlaylists(prefs);
        remote.toggle(new RemotePlaylists.Listing(ChineseSources.NETEASE, "pl_99", "华语精选", "https://img/a.jpg", 30));

        SourcePreferences.applyBackup(ctx,
                Arrays.asList(ChineseSources.QQ, ChineseSources.NETEASE, ChineseSources.KUWO, ChineseSources.KUGOU),
                new LinkedHashSet<>(Collections.singletonList(ChineseSources.KUGOU)));
        QualityPreferences.setWifiLevel(ctx, QualityPreferences.Level.LOSSLESS);
        QualityPreferences.setCellularLevel(ctx, QualityPreferences.Level.STANDARD);

        String json = BackupManager.exportJson(ctx, favs, lib, remote);

        // Simulate fresh install / wiped state
        SharedPreferences freshPrefs = ctx.getSharedPreferences("backup_test_dst", Context.MODE_PRIVATE);
        freshPrefs.edit().clear().commit();
        SourcePreferences.applyBackup(ctx, ChineseSources.PLATFORMS, Collections.emptySet());
        QualityPreferences.setWifiLevel(ctx, QualityPreferences.Level.HIGH);
        QualityPreferences.setCellularLevel(ctx, QualityPreferences.Level.HIGH);

        List<Catalog.Song> restoredFavs = new ArrayList<>();
        PlaylistLibrary restoredLib = new PlaylistLibrary(freshPrefs);
        SavedRemotePlaylists restoredRemote = new SavedRemotePlaylists(freshPrefs);

        BackupManager.RestoreResult res = BackupManager.importJson(ctx, json, restoredFavs, restoredLib, restoredRemote);
        assertEquals(2, res.favoritesAdded());
        assertEquals(1, res.playlistsAdded());
        assertEquals(2, res.playlistSongsAdded());
        assertEquals(1, res.remotePlaylistsAdded());
        assertTrue(res.preferencesRestored());

        assertEquals(2, restoredFavs.size());
        assertEquals("晴天", restoredFavs.get(0).first().title());
        assertEquals(1, restoredLib.all().size());
        assertEquals("深夜听歌", restoredLib.all().get(0).name());
        assertEquals(2, restoredLib.all().get(0).songs().size());
        assertEquals(1, restoredRemote.all().size());
        assertEquals(ChineseSources.QQ, SourcePreferences.orderedPlatforms(ctx).get(0));
        assertFalse(SourcePreferences.isEnabled(ctx, ChineseSources.KUGOU));
        assertEquals(QualityPreferences.Level.LOSSLESS, QualityPreferences.wifiLevel(ctx));
        assertEquals(QualityPreferences.Level.STANDARD, QualityPreferences.cellularLevel(ctx));

        // Second import is idempotent (no duplicates)
        BackupManager.RestoreResult res2 = BackupManager.importJson(ctx, json, restoredFavs, restoredLib, restoredRemote);
        assertEquals(0, res2.favoritesAdded());
        assertEquals(0, res2.playlistsAdded());
        assertEquals(0, res2.playlistSongsAdded());
        assertEquals(0, res2.remotePlaylistsAdded());
    }

    @Test
    public void lyricsViewTapSeeksDirectlyWithoutReturningToCover() {
        Context ctx = RuntimeEnvironment.getApplication();
        LyricsView view = new LyricsView(ctx);
        view.layout(0, 0, 1080, 1200);

        Lyrics.Document doc = new Lyrics.Document(Arrays.asList(
                new Lyrics.Line(5_000L, "第一句歌词", ""),
                new Lyrics.Line(12_500L, "第二句歌词", ""),
                new Lyrics.Line(20_000L, "第三句歌词", "")
        ), true);
        view.setDocument(doc, 5_000L);

        AtomicBoolean tappedCover = new AtomicBoolean(false);
        AtomicLong seekedTo = new AtomicLong(-1L);
        view.setOnTapListener(() -> tappedCover.set(true));
        view.setOnSeekListener(seekedTo::set);

        // Tap near the center (active line 0 at height * 0.38 = 456)
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 200f, 456f, 0);
        MotionEvent up = MotionEvent.obtain(now, now + 40, MotionEvent.ACTION_UP, 200f, 456f, 0);
        view.onTouchEvent(down);
        view.onTouchEvent(up);
        down.recycle();
        up.recycle();

        assertFalse("Tapping synced lyric line must not exit to cover", tappedCover.get());
        assertEquals(5_000L, seekedTo.get());
    }
}
