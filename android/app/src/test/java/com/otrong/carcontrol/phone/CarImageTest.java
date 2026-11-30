package com.otrong.carcontrol.phone;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public final class CarImageTest {
    @Test public void packagesPngBytesIntoDeterministicHashAndBoundedChunks() throws Exception {
        byte[] sample = new byte[3500];
        for (int i = 0; i < sample.length; i++) sample[i] = (byte) (i * 31 + 7);

        CarImage.Packaged first = CarImage.packagePng(sample);
        CarImage.Packaged second = CarImage.packagePng(sample);
        assertNotNull(first);
        assertEquals(first.hash(), second.hash());
        assertEquals(12, first.hash().length());
        assertTrue(first.chunks().size() >= 3);

        StringBuilder reassembled = new StringBuilder();
        for (int i = 0; i < first.chunks().size(); i++) {
            String chunk = first.chunks().get(i);
            assertTrue(chunk.length() <= CarImage.CHUNK_CHARS);
            String envelope = BandMessage.carImageReply("img_" + i, first.hash(), i, first.chunks().size(), chunk).toString();
            assertTrue(envelope.getBytes(StandardCharsets.UTF_8).length <= BandMessage.MAX_BYTES);
            reassembled.append(chunk);
        }
        assertArrayEquals(sample, Base64.getDecoder().decode(reassembled.toString()));
    }

    @Test public void supportsHighResolutionPayloadsWithinProtocolChunkLimit() throws Exception {
        byte[] hdSample = new byte[100_000];
        for (int i = 0; i < hdSample.length; i++) hdSample[i] = (byte) (i * 17 + 3);
        CarImage.Packaged packaged = CarImage.packagePng(hdSample);
        assertNotNull(packaged);
        assertTrue(packaged.chunks().size() <= CarImage.MAX_CHUNKS);
        assertNotNull(BandMessage.decode(("{\"v\":1,\"id\":\"img_hd\",\"type\":\"car_image\",\"hash\":\""
                + packaged.hash() + "\",\"index\":" + (packaged.chunks().size() - 1) + "}").getBytes(StandardCharsets.UTF_8)));

        byte[] oversized = new byte[CarImage.MAX_CHUNKS * CarImage.CHUNK_CHARS];
        assertNull(CarImage.packagePng(oversized));
    }

    @Test public void previouslyAdvertisedChunksSurviveAFreshCaptureUntilTheCacheIsClearedOrFull() {
        var cache = new CarImage.Cache(2);
        var advertised = CarImage.packagePng(new byte[3_500]);
        var updated = CarImage.packagePng(new byte[]{1});
        var latest = CarImage.packagePng(new byte[]{2});
        cache.remember(advertised);
        cache.remember(updated);
        assertSame(advertised, cache.get(advertised.hash()));
        cache.remember(latest);
        assertNull(cache.get(advertised.hash()));
        assertSame(updated, cache.get(updated.hash()));
        cache.clear();
        assertNull(cache.get(updated.hash()));
        assertNull(cache.get(latest.hash()));
    }
}
