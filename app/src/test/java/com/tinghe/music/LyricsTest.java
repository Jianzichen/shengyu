package com.tinghe.music;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
public class LyricsTest {

    @Test
    public void parsesStandardMultiTimestampLrcAndTranslation() {
        String lrc = "[ti:海屿你]\n[offset:0]\n[00:10.50]第一句歌词\n[00:20.00][01:05.25]副歌重复句\n";
        String trans = "[00:10.50]First line\n[01:05.25]Chorus repeat\n";
        Lyrics.Document doc = Lyrics.parseLrc(lrc, trans);
        assertTrue(doc.synced());
        assertEquals(3, doc.lines().size());
        assertEquals(10_500L, doc.lines().get(0).timeMs());
        assertEquals("第一句歌词", doc.lines().get(0).text());
        assertEquals("First line", doc.lines().get(0).translation());
        assertEquals(20_000L, doc.lines().get(1).timeMs());
        assertEquals(65_250L, doc.lines().get(2).timeMs());
        assertEquals("Chorus repeat", doc.lines().get(2).translation());

        assertEquals(0, Lyrics.activeIndex(doc, 12_000L));
        assertEquals(1, Lyrics.activeIndex(doc, 30_000L));
        assertEquals(2, Lyrics.activeIndex(doc, 70_000L));
    }

    @Test
    public void parsesPlainUnsyncedLyricsAndKuwoList() throws Exception {
        Lyrics.Document plain = Lyrics.parseLrc("第一行\n第二行", "");
        assertFalse(plain.synced());
        assertEquals(2, plain.lines().size());

        JSONArray kuwo = new JSONArray()
                .put(new JSONObject().put("time", "12.34").put("lineLyric", "来人间走个过场"))
                .put(new JSONObject().put("time", "25.00").put("lineLyric", "第二句"));
        Lyrics.Document kwDoc = Lyrics.parseKuwoLrcList(kuwo);
        assertTrue(kwDoc.synced());
        assertEquals(2, kwDoc.lines().size());
        assertEquals(12_340L, kwDoc.lines().get(0).timeMs());
        assertEquals("来人间走个过场", kwDoc.lines().get(0).text());
    }
}
