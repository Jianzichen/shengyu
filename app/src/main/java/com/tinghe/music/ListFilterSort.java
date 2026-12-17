package com.tinghe.music;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Pure filter & sort utility for custom playlists and favorites.
 */
final class ListFilterSort {
    static final int SORT_DEFAULT = 0;
    static final int SORT_REVERSE = 1;
    static final int SORT_TITLE = 2;

    private ListFilterSort() {}

    static String sortLabel(int mode) {
        return switch (mode) {
            case SORT_REVERSE -> "倒序";
            case SORT_TITLE -> "按歌名";
            default -> "默认";
        };
    }

    static List<Catalog.Song> apply(List<Catalog.Song> source, String query, int sortMode) {
        if (source == null || source.isEmpty()) return Collections.emptyList();
        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<Catalog.Song> out = new ArrayList<>(source.size());
        for (Catalog.Song song : source) {
            if (song == null || song.tracks().isEmpty()) continue;
            if (!needle.isEmpty()) {
                Catalog.Track t = song.first();
                String title = t.title() == null ? "" : t.title().toLowerCase(Locale.ROOT);
                String artist = t.artist() == null ? "" : t.artist().toLowerCase(Locale.ROOT);
                if (!title.contains(needle) && !artist.contains(needle)) continue;
            }
            out.add(song);
        }
        if (sortMode == SORT_REVERSE) {
            Collections.reverse(out);
        } else if (sortMode == SORT_TITLE) {
            Collator collator = Collator.getInstance(Locale.CHINA);
            out.sort((a, b) -> collator.compare(a.first().title(), b.first().title()));
        }
        return out;
    }
}
