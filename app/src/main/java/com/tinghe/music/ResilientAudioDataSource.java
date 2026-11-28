package com.tinghe.music;

import android.media.MediaDataSource;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Chunked HTTP Range MediaDataSource with automatic reconnect & retry and
 * single-chunk background prefetch. Keeps local MediaPlayer playback resilient
 * against CDN TCP resets and lockscreen Wi-Fi/cellular handoffs.
 */
final class ResilientAudioDataSource extends MediaDataSource {
    static final int CHUNK_SIZE = 256 * 1024;
    private static final int MAX_CACHED_CHUNKS = 16; // ~4 MB in-memory LRU
    private static final int MAX_RETRIES = 4;
    private static final int CONNECT_TIMEOUT_MS = 8_000;
    private static final int READ_TIMEOUT_MS = 12_000;
    private static final long[] RETRY_BACKOFF_MS = {300L, 700L, 1_200L, 2_000L};

    interface ChunkFetcher {
        ChunkResult fetch(long start, long end) throws IOException;
    }

    record ChunkResult(byte[] data, long totalLength, boolean rangeSupported, int status) {}

    private final ChunkFetcher fetcher;
    private final long totalLength;
    private final Object cacheLock = new Object();
    private final Object fetchLock = new Object();
    private final LinkedHashMap<Integer, byte[]> cache = new LinkedHashMap<>(MAX_CACHED_CHUNKS + 2, 0.75f, true);
    private final ExecutorService prefetchExecutor = Executors.newSingleThreadExecutor();
    private volatile boolean closed;
    private volatile Future<?> prefetchTask;
    private volatile int prefetchChunk = -1;

    private ResilientAudioDataSource(ChunkFetcher fetcher, long totalLength, byte[] firstChunk) {
        this.fetcher = fetcher;
        this.totalLength = totalLength;
        putChunk(0, firstChunk);
    }

    /**
     * Probes the first chunk via HTTP Range. Returns null if the upstream server
     * does not support HTTP 206 byte ranges (caller should fall back to direct Uri).
     */
    static ResilientAudioDataSource open(String address) throws IOException {
        try {
            String host = java.net.URI.create(address).getHost();
            if (host == null || host.endsWith(".test")) return null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        ChunkResult first = fetchHttpRange(address, 0, CHUNK_SIZE - 1, 2_000, 3_000);
        if (!first.rangeSupported() || first.totalLength() <= 0 || first.data().length == 0) {
            return null;
        }
        ChunkFetcher httpFetcher = (start, end) -> fetchHttpRange(address, start, end, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        ResilientAudioDataSource source = new ResilientAudioDataSource(httpFetcher, first.totalLength(), first.data());
        source.schedulePrefetch(1);
        return source;
    }

    static ResilientAudioDataSource open(ChunkFetcher fetcher) throws IOException {
        ChunkResult first = fetcher.fetch(0, CHUNK_SIZE - 1);
        if (!first.rangeSupported() || first.totalLength() <= 0 || first.data().length == 0) {
            return null;
        }
        ResilientAudioDataSource source = new ResilientAudioDataSource(fetcher, first.totalLength(), first.data());
        source.schedulePrefetch(1);
        return source;
    }

    @Override
    public int readAt(long position, byte[] buffer, int offset, int size) throws IOException {
        if (closed) return -1;
        if (size <= 0) return 0;
        if (position < 0 || position >= totalLength) return -1;

        int chunkIndex = (int) (position / CHUNK_SIZE);
        int chunkOffset = (int) (position % CHUNK_SIZE);
        byte[] chunk = getChunk(chunkIndex);
        if (chunk == null) {
            chunk = loadChunk(chunkIndex);
        }
        if (closed || chunk == null || chunkOffset >= chunk.length) return -1;

        int available = chunk.length - chunkOffset;
        int toCopy = Math.min(size, available);
        System.arraycopy(chunk, chunkOffset, buffer, offset, toCopy);
        schedulePrefetch(chunkIndex + 1);
        return toCopy;
    }

    @Override
    public long getSize() {
        return totalLength;
    }

    @Override
    public void close() {
        closed = true;
        Future<?> task = prefetchTask;
        if (task != null) task.cancel(true);
        prefetchExecutor.shutdownNow();
        synchronized (cacheLock) {
            cache.clear();
        }
    }

    private byte[] getChunk(int chunkIndex) {
        synchronized (cacheLock) {
            return cache.get(chunkIndex);
        }
    }

    private void putChunk(int chunkIndex, byte[] data) {
        synchronized (cacheLock) {
            cache.put(chunkIndex, data);
            while (cache.size() > MAX_CACHED_CHUNKS) {
                Iterator<Map.Entry<Integer, byte[]>> it = cache.entrySet().iterator();
                if (!it.hasNext()) break;
                it.next();
                it.remove();
            }
        }
    }

    private byte[] loadChunk(int chunkIndex) throws IOException {
        synchronized (fetchLock) {
            if (closed) return null;
            byte[] existing = getChunk(chunkIndex);
            if (existing != null) return existing;
            long start = (long) chunkIndex * CHUNK_SIZE;
            if (start >= totalLength) return null;
            long end = Math.min(totalLength - 1, start + CHUNK_SIZE - 1);
            ChunkResult result = fetchWithRetry(fetcher, start, end, () -> closed);
            if (closed) return null;
            putChunk(chunkIndex, result.data());
            return result.data();
        }
    }

    private void schedulePrefetch(int nextChunk) {
        if (closed) return;
        if ((long) nextChunk * CHUNK_SIZE >= totalLength) return;
        if (getChunk(nextChunk) != null) return;
        if (prefetchChunk == nextChunk && prefetchTask != null && !prefetchTask.isDone()) return;
        prefetchChunk = nextChunk;
        try {
            prefetchTask = prefetchExecutor.submit(() -> {
                try {
                    loadChunk(nextChunk);
                } catch (IOException ignored) {
                    // Best-effort prefetch; foreground readAt will retry if needed.
                }
            });
        } catch (RuntimeException ignored) {
            // Executor already shut down on close().
        }
    }

    private interface CancelCheck {
        boolean isCancelled();
    }

    private static ChunkResult fetchWithRetry(ChunkFetcher fetcher, long start, long end, CancelCheck cancelCheck)
            throws IOException {
        IOException lastError = null;
        for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
            if (cancelCheck != null && cancelCheck.isCancelled()) {
                throw new IOException("数据流已关闭");
            }
            try {
                ChunkResult result = fetcher.fetch(start, end);
                if (result.status() == 401 || result.status() == 403 || result.status() == 404 || result.status() == 410) {
                    throw new IOException("音频链接已失效 (HTTP " + result.status() + ")");
                }
                if (result.rangeSupported() && result.data().length > 0) {
                    return result;
                }
                if (!result.rangeSupported()) {
                    return result;
                }
                lastError = new IOException("音频分片为空");
            } catch (IOException e) {
                lastError = e;
                String msg = e.getMessage();
                if (msg != null && msg.contains("已失效")) throw e;
            }
            if (attempt < MAX_RETRIES) {
                long delay = RETRY_BACKOFF_MS[Math.min(attempt, RETRY_BACKOFF_MS.length - 1)];
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("音频读取已取消", interrupted);
                }
            }
        }
        throw lastError != null ? lastError : new IOException("音频分片读取失败");
    }

