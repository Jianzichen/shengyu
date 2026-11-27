package com.tinghe.music;

import android.content.Context;
import android.content.SharedPreferences;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.List;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SearchAndProbeTest {
    @Test public void searchHistoryPersistsDeduplicatesRemovesAndClears() {
        SharedPreferences prefs = RuntimeEnvironment.getApplication()
                .getSharedPreferences("test_search_history", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SearchHistoryStore store = new SearchHistoryStore(prefs);
        store.record("晴天");
        store.record("陈奕迅");
        store.record("晴天");
        assertEquals(List.of("晴天", "陈奕迅"), store.all());

        store.remove("晴天");
        assertEquals(List.of("陈奕迅"), store.all());

        SearchHistoryStore reloaded = new SearchHistoryStore(prefs);
        assertEquals(List.of("陈奕迅"), reloaded.all());

        reloaded.clear();
        assertTrue(reloaded.all().isEmpty());
    }

    @Test(expected = Catalog.Restricted.class)
    public void probeRejects30sPreviewWhenExpectedDurationMissing() throws Exception {
        MediaProbe.verifyDuration(0, 30_000);
    }

    @Test public void probeAllowsFullTrackWhenExpectedDurationMissing() throws Exception {
        MediaProbe.verifyDuration(0, 240_000);
    }

    @Test public void savedRemotePlaylistsPersistsAndToggles() {
        SharedPreferences prefs = RuntimeEnvironment.getApplication()
                .getSharedPreferences("test_saved_remote_playlists", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SavedRemotePlaylists store = new SavedRemotePlaylists(prefs);
        RemotePlaylists.Listing item = new RemotePlaylists.Listing("网易云音乐", "9981", "深夜爵士", "", 32);
        assertFalse(store.contains(item));
        assertTrue(store.toggle(item));
        assertTrue(store.contains(item));

        SavedRemotePlaylists reloaded = new SavedRemotePlaylists(prefs);
        assertEquals(1, reloaded.all().size());
        assertEquals("深夜爵士", reloaded.all().get(0).title());

        assertFalse(reloaded.toggle(item));
        assertTrue(reloaded.all().isEmpty());
    }
}
