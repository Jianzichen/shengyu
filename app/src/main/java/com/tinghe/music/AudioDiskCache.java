package com.tinghe.music;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Play-while-caching disk LRU store for resolved audio tracks.
 * Replaying cached tracks starts instantaneously with zero network traffic.
 */
final class AudioDiskCache {
    static final int[] LIMIT_OPTIONS_MB = {0, 500, 1024, 2048};
    private static final int DEFAULT_LIMIT_MB = 500;
    private static final String PREFS = "audio_cache_prefs";
    private static final String KEY_LIMIT_MB = "limit_mb";
    private static final String DIR_NAME = "audio_cache";
    private static final long MAX_SINGLE_FILE_BYTES = 120L * 1024 * 1024;
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor();
    private static final Set<String> IN_FLIGHT = ConcurrentHashMap.newKeySet();

    private AudioDiskCache() {}

    static String key(Catalog.Track track, Catalog.Quality quality) {
        if (track == null) return "";
        String ref = LxSources.upstream(track);
        if (ref.isEmpty()) ref = track.title() + "|" + track.artist();
        return sha256(ref + "|" + (quality == null ? "BEST" : quality.name()));
    }

    static int limitMb(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return prefs.getInt(KEY_LIMIT_MB, DEFAULT_LIMIT_MB);
    }

    static void setLimitMb(Context context, int mb) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putInt(KEY_LIMIT_MB, Math.max(0, mb)).apply();
        if (mb <= 0) {
            clear(context);
        } else {
            WRITER.execute(() -> trim(cacheDir(context), (long) mb * 1024L * 1024L));
        }
    }

    static String limitLabel(int mb) {
        if (mb <= 0) return "关闭";
        if (mb >= 1024) return (mb / 1024) + " GB";
        return mb + " MB";
    }

    static File lookup(Context context, String key) {
        if (context == null || key == null || key.isEmpty() || limitMb(context) <= 0) return null;
        File file = new File(cacheDir(context), key + ".aud");
        if (!file.isFile() || file.length() <= 1024) return null;
        file.setLastModified(System.currentTimeMillis());
        return file;
    }

    static void cacheAsync(Context context, String key, String url) {
        if (context == null || key == null || key.isEmpty() || url == null || url.isEmpty()) return;
        int limit = limitMb(context);
        if (limit <= 0) return;
        Context app = context.getApplicationContext();
        File target = new File(cacheDir(app), key + ".aud");
        if (target.isFile() && target.length() > 1024) return;
        if (!IN_FLIGHT.add(key)) return;
        WRITER.execute(() -> {
            File tmp = new File(cacheDir(app), key + ".tmp");
            HttpURLConnection conn = null;
            try {
                File dir = cacheDir(app);
                if (!dir.exists()) dir.mkdirs();
                conn = Catalog.connect(url);
                conn.setConnectTimeout(6_000);
                conn.setReadTimeout(12_000);
                int status = conn.getResponseCode();
                if (status != 200) return;
                long expected = conn.getContentLengthLong();
                if (expected > MAX_SINGLE_FILE_BYTES) return;
                long written = 0;
                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[32 * 1024];
                    int read;
                    while ((read = in.read(buf)) >= 0) {
                        written += read;
                        if (written > MAX_SINGLE_FILE_BYTES) {
                            tmp.delete();
                            return;
                        }
                        out.write(buf, 0, read);
                    }
                }
                if (written <= 1024 || (expected > 0 && written < expected * 95 / 100)) {
                    tmp.delete();
                    return;
                }
                if (target.exists()) target.delete();
                if (!tmp.renameTo(target)) tmp.delete();
                trim(dir, (long) limitMb(app) * 1024L * 1024L);
            } catch (Exception ignored) {
                tmp.delete();
            } finally {
                if (conn != null) conn.disconnect();
                IN_FLIGHT.remove(key);
            }
        });
    }

    static long usedBytes(Context context) {
        File dir = cacheDir(context);
        File[] files = dir.listFiles();
        if (files == null) return 0L;
        long total = 0L;
        for (File f : files) {
            if (f.isFile() && f.getName().endsWith(".aud")) total += f.length();
        }
        return total;
    }

    static void clear(Context context) {
        File dir = cacheDir(context);
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isFile()) f.delete();
        }
    }

    static String formatBytes(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
        return String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    static void trim(File dir, long maxBytes) {
        if (dir == null || !dir.isDirectory()) return;
        File[] files = dir.listFiles((d, name) -> name.endsWith(".aud"));
        if (files == null || files.length == 0) return;
        long total = 0L;
        for (File f : files) total += f.length();
        if (total <= maxBytes) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        for (File f : files) {
            if (total <= maxBytes) break;
            long len = f.length();
            if (f.delete()) total -= len;
        }
    }

    private static File cacheDir(Context context) {
        return new File(context.getCacheDir(), DIR_NAME);
    }

    private static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b & 0xff) >>> 4, 16))
                        .append(Character.forDigit(b & 15, 16));
            }
            return hex.toString();
        } catch (Exception fallback) {
            return Integer.toHexString(text.hashCode());
        }
    }
}
