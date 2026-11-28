package com.tinghe.music;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

final class AudioRelay implements AutoCloseable {
    private final InetAddress speaker;
    private final ServerSocket server;
    private final ExecutorService workers = Executors.newFixedThreadPool(4);
    private final Object sourceLock = new Object();
    private volatile Entry current;
    private volatile String error;

    private static final class Entry {
        final String path;
        final Catalog.Track track;
        ResilientAudioDataSource chunked;
        boolean chunkedProbed;

        Entry(String path, Catalog.Track track) {
            this.path = path;
            this.track = track;
        }
    }

    AudioRelay(Renderer.Device device) throws IOException {
        speaker = InetAddress.getByName(device.location().getHost());
        InetAddress local;
        try (DatagramSocket route = new DatagramSocket()) {
            route.connect(speaker, device.location().getPort() > 0 ? device.location().getPort() : 80);
            local = route.getLocalAddress();
        }
        if (local.isAnyLocalAddress() || local.isLoopbackAddress()) throw new IOException("Wi-Fi route unavailable");
        server = new ServerSocket();
        try {
            server.bind(new InetSocketAddress(local, 0));
        } catch (IOException failure) {
            server.close();
            workers.shutdownNow();
            throw failure;
        }
        new Thread(this::accept, "audio-relay").start();
    }

    String serve(Catalog.Track track) {
        String extension = switch (track.type()) {
            case "audio/mp4", "audio/alac" -> ".m4a";
            case "audio/aac" -> ".aac";
            case "audio/ogg" -> ".ogg";
            case "audio/flac", "audio/x-flac" -> ".flac";
            case "audio/wav", "audio/x-wav" -> ".wav";
            default -> ".mp3";
        };
        error = null;
        Entry previous = current;
        Entry next = new Entry("/" + UUID.randomUUID() + "/track" + extension, track);
        current = next;
        closeEntrySource(previous);
        return "http://" + server.getInetAddress().getHostAddress() + ":" + server.getLocalPort() + next.path;
    }

    private void closeEntrySource(Entry entry) {
        if (entry == null) return;
        ResilientAudioDataSource toClose;
        synchronized (sourceLock) {
            toClose = entry.chunked;
            entry.chunked = null;
        }
        if (toClose != null) toClose.close();
    }

    private ResilientAudioDataSource chunkedSourceFor(Entry entry) {
        synchronized (sourceLock) {
            if (entry != current) return null;
            if (entry.chunkedProbed) return entry.chunked;
            entry.chunkedProbed = true;
            try {
                entry.chunked = ResilientAudioDataSource.open(entry.track.audio());
            } catch (IOException ignored) {
                entry.chunked = null;
            }
            return entry.chunked;
        }
    }

    String error() { return error; }

    private void accept() {
        while (!server.isClosed()) {
            try {
                Socket request = server.accept();
                if (!request.getInetAddress().equals(speaker)) {
                    request.close();
                    continue;
                }
                try {
                    workers.execute(() -> handle(request));
                } catch (java.util.concurrent.RejectedExecutionException stopped) {
                    request.close();
                }
            } catch (IOException ended) {
                break;
            }
        }
    }

    private void handle(Socket request) {
        try (Socket socket = request) {
            socket.setSoTimeout(5_000);
            BufferedInputStream input = new BufferedInputStream(socket.getInputStream());
            OutputStream output = socket.getOutputStream();
            String[] first = line(input).split(" ");
            Entry entry = current;
            if (first.length != 3 || entry == null || !entry.path.equals(first[1])) {
                simple(output, "404 Not Found");
                return;
            }
            boolean head = first[0].equals("HEAD");
            if (!head && !first[0].equals("GET")) {
                simple(output, "405 Method Not Allowed");
                return;
            }
            String range = "";
            for (int n = 0; n < 40; n++) {
                String header = line(input);
                if (header.isEmpty()) break;
                if (header.regionMatches(true, 0, "Range:", 0, 6)) range = header.substring(6).trim();
            }
            if (!range.isEmpty() && !range.matches("bytes=(?:\\d{1,18}-\\d{0,18}|-\\d{1,18})")) {
                simple(output, "416 Range Not Satisfiable");
                return;
            }
            try {
                remote(entry, output, head, range);
            } catch (UpstreamError failure) {
                if (entry == current) error = failure.getMessage();
                simple(output, "502 Bad Gateway");
            } catch (SocketTimeoutException failure) {
                if (entry == current) error = "音源读取超时";
            }
        } catch (IOException ignored) {
            // The renderer may drop a request on seek or track changes.
        }
    }

