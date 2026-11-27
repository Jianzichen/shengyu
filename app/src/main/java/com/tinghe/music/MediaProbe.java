package com.tinghe.music;

import android.media.MediaDataSource;
import android.media.MediaMetadataRetriever;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

final class MediaProbe {
    private MediaProbe() {}

    static void verify(Catalog.Media media, long expected) throws IOException {
        if (media.flac() != null && media.flac().totalSamples() > 0) {
            verifyDuration(expected, media.flac().totalSamples() * 1_000 / media.flac().sampleRate());
            return;
        }
        int timeout = Math.min(PlaybackFallback.remainingNetworkTime(), PlaybackFallback.STEP_MS);
        RangeData audio = new RangeData(media.address(), timeout);
        audio.readRange(0, expected > 0 ? RangeData.BLOCK : 1);
        if (audio.block.length == 0) throw new Catalog.Restricted();
        if (expected <= 0) return;
        MediaMetadataRetriever metadata = new MediaMetadataRetriever();
        try {
            metadata.setDataSource(audio);
            String duration = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (audio.failure != null) throw audio.failure;
            long actual = duration == null ? 0 : Long.parseLong(duration);
            if (actual <= 0) throw new IOException("音频没有可验证的时长");
            verifyDuration(expected, actual);
        } catch (RuntimeException unavailable) {
            if (audio.failure != null) throw audio.failure;
            throw new IOException("暂时无法读取音频时长", unavailable);
        } finally {
            metadata.release();
        }
    }

    static void verifyDuration(long expected, long actual) throws Catalog.Restricted {
        if (expected > 0 && actual > 0 && Math.abs(actual - expected) > expected * 0.15) {
            throw new Catalog.Restricted();
        }
        if (expected <= 0 && actual > 0 && ((actual >= 26_000 && actual <= 32_500)
                || (actual >= 58_000 && actual <= 62_000))) {
            throw new Catalog.Restricted();
        }
    }

    static void checkStatus(int status) throws IOException {
        if (status == 200 || status == 206) return;
        if (status == 401 || status == 403 || status == 404 || status == 410 || status == 451) {
            throw new Catalog.Restricted();
        }
        throw new IOException("音频 HTTP " + status);
    }

    private static final class RangeData extends MediaDataSource {
        private static final int BLOCK = 32_768;
        private final String address;
        private final long deadline;
        private long length = -1;
        private long start;
        private byte[] block = new byte[0];
        private volatile IOException failure;

        RangeData(String address, int timeout) {
            this.address = address;
            deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout);
        }

        @Override public synchronized int readAt(long position, byte[] buffer, int offset, int size) throws IOException {
            if (size == 0) return 0;
            if (length >= 0 && position >= length) return -1;
            if (position < start || position - start >= block.length) {
                try { readRange(position, BLOCK); }
                catch (IOException unavailable) {
                    failure = unavailable;
                    throw unavailable;
                }
            }
            int index = (int) (position - start);
            int count = Math.min(size, block.length - index);
            if (count <= 0) return -1;
            System.arraycopy(block, index, buffer, offset, count);
            return count;
        }

        @Override public synchronized long getSize() { return length; }

        @Override public void close() {}

        private void readRange(long position, int size) throws IOException {
            HttpURLConnection connection = Catalog.connect(address);
            try {
                connection.setConnectTimeout(timeLeft());
                connection.setReadTimeout(timeLeft());
                connection.setRequestProperty("Range", "bytes=" + position + "-" + (position + size - 1));
                connection.setRequestProperty("Accept-Encoding", "identity");
                int status = connection.getResponseCode();
                checkStatus(status);
                String contentType = connection.getContentType();
                if (contentType != null) {
                    String type = contentType.toLowerCase(Locale.ROOT);
                    if (type.startsWith("text/") || type.contains("json")) throw new Catalog.Restricted();
                }
                if (status == 206) {
                    String range = connection.getHeaderField("Content-Range");
                    if (range == null || !range.startsWith("bytes " + position + "-")) {
                        throw new IOException("音频 Range 响应无效");
                    }
                    int slash = range.lastIndexOf('/');
                    try {
                        if (slash >= 0 && !range.endsWith("*")) length = Long.parseLong(range.substring(slash + 1));
                    } catch (NumberFormatException malformed) {
                        throw new IOException("音频长度无效", malformed);
                    }
                } else {
                    length = connection.getContentLengthLong();
                    if (position > 4L * BLOCK) throw new IOException("音源不支持按位置读取元数据");
                }
                byte[] bytes = new byte[size];
                int count = 0;
                try (var input = connection.getInputStream()) {
                    if (status == 200 && position > 0) {
                        long skipped = 0;
                        while (skipped < position) {
                            timeLeft();
                            long step = input.skip(position - skipped);
                            if (step > 0) skipped += step;
                            else if (input.read() < 0) break;
                            else skipped++;
                        }
                    }
                    while (count < size) {
                        timeLeft();
                        int next = input.read(bytes, count, size - count);
                        if (next < 0) break;
                        count += next;
                    }
                }
                start = position;
                block = count == size ? bytes : Arrays.copyOf(bytes, count);
            } finally {
                connection.disconnect();
            }
        }

        private int timeLeft() throws SocketTimeoutException {
            long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
            if (remaining <= 0 || Thread.currentThread().isInterrupted()) throw new SocketTimeoutException("探测音频超时");
            return (int) remaining;
        }
    }
}
