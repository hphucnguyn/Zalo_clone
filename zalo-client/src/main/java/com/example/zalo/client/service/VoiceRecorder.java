package com.example.zalo.client.service;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.TargetDataLine;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Captures microphone audio off the UI thread and stages an audible WAV for upload. */
public final class VoiceRecorder {
    private static final int MAX_PCM_BYTES = 19 * 1024 * 1024;
    private static final List<AudioFormat> FORMATS = List.of(
            new AudioFormat(44_100, 16, 1, true, false),
            new AudioFormat(48_000, 16, 1, true, false),
            new AudioFormat(44_100, 16, 2, true, false),
            new AudioFormat(48_000, 16, 2, true, false),
            new AudioFormat(16_000, 16, 1, true, false));

    public List<Mixer.Info> microphones() {
        return Arrays.stream(AudioSystem.getMixerInfo())
                .filter(info -> AudioSystem.getMixer(info).isLineSupported(new DataLine.Info(TargetDataLine.class, null)))
                .toList();
    }

    public Recording start(Mixer.Info microphone) {
        return new Recording(microphone);
    }

    public static final class Recording {
        private final AtomicBoolean stopping = new AtomicBoolean();
        private final CompletableFuture<Void> started = new CompletableFuture<>();
        private final CompletableFuture<Path> result;
        private volatile double level;
        private TargetDataLine line;

        private Recording(Mixer.Info device) {
            result = CompletableFuture.supplyAsync(() -> {
                try {
                    return capture(device);
                } catch (IOException | RuntimeException exception) {
                    started.completeExceptionally(exception);
                    throw new CompletionException(exception);
                }
            });
        }

        public CompletableFuture<Void> started() {
            return started;
        }

        public CompletableFuture<Path> result() {
            return result;
        }

        public double level() {
            return level;
        }

        public void stop() {
            if (stopping.compareAndSet(false, true)) CompletableFuture.runAsync(this::closeLine);
        }

        private Path capture(Mixer.Info device) throws IOException {
            TargetDataLine microphone = openMicrophone(device);
            AudioFormat format = microphone.getFormat();
            Signal signal = new Signal(format.getChannels());
            ByteArrayOutputStream samples = new ByteArrayOutputStream();
            synchronized (this) {
                try {
                    if (stopping.get()) throw new IOException("Đã dừng ghi âm trước khi có dữ liệu.");
                    microphone.start();
                    line = microphone;
                } catch (IOException | RuntimeException exception) {
                    microphone.close();
                    throw exception;
                }
            }
            started.complete(null);
            try {
                byte[] buffer = new byte[4096];
                while (!stopping.get() && samples.size() < MAX_PCM_BYTES) {
                    int remaining = Math.min(buffer.length, MAX_PCM_BYTES - samples.size());
                    int read = microphone.read(buffer, 0, remaining);
                    if (read <= 0) break;
                    level = Math.min(1, signal.measure(buffer, read) / 8192.0);
                    samples.write(buffer, 0, read);
                }
            } finally {
                closeLine();
            }
            if (samples.size() == 0) throw new IOException("Bản ghi chưa có dữ liệu.");
            if (!signal.audible()) {
                throw new IOException("Mic không thu được tiếng. Hãy chọn thiết bị ở nút Mic và kiểm tra mức đầu vào.");
            }
            Path file = Files.createTempFile("ban-ghi-", ".wav");
            try (var input = new AudioInputStream(new ByteArrayInputStream(samples.toByteArray()), format,
                    samples.size() / format.getFrameSize())) {
                AudioSystem.write(input, AudioFileFormat.Type.WAVE, file.toFile());
                return file;
            } catch (IOException | RuntimeException exception) {
                Files.deleteIfExists(file);
                throw exception;
            }
        }

        private synchronized void closeLine() {
            if (line == null) return;
            try {
                line.stop();
                line.close();
            } finally {
                line = null;
            }
        }
    }

    private static TargetDataLine openMicrophone(Mixer.Info device) throws IOException {
        for (AudioFormat format : FORMATS) {
            TargetDataLine candidate = null;
            try {
                candidate = AudioSystem.getTargetDataLine(format, device);
                candidate.open(format);
                return candidate;
            } catch (LineUnavailableException | IllegalArgumentException | SecurityException exception) {
                if (candidate != null) candidate.close();
            }
        }
        throw new IOException("Không mở được mic. Kiểm tra thiết bị ghi âm và quyền truy cập mic.");
    }

    static final class Signal {
        private static final int MIN_AUDIBLE_RANGE = 32;
        private final int[] low;
        private final int[] high;
        private int largestRange;

        Signal(int channels) {
            low = new int[channels];
            high = new int[channels];
        }

        int measure(byte[] pcm, int bytes) {
            Arrays.fill(low, Short.MAX_VALUE);
            Arrays.fill(high, Short.MIN_VALUE);
            int frameBytes = low.length * 2;
            for (int frame = 0; frame + frameBytes <= bytes; frame += frameBytes) {
                for (int channel = 0; channel < low.length; channel++) {
                    int sampleOffset = frame + channel * 2;
                    short sample = (short) ((pcm[sampleOffset] & 0xff) | (pcm[sampleOffset + 1] << 8));
                    low[channel] = Math.min(low[channel], sample);
                    high[channel] = Math.max(high[channel], sample);
                }
            }
            int range = 0;
            for (int channel = 0; channel < low.length; channel++) {
                range = Math.max(range, high[channel] - low[channel]);
            }
            largestRange = Math.max(largestRange, range);
            return range;
        }

        boolean audible() {
            return largestRange >= MIN_AUDIBLE_RANGE;
        }
    }
}
