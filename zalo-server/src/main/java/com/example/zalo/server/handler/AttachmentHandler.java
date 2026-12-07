package com.example.zalo.server.handler;

import com.example.zalo.common.model.AttachmentDto;
import com.example.zalo.common.model.AttachmentKind;
import com.example.zalo.common.model.MessageDto;
import com.example.zalo.common.protocol.ErrorCode;
import com.example.zalo.common.protocol.MessageType;
import com.example.zalo.common.protocol.Packet;
import com.example.zalo.common.util.FileDigests;
import com.example.zalo.common.util.FileNames;
import com.example.zalo.server.config.ServerConfig;
import com.example.zalo.server.net.PacketWriter;
import com.example.zalo.server.repository.MessageRepository.StoredAttachment;
import com.example.zalo.server.service.MessageService;
import com.example.zalo.server.service.MediaThumbnails;
import com.example.zalo.server.session.ClientSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Handles one in-progress upload per session and bounded reads of published files. */
public final class AttachmentHandler implements PacketHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger(AttachmentHandler.class);
    private static final Set<String> BLOCKED_EXTENSIONS = Set.of(
            "exe", "msi", "msix", "com", "scr", "dll", "bat", "cmd", "ps1", "psm1", "js", "jse",
            "vbs", "vbe", "wsf", "wsh", "sh", "jar", "lnk", "url", "reg", "hta", "cpl", "pif");

    private final MessageService messages;
    private final ChatHandler chat;
    private final PacketWriter writer;
    private final Path directory;
    private final ServerConfig.StorageConfig storage;
    private final int chunkBytes;
    private final Map<String, Upload> uploads = new ConcurrentHashMap<>();

    public AttachmentHandler(ServerConfig config, MessageService messages, ChatHandler chat, PacketWriter writer) {
        this.messages = messages;
        this.chat = chat;
        this.writer = writer;
        this.directory = config.storage().uploadDirectory().toAbsolutePath().normalize();
        this.storage = config.storage();
        this.chunkBytes = Math.min(32_768, Math.min(config.protocol().fileChunkBytes(),
                Math.max(1, (config.protocol().maxLineBytes() - 512) / 4 * 3)));
    }

    @Override
    public void handle(ClientSession session, Packet packet) throws IOException {
        try {
            switch (packet.type()) {
                case FILE_BEGIN -> begin(session, packet);
                case FILE_CHUNK -> append(session, packet);
                case FILE_END -> finish(session, packet);
                case FILE_CANCEL -> cancel(session, packet);
                case FILE_DOWNLOAD -> download(session, packet);
                case FILE_PREVIEW -> preview(session, packet);
                default -> throw new IllegalArgumentException("Unsupported file operation");
            }
        } catch (FileError error) {
            writeError(session, packet, error.code, error.getMessage());
        } catch (MediaThumbnails.InvalidMediaException error) {
            writeError(session, packet, ErrorCode.UNSUPPORTED_FILE_TYPE, error.getMessage());
        } catch (MessageService.UnauthorizedConversationException error) {
            writeError(session, packet, ErrorCode.UNAUTHORIZED, "Bạn không có quyền truy cập tệp trong hội thoại này.");
        } catch (IllegalArgumentException error) {
            writeError(session, packet, ErrorCode.VALIDATION_FAILED, "Dữ liệu truyền tệp không hợp lệ.");
        } catch (IOException error) {
            if (packet.type() != MessageType.FILE_DOWNLOAD && packet.type() != MessageType.FILE_PREVIEW) closeUpload(session);
            LOGGER.warn("Attachment transfer failed", error);
            writeError(session, packet, ErrorCode.INTERNAL_ERROR, "Máy chủ không thể đọc hoặc lưu tệp.");
        }
    }

    private void begin(ClientSession session, Packet packet) throws IOException {
        if (uploads.containsKey(session.id())) {
            throw new FileError(ErrorCode.CONFLICT, "Một tệp khác đang được gửi.");
        }
        long conversationId = packet.data().path("conversationId").asLong(-1);
        messages.requireMember(conversationId, session.authenticatedUser().id());
        long size = packet.data().path("sizeBytes").asLong(-1);
        AttachmentKind kind = AttachmentKind.valueOf(packet.data().path("kind").asText("FILE"));
        if (size < 0 || packet.data().path("fileName").asText().isBlank()) {
            throw new IllegalArgumentException("File name and size are required");
        }
        long limit = storage.maxBytes(kind);
        if (size > limit) {
            throw new FileError(ErrorCode.TOO_LARGE, "Tệp vượt giới hạn " + limit / (1024 * 1024) + " MiB.");
        }
        String name = FileNames.safeName(packet.data().path("fileName").asText());
        int dot = name.lastIndexOf('.');
        if (!kind.accepts(name) || (dot >= 0 && BLOCKED_EXTENSIONS.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT)))) {
            throw new FileError(ErrorCode.UNSUPPORTED_FILE_TYPE, "Định dạng tệp này không được hỗ trợ.");
        }
        Files.createDirectories(directory);
        String id = UUID.randomUUID().toString();
        Path partial = Files.createTempFile(directory, "upload-", ".part");
        uploads.put(session.id(), new Upload(id, conversationId, session.authenticatedUser().id(), name, size, partial, kind));
        writer.write(session, Packet.of(MessageType.FILE_READY, packet.requestId(), Map.of("uploadId", id, "chunkBytes", chunkBytes)));
    }

    private void append(ClientSession session, Packet packet) throws IOException {
        Upload upload = requireUpload(session, packet);
        try {
            String encoded = packet.data().path("chunk").asText();
            long offset = packet.data().path("offset").asLong(-1);
            if (offset != upload.received || encoded.length() > (chunkBytes + 2) / 3 * 4) {
                throw new IllegalArgumentException("Chunk is out of order or too large");
            }
            byte[] bytes = Base64.getDecoder().decode(encoded);
            if (bytes.length == 0 || bytes.length > chunkBytes || bytes.length > upload.size - upload.received) {
                throw new IllegalArgumentException("Invalid chunk size");
            }
            Files.write(upload.partial, bytes, StandardOpenOption.APPEND);
            upload.digest.update(bytes);
            upload.received += bytes.length;
        } catch (IllegalArgumentException exception) {
            closeUpload(session);
            throw exception;
        }
        writer.write(session, Packet.of(MessageType.FILE_PROGRESS, packet.requestId(), Map.of("received", upload.received)));
    }

    private void finish(ClientSession session, Packet packet) throws IOException {
        Upload upload = requireUpload(session, packet);
        uploads.remove(session.id());
        String storageKey = upload.id + ".blob";
        Path stored = directory.resolve(storageKey);
        Path thumbnail = directory.resolve(storageKey + ".jpg");
        boolean moved = false;
        MessageDto message;
        try {
            String hash = HexFormat.of().formatHex(upload.digest.digest());
            if (upload.received != upload.size || !hash.equalsIgnoreCase(packet.data().path("sha256").asText())) {
                throw new FileError(ErrorCode.VALIDATION_FAILED, "Tệp gửi chưa đủ hoặc mã SHA-256 không khớp.");
            }
            byte[] preview = MediaThumbnails.prepare(upload.partial, upload.kind);
            if (preview != null) Files.write(thumbnail, preview, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            Files.move(upload.partial, stored, StandardCopyOption.ATOMIC_MOVE);
            moved = true;
            AttachmentDto metadata = new AttachmentDto(upload.name, upload.size, hash, upload.kind);
            message = messages.saveFile(session.authenticatedUser(), upload.conversationId, new StoredAttachment(metadata, storageKey));
        } catch (IOException | RuntimeException exception) {
            deletePartial(moved ? stored : upload.partial);
            if (upload.kind.hasPreview()) deletePartial(thumbnail);
            throw exception;
        }
        chat.broadcast(session, packet.requestId(), messages.prepareDelivery(message));
    }

    private void preview(ClientSession session, Packet packet) throws IOException {
        StoredAttachment stored = messages.fileForMember(packet.data().path("messageId").asLong(-1), session.authenticatedUser().id());
        if (!stored.metadata().kind().hasPreview()) throw new FileError(ErrorCode.NOT_FOUND, "Tệp không có ảnh xem trước.");
        Path path = directory.resolve(stored.storageKey() + ".jpg").normalize();
        if (!directory.equals(path.getParent())) throw new IOException("Invalid preview path");
        byte[] image;
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            image = input.readNBytes(MediaThumbnails.MAX_PREVIEW_BYTES + 1);
        }
        if (image.length > MediaThumbnails.MAX_PREVIEW_BYTES) throw new IOException("Preview exceeds size limit");
        writer.write(session, Packet.of(MessageType.FILE_PREVIEW, packet.requestId(),
                Map.of("image", Base64.getEncoder().encodeToString(image))));
    }

    private void download(ClientSession session, Packet packet) throws IOException {
        long messageId = packet.data().path("messageId").asLong(-1);
        StoredAttachment stored = messages.fileForMember(messageId, session.authenticatedUser().id());
        long size = stored.metadata().sizeBytes();
        long offset = packet.data().path("offset").asLong(-1);
        if (offset < 0 || offset > size) throw new IllegalArgumentException("Invalid download offset");
        Path file = directory.resolve(stored.storageKey()).normalize();
        if (!directory.equals(file.getParent())) throw new IOException("Invalid stored file path");
        ByteBuffer chunk = ByteBuffer.allocate((int) Math.min(chunkBytes, size - offset));
        try (SeekableByteChannel channel = Files.newByteChannel(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            if (channel.size() != size) throw new IOException("Stored file has an unexpected size");
            channel.position(offset);
            while (chunk.hasRemaining()) {
                if (channel.read(chunk) < 0) throw new EOFException("Stored file ended early");
            }
        }
        writer.write(session, Packet.of(MessageType.FILE_CHUNK, packet.requestId(), Map.of(
                "offset", offset, "chunk", Base64.getEncoder().encodeToString(chunk.array()))));
    }

    private void cancel(ClientSession session, Packet packet) throws IOException {
        requireUpload(session, packet);
        closeUpload(session);
        writer.write(session, Packet.of(MessageType.FILE_CANCEL, packet.requestId(), Map.of()));
    }

    private Upload requireUpload(ClientSession session, Packet packet) {
        Upload upload = uploads.get(session.id());
        if (upload == null || upload.userId != session.authenticatedUser().id()
                || !upload.id.equals(packet.data().path("uploadId").asText())) {
            throw new FileError(ErrorCode.NOT_FOUND, "Phiên gửi tệp đã kết thúc.");
        }
        return upload;
    }

    public void closeUpload(ClientSession session) {
        Upload upload = uploads.remove(session.id());
        if (upload != null) deletePartial(upload.partial);
    }

    private static void deletePartial(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException exception) {
            LOGGER.warn("Could not clean up unpublished attachment", exception);
        }
    }

    private static final class Upload {
        private final String id;
        private final long conversationId;
        private final long userId;
        private final String name;
        private final long size;
        private final Path partial;
        private final AttachmentKind kind;
        private final MessageDigest digest = FileDigests.sha256();
        private long received;

        private Upload(String id, long conversationId, long userId, String name, long size, Path partial, AttachmentKind kind) {
            this.id = id;
            this.conversationId = conversationId;
            this.userId = userId;
            this.name = name;
            this.size = size;
            this.partial = partial;
            this.kind = kind;
        }
    }

    private static final class FileError extends IllegalArgumentException {
        private final ErrorCode code;

        private FileError(ErrorCode code, String message) {
            super(message);
            this.code = code;
        }
    }

    private void writeError(ClientSession session, Packet packet, ErrorCode code, String message) throws IOException {
        writer.write(session, Packet.of(MessageType.ERROR, packet.requestId(), Map.of("code", code.name(), "message", message)));
    }
}
