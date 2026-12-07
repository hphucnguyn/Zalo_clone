package com.example.zalo.client.service;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.TargetDataLine;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Captures the default microphone off the UI thread and stages a WAV for the existing upload flow. */
public final class VoiceRecorder {
    private static final int MAX_PCM_BYTES = 19 * 1024 * 1024;
    private static final List<AudioFormat> FORMATS = List.of(
            new AudioFormat(16_000, 16, 1, true, false),
            new AudioFormat(44_100, 16, 1, true, false),
            new AudioFormat(48_000, 16, 1, true, false),
            new AudioFormat(48_000, 16, 2, true, false));

    public Recording start() {
        return new Recording();
    }

    public static final class Recording {
        private final AtomicBoolean stopping = new AtomicBoolean();
        private final CompletableFuture<Void> started = new CompletableFuture<>();
        private final CompletableFuture<Path> result;
        private TargetDataLine line;

        private Recording() {
            result = CompletableFuture.supplyAsync(() -> {
                try {
                    return capture();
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

        public void stop() {
            if (stopping.compareAndSet(false, true)) CompletableFuture.runAsync(this::closeLine);
        }

        private Path capture() throws IOException {
            TargetDataLine microphone = openMicrophone();
            AudioFormat format = microphone.getFormat();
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
                    samples.write(buffer, 0, read);
                }
            } finally {
                closeLine();
            }
            if (samples.size() == 0) throw new IOException("Bản ghi chưa có dữ liệu.");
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

    private static TargetDataLine openMicrophone() throws IOException {
        for (AudioFormat format : FORMATS) {
            if (!AudioSystem.isLineSupported(new DataLine.Info(TargetDataLine.class, format))) continue;
            TargetDataLine candidate = null;
            try {
                candidate = AudioSystem.getTargetDataLine(format);
                candidate.open(format);
                return candidate;
            } catch (LineUnavailableException | IllegalArgumentException | SecurityException exception) {
                if (candidate != null) candidate.close();
            }
        }
        throw new IOException("Không mở được mic. Kiểm tra thiết bị ghi âm và quyền truy cập mic.");
    }
}