    private static ChunkResult fetchHttpRange(String address, long start, long end, int connectTimeout, int readTimeout)
            throws IOException {
        HttpURLConnection connection = Catalog.connect(address);
        try {
            connection.setConnectTimeout(connectTimeout);
            connection.setReadTimeout(readTimeout);
            connection.setRequestProperty("Range", "bytes=" + start + "-" + end);
            connection.setRequestProperty("Accept-Encoding", "identity");
            int status = connection.getResponseCode();
            if (status == 401 || status == 403 || status == 404 || status == 410 || status == 451) {
                return new ChunkResult(new byte[0], -1, false, status);
            }
            if (status != 206 && status != 200) {
                throw new IOException("音频 HTTP " + status);
            }
            String contentType = connection.getContentType();
            if (contentType != null) {
                String lower = contentType.toLowerCase(Locale.ROOT);
                if (lower.startsWith("text/") || lower.contains("json")) {
                    throw new IOException("音频响应异常: " + contentType);
                }
            }
            if (status == 200) {
                return new ChunkResult(new byte[0], connection.getContentLengthLong(), false, status);
            }
            String range = connection.getHeaderField("Content-Range");
            if (range == null || !range.startsWith("bytes " + start + "-")) {
                throw new IOException("音频 Range 响应无效");
            }
            int slash = range.lastIndexOf('/');
            long total = -1;
            if (slash >= 0 && !range.endsWith("*")) {
                try {
                    total = Long.parseLong(range.substring(slash + 1).trim());
                } catch (NumberFormatException ignored) {
                    total = -1;
                }
            }
            if (total <= 0) {
                return new ChunkResult(new byte[0], -1, false, status);
            }
            int expected = (int) Math.min(end - start + 1, total - start);
            byte[] buf = new byte[expected];
            int count = 0;
            try (InputStream in = connection.getInputStream()) {
                while (count < expected) {
                    int n = in.read(buf, count, expected - count);
                    if (n < 0) break;
                    count += n;
                }
            }
            if (count < expected) {
                throw new IOException("音频分片提前断开 (" + count + "/" + expected + ")");
            }
            return new ChunkResult(buf, total, true, status);
        } finally {
            connection.disconnect();
        }
    }
}
