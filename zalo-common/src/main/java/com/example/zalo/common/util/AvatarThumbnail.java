package com.example.zalo.common.util;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.Color;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** Reads a JPEG or PNG and produces a bounded square JPEG for profile and message avatars. */
public final class AvatarThumbnail {
    public static final int MAX_SOURCE_BYTES = 5 * 1024 * 1024;
    public static final int MAX_THUMBNAIL_BYTES = 24 * 1024;
    private static final int SIZE = 96;

    private AvatarThumbnail() { }

    public static byte[] create(byte[] bytes) throws IOException {
        if (bytes.length == 0 || bytes.length > MAX_SOURCE_BYTES) throw new IOException("Chọn ảnh JPG hoặc PNG tối đa 5 MiB.");
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IOException("Không đọc được ảnh JPG hoặc PNG.");
            var reader = readers.next();
            try {
                String format = reader.getFormatName();
                if (!"jpeg".equalsIgnoreCase(format) && !"png".equalsIgnoreCase(format)) {
                    throw new IOException("Chọn ảnh định dạng JPG hoặc PNG.");
                }
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if ((long) width * height > 40_000_000) throw new IOException("Độ phân giải ảnh đại diện quá lớn.");
                int side = Math.min(width, height);
                var parameters = reader.getDefaultReadParam();
                parameters.setSourceRegion(new Rectangle((width - side) / 2, (height - side) / 2, side, side));
                int step = Math.max(1, side / (2 * SIZE));
                parameters.setSourceSubsampling(step, step, 0, 0);
                return encode(reader.read(0, parameters));
            } finally {
                reader.dispose();
            }
        }
    }

    private static byte[] encode(BufferedImage source) throws IOException {
        BufferedImage target = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
        var graphics = target.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, SIZE, SIZE);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(source, 0, 0, SIZE, SIZE, null);
        } finally {
            graphics.dispose();
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        if (!ImageIO.write(target, "jpeg", output) || output.size() > MAX_THUMBNAIL_BYTES) {
            throw new IOException("Không tạo được ảnh đại diện.");
        }
        return output.toByteArray();
    }
}
