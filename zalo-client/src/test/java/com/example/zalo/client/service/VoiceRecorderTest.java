package com.example.zalo.client.service;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VoiceRecorderTest {
    @Test
    void rejectsNearZeroSamplesAndMeasuresSignedAudio() {
        var signal = new VoiceRecorder.Signal(1);
        byte[] noise = pcm(-1, 0, 1, 0);
        byte[] speech = pcm(-2048, 0, 2048, 128);

        assertEquals(2, signal.measure(noise, noise.length));
        assertFalse(signal.audible());
        assertEquals(4096, signal.measure(speech, speech.length));
        signal.measure(noise, noise.length);
        assertTrue(signal.audible());
    }

    @Test
    void evaluatesStereoChannelsSeparately() {
        var signal = new VoiceRecorder.Signal(2);
        byte[] constant = pcm(500, -500, 500, -500);
        byte[] rightChannel = pcm(500, -1000, 500, 1000);

        assertEquals(0, signal.measure(constant, constant.length));
        assertFalse(signal.audible());
        assertEquals(2000, signal.measure(rightChannel, rightChannel.length));
        assertTrue(signal.audible());
    }

    private static byte[] pcm(int... samples) {
        var bytes = ByteBuffer.allocate(samples.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (int sample : samples) bytes.putShort((short) sample);
        return bytes.array();
    }
}