    private void remote(Entry entry, OutputStream output, boolean head, String range) throws IOException {
        ResilientAudioDataSource chunked = chunkedSourceFor(entry);
        if (chunked != null) {
            serveChunked(entry, chunked, output, head, range);
            return;
        }
        remoteDirect(entry.track, output, head, range);
    }

    private void serveChunked(Entry entry, ResilientAudioDataSource source, OutputStream output,
                              boolean head, String range) throws IOException {
        long size = source.getSize();
        long start = 0;
        long end = size - 1;
        boolean partial = !range.isEmpty();
        if (partial) {
            String[] parts = range.substring(6).split("-", -1);
            start = parts[0].isEmpty() ? Math.max(0, size - Long.parseLong(parts[1])) : Long.parseLong(parts[0]);
            end = parts[0].isEmpty() || parts[1].isEmpty() ? size - 1 : Math.min(size - 1, Long.parseLong(parts[1]));
            if (start >= size || start > end) {
                headers(output, "416 Range Not Satisfiable", entry.track.type(), 0, "bytes */" + size);
                return;
            }
        }
        long length = end - start + 1;
        if (partial) {
            headers(output, "206 Partial Content", entry.track.type(), length, "bytes " + start + "-" + end + "/" + size);
        } else {
            headers(output, "200 OK", entry.track.type(), length, null);
        }
        if (head) return;
        byte[] buffer = new byte[32_768];
        long pos = start;
        long remaining = length;
        while (remaining > 0 && entry == current) {
            int want = (int) Math.min(buffer.length, remaining);
            int read;
            try {
                read = source.readAt(pos, buffer, 0, want);
            } catch (IOException upstreamFailure) {
                throw new UpstreamError(upstreamFailure.getMessage() == null ? "音源分片读取失败" : upstreamFailure.getMessage());
            }
            if (read <= 0) break;
            output.write(buffer, 0, read);
            pos += read;
            remaining -= read;
        }
        output.flush();
    }

    private void remoteDirect(Catalog.Track track, OutputStream output, boolean head, String range) throws IOException {
        HttpURLConnection upstream = open(track.audio(), range);
        try {
            int code = upstream.getResponseCode();
            long size = upstream.getContentLengthLong();
            String type = upstream.getContentType();
            String contentRange = upstream.getHeaderField("Content-Range");
            if (code == 416) {
                headers(output, "416 Range Not Satisfiable", track.type(), 0, contentRange);
                return;
            }
            if (code != 200 && code != 206) throw new UpstreamError("音源暂时无法读取（HTTP " + code + "）");
            if (type != null && (type.startsWith("text/") || type.contains("json")
                    || type.contains("mpegurl") || type.contains("dash+xml"))) {
                throw new UpstreamError("音源未返回可投放的音频文件");
            }
            upstream.setReadTimeout(30_000);
            try (InputStream stream = upstream.getInputStream()) {
                if (code == 206 && contentRange != null) {
                    headers(output, "206 Partial Content", track.type(), size, contentRange);
                    if (!head) copy(stream, output, size);
                } else {
                    sendBytes(output, stream, head, track.type(), size, range);
                }
            }
        } finally {
            upstream.disconnect();
        }
    }

