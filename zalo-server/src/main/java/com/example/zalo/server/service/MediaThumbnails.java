package com.example.zalo.server.service;

import com.example.zalo.common.model.AttachmentKind;
import org.jcodec.api.FrameGrab;
import org.jcodec.api.JCodecException;
import org.jcodec.api.PictureWithMetadata;
import org.jcodec.common.Codec;
import org.jcodec.common.io.NIOUtils;
import org.jcodec.scale.AWTUtil;

import javax.imageio.ImageIO;
import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

/** Verifies supported media and generates a bounded JPEG preview from the received bytes. */
public final class MediaThumbnails {
    private static final int THUMB_SIZE = 224;
    public static final int MAX_PREVIEW_BYTES = 40_000;
    private static final Set<String> IMAGE_FORMATS = Set.of("jpeg", "jpg", "png", "gif");

    private MediaThumbnails() { }

    public static byte[] prepare(Path path, AttachmentKind kind) throws IOException {
        return switch (kind) {
            case FILE -> null;
            case SOUND -> {
                verifyWave(path);
                yield null;
            }
            case IMAGE -> jpeg(readImage(path));
            case VIDEO -> jpeg(readVideo(path));
        };
    }

    private static BufferedImage readImage(Path path) throws IOException {
        try (var input = ImageIO.createImageInputStream(path.toFile())) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw invalid("Không đọc được ảnh JPG, PNG hoặc GIF.");
            var reader = readers.next();
            try {
                if (!IMAGE_FORMATS.contains(reader.getFormatName().toLowerCase(Locale.ROOT))) {
                    throw invalid("Chỉ hỗ trợ ảnh JPG, PNG hoặc GIF.");
                }
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if ((long) width * height > 50_000_000) throw invalid("Kích thước ảnh quá lớn để xem trước.");
                int step = Math.max(1, Math.max(width, height) / THUMB_SIZE);
                var parameters = reader.getDefaultReadParam();
                parameters.setSourceSubsampling(step, step, 0, 0);
                return reader.read(0, parameters);
            } finally {
                reader.dispose();
            }
        } catch (IOException exception) {
            throw invalid("Không đọc được ảnh JPG, PNG hoặc GIF.", exception);
        }
    }

    private static BufferedImage readVideo(Path path) throws IOException {
        try (var channel = NIOUtils.readableChannel(path.toFile())) {
            FrameGrab grab = FrameGrab.createFrameGrab(channel);
            var metadata = grab.getVideoTrack().getMeta();
            var size = metadata.getVideoCodecMeta().getSize();
            if (metadata.getCodec() != Codec.H264 || (long) size.getWidth() * size.getHeight() > 8_500_000) {
                throw invalid("Chỉ hỗ trợ xem trước video MP4 H.264 có độ phân giải tối đa 4K.");
            }
            PictureWithMetadata frame = grab.getNativeFrameWithMetadata();
            if (frame == null) throw invalid("Video không có khung hình.");
            return AWTUtil.toBufferedImage(frame.getPicture(), frame.getOrientation());
        } catch (JCodecException | IOException | RuntimeException exception) {
            if (exception instanceof InvalidMediaException invalid) throw invalid;
            throw invalid("Không đọc được video MP4 H.264.", exception);
        }
    }

    private static void verifyWave(Path path) throws IOException {
        try {
            AudioFileFormat format = AudioSystem.getAudioFileFormat(path.toFile());
            AudioFormat.Encoding encoding = format.getFormat().getEncoding();
            if (!AudioFileFormat.Type.WAVE.equals(format.getType())
                    || (!AudioFormat.Encoding.PCM_SIGNED.equals(encoding) && !AudioFormat.Encoding.PCM_UNSIGNED.equals(encoding))
                    || format.getFrameLength() == 0) {
                throw invalid("Không đọc được bản ghi WAV PCM.");
            }
        } catch (UnsupportedAudioFileException | IOException exception) {
            throw invalid("Không đọc được bản ghi WAV PCM.", exception);
        }
    }

    private static byte[] jpeg(BufferedImage image) throws IOException {
        if (image == null) throw invalid("Không có khung hình để xem trước.");
        byte[] preview = resizedJpeg(image, THUMB_SIZE);
        return preview.length <= MAX_PREVIEW_BYTES ? preview : resizedJpeg(image, 128);
    }

    private static byte[] resizedJpeg(BufferedImage source, int limit) throws IOException {
        double scale = Math.min(1, (double) limit / Math.max(source.getWidth(), source.getHeight()));
        int width = Math.max(1, (int) (source.getWidth() * scale));
        int height = Math.max(1, (int) (source.getHeight() * scale));
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width, height);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "jpeg", bytes)) throw new IOException("JPEG encoder is unavailable");
        return bytes.toByteArray();
    }

    private static InvalidMediaException invalid(String message) {
        return invalid(message, null);
    }

    private static InvalidMediaException invalid(String message, Throwable cause) {
        return new InvalidMediaException(message, cause);
    }

    public static final class InvalidMediaException extends IllegalArgumentException {
        private InvalidMediaException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
