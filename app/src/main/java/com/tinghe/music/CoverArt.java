package com.tinghe.music;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.LinkedHashSet;

import org.json.JSONException;

final class CoverArt {
    private static final int MAX_DOWNLOAD = 4 * 1024 * 1024;
    private static final int MAX_EDGE = 768;
    private static final int THUMBNAIL_EDGE = 320;
    private static final LruCache<String, Bitmap> CACHE = new LruCache<>(16 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap bitmap) {
            return bitmap.getAllocationByteCount();
        }
    };
    private static final LruCache<String, String> DETAILS = new LruCache<>(100);

    private CoverArt() {}

    record Thumbnail(String url, String songRef) {
        static Thumbnail forSong(Catalog.Track track) {
            String url = ChineseSources.artworkUrl(track.artwork());
            String ref = LxSources.upstream(track);
            return new Thumbnail(url, url.isEmpty() && ref.matches("(?:kuwo|netease):[0-9]+") ? ref : "");
        }

        static Thumbnail forSong(Catalog.Song song) {
            for (Catalog.Track t : song.tracks()) {
                String url = ChineseSources.artworkUrl(t.artwork());
                if (!url.isEmpty()) return new Thumbnail(url, "");
            }
            return forSong(song.first());
        }
    }

    static Bitmap cachedThumbnail(Thumbnail request) {
        String address = thumbnailSource(request);
        return address == null ? null : cachedThumbnail(address);
    }

    static Bitmap loadThumbnail(Thumbnail request) throws IOException, JSONException {
        String address = thumbnailSource(request);
        if (address == null) address = ChineseSources.detailArtwork(request.songRef());
        if (address.isEmpty()) return null;
        Bitmap image = loadThumbnail(address);
        if (image != null && !request.songRef().isEmpty()) DETAILS.put(request.songRef(), address);
        return image;
    }

    private static String thumbnailSource(Thumbnail request) {
        return request.songRef().isEmpty() ? request.url() : DETAILS.get(request.songRef());
    }

    static Bitmap cachedThumbnail(String url) {
        Bitmap full = CACHE.get(url);
        return full == null ? CACHE.get(thumbnailKey(url)) : full;
    }

    static Bitmap loadThumbnail(String url) throws IOException {
        Bitmap cached = cachedThumbnail(url);
        if (cached != null) return cached;
        String address = thumbnailAddress(url);
        String key = thumbnailKey(url);
        if (!address.equals(url)) {
            try {
                Bitmap thumbnail = load(address, key, THUMBNAIL_EDGE);
                if (thumbnail != null) return thumbnail;
            } catch (IOException unavailable) {
                if (Thread.currentThread().isInterrupted()) throw unavailable;
            }
        }
        return load(url, key, THUMBNAIL_EDGE);
    }

    private static String thumbnailKey(String url) { return "thumb:" + url; }

    private static String thumbnailAddress(String url) {
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            if (host != null && host.endsWith(".music.126.net") && uri.getRawQuery() == null
                    && uri.getFragment() == null) {
                return url + "?param=" + THUMBNAIL_EDGE + "y" + THUMBNAIL_EDGE;
            }
        } catch (IllegalArgumentException invalid) {
            return url;
        }
        return url;
    }

    static Bitmap forSong(Catalog.Track track, Catalog.Track recording) {
        var attempted = new LinkedHashSet<String>();
        for (String address : new String[] {track.artwork(), recording.artwork()}) {
            Bitmap bitmap = tryCover(address, attempted);
            if (bitmap != null) return bitmap;
        }
        Bitmap bitmap = tryDetail(track, attempted);
        if (bitmap != null || track.audio().equals(recording.audio())) return bitmap;
        return tryDetail(recording, attempted);
    }

    private static Bitmap tryDetail(Catalog.Track track, LinkedHashSet<String> attempted) {
        try {
            String ref = LxSources.upstream(track);
            String address = DETAILS.get(ref);
            if (address == null) address = ChineseSources.detailArtwork(ref);
            Bitmap bitmap = tryCover(address, attempted);
            if (bitmap != null) DETAILS.put(ref, address);
            return bitmap;
        } catch (IOException | JSONException unavailable) {
            return null;
        }
    }

    private static Bitmap tryCover(String address, LinkedHashSet<String> attempted) {
        String url = ChineseSources.artworkUrl(address);
        if (url.isEmpty() || !attempted.add(url) || Thread.currentThread().isInterrupted()) return null;
        try { return load(url); }
        catch (IOException unavailable) { return null; }
    }

    static Bitmap load(String url) throws IOException {
        return load(url, url, MAX_EDGE);
    }

    private static Bitmap load(String address, String key, int edge) throws IOException {
        if (!address.startsWith("https://")) return null;
        Bitmap cached = CACHE.get(key);
        if (cached != null) return cached;
        HttpURLConnection request = Catalog.connect(address);
        request.setConnectTimeout(Math.min(request.getConnectTimeout(), 2_200));
        request.setReadTimeout(Math.min(request.getReadTimeout(), 2_600));
        byte[] data;
        try (var input = request.getInputStream(); var bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8_192];
            for (int size; (size = input.read(buffer)) != -1;) {
                if (bytes.size() + size > MAX_DOWNLOAD) throw new IOException("封面文件过大");
                bytes.write(buffer, 0, size);
            }
            data = bytes.toByteArray();
        } finally {
            request.disconnect();
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, options);
        if (options.outWidth <= 0 || options.outHeight <= 0) return null;
        options.inSampleSize = 1;
        int longest = Math.max(options.outWidth, options.outHeight);
        while (longest / options.inSampleSize > edge) options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length, options);
        if (bitmap != null) CACHE.put(key, bitmap);
        return bitmap;
    }
}