    private HttpURLConnection open(String address, String range) throws UpstreamError {
        long deadline = android.os.SystemClock.elapsedRealtime() + PlaybackFallback.STEP_MS;
        for (int i = 0; i < 6; i++) {
            HttpURLConnection connection = null;
            try {
                long remaining = deadline - android.os.SystemClock.elapsedRealtime();
                if (remaining <= 0) throw new SocketTimeoutException();
                connection = Catalog.connect(address);
                connection.setConnectTimeout((int) remaining);
                connection.setReadTimeout((int) remaining);
                connection.setInstanceFollowRedirects(false);
                connection.setRequestProperty("Accept-Encoding", "identity");
                if (!range.isEmpty()) connection.setRequestProperty("Range", range);
                int code = connection.getResponseCode();
                if (code != 301 && code != 302 && code != 303 && code != 307 && code != 308) return connection;
                String destination = connection.getHeaderField("Location");
                connection.disconnect();
                URI next = URI.create(address).resolve(destination == null ? "" : destination);
                if (!"https".equals(next.getScheme()) && !"http".equals(next.getScheme())) break;
                address = next.toString();
            } catch (IOException | IllegalArgumentException failure) {
                if (connection != null) connection.disconnect();
                throw new UpstreamError("音源连接失败");
            }
        }
        throw new UpstreamError("音源重定向失败");
    }

    private static void sendBytes(OutputStream output, InputStream stream, boolean head, String type,
                                  long size, String range) throws IOException {
        if (range.isEmpty() || size < 0) {
            headers(output, "200 OK", type, size, null);
            if (!head) copy(stream, output, size);
            return;
        }
        String[] parts = range.substring(6).split("-", -1);
        long start = parts[0].isEmpty() ? Math.max(0, size - Long.parseLong(parts[1])) : Long.parseLong(parts[0]);
        long end = parts[0].isEmpty() || parts[1].isEmpty() ? size - 1 : Math.min(size - 1, Long.parseLong(parts[1]));
        if (start >= size || start > end) {
            headers(output, "416 Range Not Satisfiable", type, 0, "bytes */" + size);
            return;
        }
        if (!head) {
            long remaining = start;
            while (remaining > 0) {
                long skipped = stream.skip(remaining);
                if (skipped == 0) {
                    if (stream.read() == -1) throw new UpstreamError("音源长度与返回内容不符");
                    skipped = 1;
                }
                remaining -= skipped;
            }
        }
        long length = end - start + 1;
        headers(output, "206 Partial Content", type, length, "bytes " + start + "-" + end + "/" + size);
        if (!head) copy(stream, output, length);
    }

    private static void copy(InputStream input, OutputStream output, long length) throws IOException {
        byte[] buffer = new byte[32_768];
        long remaining = length;
        while (remaining != 0) {
            int limit = remaining < 0 ? buffer.length : (int) Math.min(remaining, buffer.length);
            int count = input.read(buffer, 0, limit);
            if (count < 0) break;
            output.write(buffer, 0, count);
            if (remaining > 0) remaining -= count;
        }
    }

    private static String line(InputStream input) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int value; (value = input.read()) >= 0 && value != '\n';) {
            if (bytes.size() >= 8_192) throw new IOException("HTTP line too long");
            if (value != '\r') bytes.write(value);
        }
        return bytes.toString(StandardCharsets.US_ASCII.name());
    }

    private static void simple(OutputStream output, String status) throws IOException {
        headers(output, status, "text/plain", 0, null);
    }

    private static void headers(OutputStream output, String status, String type, long length, String range) throws IOException {
        String message = "HTTP/1.1 " + status + "\r\nConnection: close\r\nContent-Type: " + type
                + (length < 0 ? "" : "\r\nAccept-Ranges: bytes\r\nContent-Length: " + length)
                + (range == null ? "" : "\r\nContent-Range: " + range) + "\r\n\r\n";
        output.write(message.getBytes(StandardCharsets.US_ASCII));
        output.flush();
    }

    private static final class UpstreamError extends IOException {
        UpstreamError(String detail) { super(detail); }
    }

    @Override public void close() {
        Entry previous = current;
        current = null;
        closeEntrySource(previous);
        try { server.close(); } catch (IOException ignored) {}
        workers.shutdownNow();
    }
}
