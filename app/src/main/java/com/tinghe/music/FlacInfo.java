package com.tinghe.music;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.Locale;

record FlacInfo(int sampleRate, int bitDepth, int channels, long totalSamples) {
    private static final int HEADER_SIZE = 42;

    static FlacInfo read(String address) throws IOException {
        HttpURLConnection request = Catalog.connect(address);
        request.setConnectTimeout(Math.min(2_500, request.getConnectTimeout()));
        request.setReadTimeout(Math.min(2_500, request.getReadTimeout()));
        request.setRequestProperty("Range", "bytes=0-" + (HEADER_SIZE - 1));
        request.setRequestProperty("Accept-Encoding", "identity");
        try {
            int status = request.getResponseCode();
            MediaProbe.checkStatus(status);
            byte[] header = new byte[HEADER_SIZE];
            try (var input = new DataInputStream(request.getInputStream())) {
                input.readFully(header);
            }
            return parse(header);
        } finally {
            request.disconnect();
        }
    }

    static FlacInfo parse(byte[] header) throws IOException {
        if (header.length < HEADER_SIZE || header[0] != 'f' || header[1] != 'L' || header[2] != 'a'
                || header[3] != 'C' || (header[4] & 0x7f) != 0
                || header[5] != 0 || header[6] != 0 || header[7] != 34) {
            throw new IOException("音频未返回有效的 FLAC STREAMINFO");
        }
        int shared = header[20] & 0xff;
        int sampleRate = ((header[18] & 0xff) << 12) | ((header[19] & 0xff) << 4) | (shared >>> 4);
        int channels = ((shared >>> 1) & 7) + 1;
        int bitDepth = (((shared & 1) << 4) | ((header[21] & 0xff) >>> 4)) + 1;
        long total = header[21] & 0xf;
        for (int i = 22; i <= 25; i++) total = (total << 8) | (header[i] & 0xff);
        if (sampleRate == 0 || bitDepth < 4) throw new IOException("FLAC 规格无效");
        return new FlacInfo(sampleRate, bitDepth, channels, total);
    }

    boolean fitsSonos(int maxBitDepth) {
        return sampleRate <= 48_000 && bitDepth <= maxBitDepth && channels <= 2;
    }

    String label() {
        String hz = java.math.BigDecimal.valueOf(sampleRate, 3).stripTrailingZeros().toPlainString();
        return String.format(Locale.ROOT, "FLAC · %d-bit / %s kHz", bitDepth, hz);
    }
}
