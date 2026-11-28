package com.tinghe.music;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

@RunWith(RobolectricTestRunner.class)
public class ResilientAudioDataSourceTest {

    @Test
    public void retriesTransientChunkDisconnectAndReadsFullAudio() throws Exception {
        int total = ResilientAudioDataSource.CHUNK_SIZE + 4096;
        byte[] payload = new byte[total];
        for (int i = 0; i < total; i++) payload[i] = (byte) (i * 31 + 7);

        AtomicInteger secondChunkFailures = new AtomicInteger(2);
        ResilientAudioDataSource.ChunkFetcher fetcher = (start, end) -> {
            if (start >= ResilientAudioDataSource.CHUNK_SIZE && secondChunkFailures.getAndDecrement() > 0) {
                throw new IOException("simulated CDN reset");
            }
            int from = (int) start;
            int to = (int) Math.min(total - 1, end);
            return new ResilientAudioDataSource.ChunkResult(
                    Arrays.copyOfRange(payload, from, to + 1), total, true, 206);
        };

        try (ResilientAudioDataSource source = ResilientAudioDataSource.open(fetcher)) {
            assertNotNull(source);
            assertEquals(total, source.getSize());

            byte[] out = new byte[8192];
            int firstRead = source.readAt(0, out, 0, 1024);
            assertEquals(1024, firstRead);
            assertArrayEquals(Arrays.copyOfRange(payload, 0, 1024), Arrays.copyOf(out, 1024));

            int boundaryOffset = ResilientAudioDataSource.CHUNK_SIZE + 100;
            int secondRead = source.readAt(boundaryOffset, out, 0, 2048);
            assertEquals(2048, secondRead);
            assertArrayEquals(
                    Arrays.copyOfRange(payload, boundaryOffset, boundaryOffset + 2048),
                    Arrays.copyOf(out, 2048));
        }
    }

    @Test
    public void returnsNullWhenUpstreamDoesNotSupportRange() throws Exception {
        ResilientAudioDataSource.ChunkFetcher noRange = (start, end) ->
                new ResilientAudioDataSource.ChunkResult(new byte[0], 1024 * 1024, false, 200);
        assertNull(ResilientAudioDataSource.open(noRange));
    }
}
