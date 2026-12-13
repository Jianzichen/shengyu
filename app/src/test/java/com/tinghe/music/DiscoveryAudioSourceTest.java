package com.tinghe.music;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

@Config(sdk = 34)
@RunWith(RobolectricTestRunner.class)
public class DiscoveryAudioSourceTest {
    @Test public void kuwoChartWithoutArtUsesSongDetailsAndRepairsCdnAddress() throws Exception {
        var row = new JSONObject().put("id", "651621673").put("name", "无奈的思绪")
                .put("artist", "嘉慧").put("song_duration", 156)
                .put("payInfo", new JSONObject().put("listen_fragment", "1"));
        Catalog.Track track = ChineseSources.kuwoTrack(row);
        assertTrue(track.restricted());
        assertEquals(new CoverArt.Thumbnail("", "kuwo:651621673"), CoverArt.Thumbnail.forSong(track));

        String path = "/star/albumcover/240/s4s70/51/3051602051.jpg";
        assertEquals("https://img1.kuwo.cn" + path, ChineseSources.artworkUrl("http://img1.kwcdn.kuwo.cn" + path));
        row.put("albumpic", "https://img1.kwcdn.kuwo.cn" + path);
        assertEquals(new CoverArt.Thumbnail("https://img1.kuwo.cn" + path, ""),
                CoverArt.Thumbnail.forSong(ChineseSources.kuwoTrack(row)));
    }

    @Test public void restrictedTracksArePresentedAsNormalClickableSongs() throws Exception {
        var serviceController = Robolectric.buildService(PlaybackService.class).create();
        var service = serviceController.get();
        var intent = new Intent(service, PlaybackService.class);
        Shadows.shadowOf(RuntimeEnvironment.getApplication())
                .setComponentNameAndServiceForBindService(intent.getComponent(), service.onBind(intent));
        var controller = Robolectric.buildActivity(MainActivity.class);
        try {
            MainActivity activity = controller.setup().get();
            var limited = new Catalog.Track("标记受限的歌", "歌手", ChineseSources.NETEASE,
                    "restricted:netease:123", "audio/mpeg", "", 156_000);
            var normal = new Catalog.Track("普通歌曲", "歌手", ChineseSources.NETEASE,
                    "netease:124", "audio/mpeg", "", 156_000);
            var render = MainActivity.class.getDeclaredMethod("songs", List.class);
            render.setAccessible(true);
            render.invoke(activity, List.of(new Catalog.Song(List.of(limited)), new Catalog.Song(List.of(normal))));

            View screen = activity.findViewById(android.R.id.content);
            TextView limitedTitle = (TextView) find(screen, limited.title());
            TextView normalTitle = (TextView) find(screen, normal.title());
            assertNotNull(limitedTitle);
            assertNotNull(normalTitle);
            assertEquals(normalTitle.getCurrentTextColor(), limitedTitle.getCurrentTextColor());
            View row = limitedTitle;
            while (!row.hasOnClickListeners() && row.getParent() instanceof View parent) row = parent;
            assertTrue(row.isEnabled());
            assertTrue(row.hasOnClickListeners());
        } finally {
            controller.destroy();
            serviceController.destroy();
        }
    }

    @Test public void installedScriptAppearsOnlyInSettings() throws Exception {
        String scriptName = "测试洛雪脚本";
        var source = new JSONObject().put("id", "script").put("name", scriptName)
                .put("url", "https://example.test/script.js").put("catalogVersion", 2)
                .put("platforms", new JSONObject().put("kw", new JSONArray().put("flac")));
        RuntimeEnvironment.getApplication().getSharedPreferences("lx_sources", Context.MODE_PRIVATE)
                .edit().putString("entries", new JSONArray().put(source).toString()).commit();

        var serviceController = Robolectric.buildService(PlaybackService.class).create();
        PlaybackService service = serviceController.get();
        var intent = new Intent(service, PlaybackService.class);
        Shadows.shadowOf(RuntimeEnvironment.getApplication())
                .setComponentNameAndServiceForBindService(intent.getComponent(), service.onBind(intent));
        var controller = Robolectric.buildActivity(MainActivity.class);
        try {
            MainActivity activity = controller.setup().get();
            View screen = activity.findViewById(android.R.id.content);
            assertNull(find(screen, scriptName));
            assertNull(find(screen, "添加第三方音源"));
            assertNull(find(screen, "＋"));

            assertNull(find(screen, "设置"));
            View mineTab = find(screen, "我的");
            assertNotNull(mineTab);
            while (!mineTab.isClickable() && mineTab.getParent() instanceof View parent) mineTab = parent;
            assertTrue(mineTab.performClick());

            View settings = find(screen, "设置");
            assertNotNull(settings);
            assertTrue(settings.performClick());
            View sourceLabel = find(screen, "洛雪自定义音源");
            assertNotNull(sourceLabel);
            View sourceRow = sourceLabel;
            while (!sourceRow.isClickable() && sourceRow.getParent() instanceof View parent) sourceRow = parent;
            assertTrue(sourceRow.performClick());
            var sheet = MainActivity.class.getDeclaredField("sheet");
            sheet.setAccessible(true);
            View manager = ((Dialog) sheet.get(activity)).getWindow().getDecorView();
            assertNotNull(find(manager, scriptName));
            assertNotNull(find(manager, "添加洛雪音源"));
        } finally {
            controller.destroy();
            serviceController.destroy();
        }
    }

