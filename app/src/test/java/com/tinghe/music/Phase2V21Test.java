package com.tinghe.music;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.view.View;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class Phase2V21Test {

    private static Catalog.Song song(String title, String artist, String id) {
        Catalog.Track track = new Catalog.Track(title, artist, ChineseSources.QQ,
                "qq:" + id, "audio/mpeg", "", 200_000L, "");
        return new Catalog.Song(Collections.singletonList(track));
    }

    @Test
    public void listFilterSortFiltersAndSortsAccurately() {
        List<Catalog.Song> all = Arrays.asList(
                song("青花瓷", "周杰伦", "1"),
                song("告白气球", "周杰伦", "2"),
                song("富士山下", "陈奕迅", "3"),
                song("十年", "陈奕迅", "4")
        );

        List<Catalog.Song> byArtist = ListFilterSort.apply(all, "陈奕迅", ListFilterSort.SORT_DEFAULT);
        assertEquals(2, byArtist.size());
        assertEquals("富士山下", byArtist.get(0).first().title());

        List<Catalog.Song> reversed = ListFilterSort.apply(all, "", ListFilterSort.SORT_REVERSE);
        assertEquals("十年", reversed.get(0).first().title());
        assertEquals("青花瓷", reversed.get(3).first().title());

        List<Catalog.Song> byTitle = ListFilterSort.apply(all, "周杰伦", ListFilterSort.SORT_TITLE);
        assertEquals(2, byTitle.size());
        assertEquals("告白气球", byTitle.get(0).first().title());
        assertEquals("青花瓷", byTitle.get(1).first().title());
    }

    @Test
    public void equalizerEnginePersistsPresetsAndCustomBands() {
        Context ctx = RuntimeEnvironment.getApplication();
        ctx.getSharedPreferences("equalizer_prefs", Context.MODE_PRIVATE).edit().clear().commit();

        EqualizerEngine eq = new EqualizerEngine(ctx);
        assertFalse(eq.isEnabled());
        assertEquals(EqualizerEngine.Preset.FLAT, eq.preset());

        eq.selectPreset(EqualizerEngine.Preset.BASS);
        assertTrue(eq.isEnabled());
        assertEquals(EqualizerEngine.Preset.BASS, eq.preset());
        assertEquals(650, eq.bassStrength());

        eq.setBandLevel(0, (short) 900);
        assertEquals(EqualizerEngine.Preset.CUSTOM, eq.preset());
        assertEquals(900, eq.bandLevels()[0]);

        // Reload from SharedPreferences
        EqualizerEngine reloaded = new EqualizerEngine(ctx);
        assertTrue(reloaded.isEnabled());
        assertEquals(EqualizerEngine.Preset.CUSTOM, reloaded.preset());
        assertEquals(900, reloaded.bandLevels()[0]);
        reloaded.release();
    }

    @Test
    public void formatAudioSpecFormatsFlacAndLossyMetadata() {
        Catalog.Track t = new Catalog.Track("Test", "Artist", ChineseSources.NETEASE,
                "netease:1", "audio/flac", "", 200_000L, "");
        FlacInfo flac = new FlacInfo(44_100, 16, 2, 8_820_000L);
        Catalog.Media lossless = new Catalog.Media(t, "https://example.com/a.flac", "audio/flac", 920, flac);
        String flacSpec = PlaybackService.formatAudioSpec(lossless, 0, 0);
        assertTrue(flacSpec.contains("FLAC"));
        assertTrue(flacSpec.contains("44.1 kHz"));
        assertTrue(flacSpec.contains("16-bit"));
        assertTrue(flacSpec.contains("920 kbps"));

        Catalog.Media mp3 = new Catalog.Media(t, "https://example.com/a.mp3", "audio/mpeg", 320, null);
        String mp3Spec = PlaybackService.formatAudioSpec(mp3, 44_100, 320);
        assertTrue(mp3Spec.contains("MP3"));
        assertTrue(mp3Spec.contains("44.1 kHz"));
        assertTrue(mp3Spec.contains("320 kbps"));
    }

    @Test
    public void playerBackdropAndShimmerDrawSafely() {
        Context ctx = RuntimeEnvironment.getApplication();
        PlayerBackdrop backdrop = new PlayerBackdrop(0xFF0D0E12, 0xFFEB4D42, true);
        backdrop.setBounds(new Rect(0, 0, 1080, 1920));
        backdrop.setPlaying(true);
        Bitmap canvasBmp = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(canvasBmp);
        backdrop.draw(canvas);
        backdrop.setVisible(false, false);

        ShimmerSkeletonView shimmer = new ShimmerSkeletonView(ctx, 4, true);
        shimmer.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.AT_MOST));
        assertTrue(shimmer.getMeasuredHeight() > 0);
        shimmer.layout(0, 0, 1080, shimmer.getMeasuredHeight());
        shimmer.draw(canvas);
        canvasBmp.recycle();
    }
}
