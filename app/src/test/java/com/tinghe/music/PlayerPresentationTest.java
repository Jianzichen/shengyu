package com.tinghe.music;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.session.PlaybackState;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.SeekBar;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class PlayerPresentationTest {
    @Test @Config(qualifiers = "w320dp-h600dp")
    public void compactDayPlayer() throws Exception {
        player(320, 600, false);
    }

    @Test @Config(qualifiers = "w420dp-h890dp-night")
    public void tallNightPlayer() throws Exception {
        player(420, 890, true);
    }

    @Test @Config(qualifiers = "w640dp-h360dp-land")
    public void landscapePlayer() throws Exception {
        player(640, 360, false);
    }

    private void player(int width, int height, boolean checkArtworkSwitch) throws Exception {
        var serviceController = Robolectric.buildService(PlaybackService.class).create();
        var service = serviceController.get();
        var intent = new Intent(service, PlaybackService.class);
        Shadows.shadowOf(RuntimeEnvironment.getApplication())
                .setComponentNameAndServiceForBindService(intent.getComponent(), service.onBind(intent));
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        try {
            MainActivity activity = controller.get();
            var track = new Catalog.Track("海屿你", "马也_Crabbit", ChineseSources.NETEASE,
                    "netease:123", "audio/mpeg", "", 296_000);
            var song = new Catalog.Song(List.of(track));
            Bitmap cover = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
            cover.eraseColor(Color.rgb(171, 106, 70));
            Method notifyActivity = MainActivity.class.getDeclaredMethod("showPlayback", PlaybackService.Snapshot.class);
            notifyActivity.setAccessible(true);
            notifyActivity.invoke(activity, snapshot(song, PlaybackState.STATE_PLAYING, cover));
            Method openPlayer = MainActivity.class.getDeclaredMethod("showPlayer");
            openPlayer.setAccessible(true);
            openPlayer.invoke(activity);

            View root = (View) field(activity, "root");
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, width, height);
            assertTrue(root.getBackground() instanceof PlayerBackdrop);
            View art = (View) field(activity, "playerCover");
            assertTrue(art.getWidth() >= 90);
            assertEquals(art.getWidth(), art.getHeight());
            View identity = (View) field(activity, "playerIdentity");
            assertNotNull(find(identity, "收藏歌曲"));
            assertNotNull(find(identity, "添加到歌单"));
            assertNull(find((View) field(activity, "header"), "添加到歌单"));
            assertNotNull(find((View) field(activity, "header"), "选择播放设备"));

            SeekBar progress = (SeekBar) field(activity, "playerPosition");
            assertEquals(296_000, progress.getMax());
            assertEquals(82_300, progress.getProgress());
            View play = find(root, "暂停");
            assertNotNull(play);
            assertEquals(play.getWidth(), play.getHeight());
            for (String action : List.of("上一首", "下一首", "播放队列")) {
                View button = find((View) field(activity, "playerFooter"), action);
                assertNotNull(button);
                assertTrue(button.getWidth() >= 48 && button.getHeight() >= 48);
            }

            if (checkArtworkSwitch) {
                var backdrop = (PlayerBackdrop) root.getBackground();
                ImageView artwork = (ImageView) field(activity, "playerArt");
                assertEquals(1f, artwork.getAlpha(), 0f);
                notifyActivity.invoke(activity, snapshot(song, PlaybackState.STATE_PAUSED, cover));
                assertSame(backdrop, root.getBackground());
                var next = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
                next.eraseColor(Color.rgb(33, 95, 119));
                notifyActivity.invoke(activity, snapshot(song, PlaybackState.STATE_PLAYING, next));
                assertEquals(1f, artwork.getAlpha(), 0f);
                assertSame(next, ((android.graphics.drawable.BitmapDrawable) artwork.getDrawable()).getBitmap());
            }
        } finally {
            controller.pause().stop().destroy();
            serviceController.destroy();
        }
    }

    private static PlaybackService.Snapshot snapshot(Catalog.Song song, int state, Bitmap cover) {
        return new PlaybackService.Snapshot(song, song.first(), null, state, 82_300, 296_000,
                0, -1, "", "MP3 · 320 kbps", PlaybackOrder.Mode.SEQUENTIAL, true, true, cover);
    }

    private static Object field(Object object, String name) throws Exception {
        Field field = object.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(object);
    }

    private static View find(View view, String label) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (label.contentEquals(view.getContentDescription() == null ? "" : view.getContentDescription())) return view;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = find(group.getChildAt(i), label);
                if (match != null) return match;
            }
        }
        return null;
    }
}
