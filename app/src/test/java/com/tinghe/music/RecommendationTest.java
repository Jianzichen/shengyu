package com.tinghe.music;

import android.content.Context;
import android.content.SharedPreferences;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class RecommendationTest {

    private static Catalog.Song song(String title, String artist, String id) {
        Catalog.Track track = new Catalog.Track(title, artist, ChineseSources.NETEASE,
                "netease:" + id, "audio/mpeg", "", 220_000L, "");
        return new Catalog.Song(Collections.singletonList(track));
    }

    @Test
    public void tasteProfileWeightsDecayAndNoiseFreeTelemetry() {
        Context ctx = RuntimeEnvironment.getApplication();
        SharedPreferences prefs = ctx.getSharedPreferences("taste_test_1", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();

        TasteProfileStore store = new TasteProfileStore(prefs);
        Catalog.Song s1 = song("流沙", "陶喆", "1");
        Catalog.Song s2 = song("普通朋友", "陶喆", "2");

        // Completed listen (+2.5 artist)
        store.recordListen(s1, 180_000L, 220_000L, false, false, false, false);
        assertTrue(store.artistScore("陶喆") >= 2.4);

        // Error or seeked short listen must NOT penalize
        double before = store.artistScore("陶喆");
        store.recordListen(s2, 5_000L, 220_000L, true, true, false, false);
        store.recordListen(s2, 5_000L, 220_000L, true, false, true, false);
        assertEquals(before, store.artistScore("陶喆"), 0.05);

        // Genuine manual quick skip (<25s, not seeked, no error) penalizes
        store.recordListen(s2, 8_000L, 220_000L, true, false, false, false);
        assertTrue(store.artistScore("陶喆") < before);

        // 14-day half-life decay check
        long t0 = 1_700_000_000_000L;
        long fourteenDays = 14L * 24L * 3600L * 1000L;
        assertEquals(5.0, TasteProfileStore.decayed(10.0, t0, t0 + fourteenDays), 0.01);
    }

    @Test
    public void tasteProfileTwoLevelDislikeAndBackupRoundTrip() throws Exception {
        Context ctx = RuntimeEnvironment.getApplication();
        SharedPreferences p1 = ctx.getSharedPreferences("taste_bk_1", Context.MODE_PRIVATE);
        p1.edit().clear().commit();

        TasteProfileStore src = new TasteProfileStore(p1);
        Catalog.Song liked = song("晴天", "周杰伦", "10");
        Catalog.Song hatedSong = song("某首冷门歌", "周杰伦", "11");
        Catalog.Song hatedArtistSong = song("神曲", "口水歌手", "12");

        src.recordFavorite(liked);
        src.dislikeSong(hatedSong);
        src.dislikeArtist("口水歌手");

        assertFalse(src.isSongDisliked(liked));
        assertTrue(src.isSongDisliked(hatedSong));
        assertTrue(src.isSongDisliked(hatedArtistSong));
        assertTrue(src.isArtistDisliked("口水歌手"));

        // Backup round-trip
        String json = BackupManager.exportJson(ctx, Collections.emptyList(), null, null, src);
        SharedPreferences p2 = ctx.getSharedPreferences("taste_bk_2", Context.MODE_PRIVATE);
        p2.edit().clear().commit();
        TasteProfileStore dst = new TasteProfileStore(p2);
        BackupManager.importJson(ctx, json, new ArrayList<>(), null, null, dst);

        assertTrue(dst.isSongDisliked(hatedSong));
        assertTrue(dst.isArtistDisliked("口水歌手"));
        assertTrue(dst.artistScore("周杰伦") > 0.0);

        // Undo dislike
        dst.removeDislikedArtist("口水歌手");
        assertFalse(dst.isArtistDisliked("口水歌手"));
    }

    @Test
    public void recommendationEngineFiltersNoiseAndEnforcesDiversity() {
        Context ctx = RuntimeEnvironment.getApplication();
        SharedPreferences prefs = ctx.getSharedPreferences("rec_rerank_test", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        TasteProfileStore profile = new TasteProfileStore(prefs);
        profile.dislikeArtist("屏蔽艺人");

        assertTrue(RecommendationEngine.isNoisyVersion("晴天 (伴奏)", false));
        assertTrue(RecommendationEngine.isNoisyVersion("夜曲 DJ版", false));
        assertFalse(RecommendationEngine.isNoisyVersion("晴天", false));

        List<RecommendationEngine.Candidate> raw = new ArrayList<>();
        // 6 songs by same artist A -> capped at 3, non-adjacent where possible
        for (int i = 1; i <= 6; i++) {
            raw.add(new RecommendationEngine.Candidate(song("歌A" + i, "歌手A", "a" + i), "因为你常听 歌手A", 5.0 - i * 0.1));
        }
        // 4 songs by artist B
        for (int i = 1; i <= 4; i++) {
            raw.add(new RecommendationEngine.Candidate(song("歌B" + i, "歌手B", "b" + i), "风格相似", 4.8 - i * 0.1));
        }
        // Noisy + disliked + excluded
        raw.add(new RecommendationEngine.Candidate(song("歌C (伴奏)", "歌手C", "c1"), "探索", 9.0));
        raw.add(new RecommendationEngine.Candidate(song("屏蔽曲", "屏蔽艺人", "d1"), "探索", 9.0));
        Catalog.Song recentPlayed = song("刚听过", "歌手E", "e1");
        raw.add(new RecommendationEngine.Candidate(recentPlayed, "探索", 9.0));

        Set<String> exclude = new HashSet<>();
        exclude.add(TasteProfileStore.songKey(recentPlayed));

        RecommendationEngine.DailyResult res = RecommendationEngine.rerank(
                raw, profile, exclude, 6, 5, System.currentTimeMillis());

        assertEquals(6, res.mainList().size());
        int countA = 0, countB = 0;
        String prevArtist = "";
        for (RecommendationEngine.RecommendedSong item : res.mainList()) {
            String artist = item.song().first().artist();
            assertFalse("Noisy version must be filtered", item.song().first().title().contains("伴奏"));
            assertFalse("Disliked artist must be filtered", "屏蔽艺人".equals(artist));
            assertFalse("Recent played must be excluded", "刚听过".equals(item.song().first().title()));
            if ("歌手A".equals(artist)) countA++;
            if ("歌手B".equals(artist)) countB++;
            assertFalse("Adjacent songs should not share artist when alternatives exist", artist.equals(prevArtist));
            prevArtist = artist;
        }
        assertTrue("Max 3 songs per artist", countA <= 3 && countB <= 3);
        assertFalse("Reserve pool should contain leftovers for instant replacement", res.reservePool().isEmpty());
    }

    @Test
    public void playbackOrderAppendAndRemainingCount() {
        PlaybackOrder order = new PlaybackOrder();
        order.reset(3, 0, PlaybackOrder.Mode.SEQUENTIAL);
        assertEquals(2, order.remainingAfter(0));
        assertEquals(0, order.remainingAfter(2));
        order.onAppend(3);
        order.onAppend(4);
        assertEquals(2, order.remainingAfter(2));
        assertEquals(Arrays.asList(0, 1, 2, 3, 4), order.indices());
    }
}