    @Test public void discoveryPreviewsAndFullListsHaveSeparateNavigation() throws Exception {
        var serviceController = Robolectric.buildService(PlaybackService.class).create();
        var service = serviceController.get();
        var intent = new Intent(service, PlaybackService.class);
        Shadows.shadowOf(RuntimeEnvironment.getApplication())
                .setComponentNameAndServiceForBindService(intent.getComponent(), service.onBind(intent));
        var controller = Robolectric.buildActivity(MainActivity.class);
        try {
            MainActivity activity = controller.get();
            Charts.Chart home = Charts.PLATFORMS.get(0).charts().get(0);
            List<Charts.Entry> tracks = new ArrayList<>();
            for (int i = 1; i <= 15; i++) {
                Catalog.Track track = new Catalog.Track("榜单歌曲 " + i, "歌手", home.platform(),
                        "netease:" + i, "audio/mpeg", "", 100_000);
                tracks.add(new Charts.Entry(i, new Catalog.Song(List.of(track))));
            }
            Class<?> cacheType = nested("ChartCache");
            var cacheConstructor = cacheType.getDeclaredConstructor(List.class, long.class, int.class);
            cacheConstructor.setAccessible(true);
            var cache = cacheConstructor.newInstance(tracks, SystemClock.elapsedRealtime(), 0);
            activityMap(activity, "chartCache").put(home, cache);

            List<Charts.Listing> charts = new ArrayList<>();
            charts.add(new Charts.Listing(home, ""));
            List<RemotePlaylists.Listing> playlists = new ArrayList<>();
            for (int i = 1; i <= 8; i++) {
                var chart = new Charts.Chart(home.platform(), "其他榜单 " + i, "200" + i);
                charts.add(new Charts.Listing(chart, ""));
                activityMap(activity, "chartCache").put(chart, cache);
                playlists.add(new RemotePlaylists.Listing(home.platform(), "300" + i, "推荐歌单 " + i, "", 10));
            }
            for (String p : ChineseSources.PLATFORMS) {
                if (!p.equals(home.platform())) {
                    activityMap(activity, "chartDirectories").put(p, fixtureFeed(List.of()));
                    activityMap(activity, "recommendedPlaylists").put(p, fixtureFeed(List.of()));
                }
            }
            activityMap(activity, "chartDirectories").put(home.platform(), fixtureFeed(charts));
            activityMap(activity, "recommendedPlaylists").put(home.platform(), fixtureFeed(playlists));
            controller.setup();

            View screen = activity.findViewById(android.R.id.content);
            assertNull(find(screen, "刷新榜单"));
            assertNotNull(find(screen, "下拉刷新"));
            assertNotNull(find(screen, "榜单歌曲 10"));
            assertNull(find(screen, "榜单歌曲 11"));
            assertNotNull(find(screen, "其他榜单 6"));
            assertNull(find(screen, "其他榜单 7"));
            assertNotNull(find(screen, "推荐歌单 6"));
            assertNull(find(screen, "推荐歌单 7"));
            ViewGroup tile = (ViewGroup) find(screen, "其他榜单 1");
            tile.measure(View.MeasureSpec.makeMeasureSpec(125, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            View cover = tile.getChildAt(0);
            assertEquals(125, cover.getMeasuredWidth());
            assertEquals(125, cover.getMeasuredHeight());

            assertTrue(find(screen, "查看完整榜单").performClick());
            assertNotNull(find(screen, "榜单歌曲 15"));
            activity.onBackPressed();

            assertTrue(find(screen, "查看更多榜单").performClick());
            assertNotNull(find(screen, "其他榜单 8"));
            assertTrue(find(screen, "其他榜单 8").performClick());
            assertNotNull(find(screen, "榜单歌曲 15"));
            activity.onBackPressed();
            activity.onBackPressed();

            assertTrue(find(screen, "查看更多歌单").performClick());
            assertNotNull(find(screen, "推荐歌单 8"));
            activity.onBackPressed();
            assertNull(find(screen, "榜单歌曲 11"));
            assertNotNull(find(screen, "查看完整榜单"));
        } finally {
            controller.destroy();
            serviceController.destroy();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<Object, Object> activityMap(MainActivity activity, String field) throws Exception {
        var member = MainActivity.class.getDeclaredField(field);
        member.setAccessible(true);
        return (Map<Object, Object>) member.get(activity);
    }

    @SuppressWarnings("unchecked")
    private static Object fixtureFeed(List<?> items) throws Exception {
        var type = nested("DiscoveryFeed");
        var constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        var feed = constructor.newInstance();
        var rows = type.getDeclaredField("items");
        rows.setAccessible(true);
        ((List<Object>) rows.get(feed)).addAll(items);
        var next = type.getDeclaredField("nextPage");
        next.setAccessible(true);
        next.setInt(feed, 0);
        return feed;
    }

    private static Class<?> nested(String name) throws ClassNotFoundException {
        return Class.forName(MainActivity.class.getName() + "$" + name);
    }

    private static View find(View node, String text) {
        if (text.contentEquals(node.getContentDescription() == null ? "" : node.getContentDescription())
                || node instanceof TextView label && text.contentEquals(label.getText())) return node;
        if (node instanceof ViewGroup container) {
            for (int i = 0; i < container.getChildCount(); i++) {
                View match = find(container.getChildAt(i), text);
                if (match != null) return match;
            }
        }
        return null;
    }
}
