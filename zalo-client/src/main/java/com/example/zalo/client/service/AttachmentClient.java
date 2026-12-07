package com.example.zalo.client.service;

import com.example.zalo.client.net.TcpClient;
import com.example.zalo.common.model.AttachmentDto;
import com.example.zalo.common.model.AttachmentKind;
import com.example.zalo.common.model.MessageDto;
import com.example.zalo.common.protocol.MessageType;
import com.example.zalo.common.protocol.Packet;
import com.example.zalo.common.util.FileDigests;
import com.example.zalo.common.util.FileNames;
import com.example.zalo.common.util.JsonUtil;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.DoubleConsumer;

/** Transfers files on a background thread while the chat connection continues to handle messages. */
public final class AttachmentClient implements AutoCloseable {
    private final TcpClient tcp;
    private final Path downloadDirectory;
    private final int uploadChunkBytes;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ExecutorService previewExecutor = Executors.newSingleThreadExecutor();
    private final Map<String, CompletableFuture<Packet>> pending = new ConcurrentHashMap<>();
    private final AtomicBoolean busy = new AtomicBoolean();

    AttachmentClient(TcpClient tcp, Path downloadDirectory, int uploadChunkBytes) {
        if (uploadChunkBytes <= 0) throw new IllegalArgumentException("upload.chunkBytes must be positive");
        this.tcp = tcp;
        this.downloadDirectory = downloadDirectory.toAbsolutePath().normalize();
        this.uploadChunkBytes = Math.min(uploadChunkBytes, 32_768);
        tcp.addPacketConsumer(this::receive);
        tcp.addDisconnectConsumer(cause -> failPending(new IOException("Mất kết nối khi truyền tệp.", cause)));
    }

    public Transfer<MessageDto> upload(long conversationId, Path source, DoubleConsumer progress) {
        return upload(conversationId, source, AttachmentKind.FILE, progress);
    }

    public Transfer<MessageDto> upload(long conversationId, Path source, AttachmentKind kind, DoubleConsumer progress) {
        return start(cancelled -> {
            long size = Files.size(source);
            String name = source.getFileName().toString();
            MessageDigest digest = FileDigests.sha256();
            try (InputStream input = Files.newInputStream(source)) {
                checkCancelled(cancelled);
                Packet ready = request(MessageType.FILE_BEGIN, MessageType.FILE_READY, Map.of(
                        "conversationId", conversationId, "fileName", name, "sizeBytes", size, "kind", kind.name()));
                String uploadId = ready.data().path("uploadId").asText();
                boolean published = false;
                try {
                    int chunkSize = Math.min(uploadChunkBytes, ready.data().path("chunkBytes").asInt());
                    if (chunkSize <= 0) throw new IOException("Máy chủ trả về kích thước phần tệp không hợp lệ.");
                    long offset = 0;
                    int lastPercent = 0;
                    while (offset < size) {
                        checkCancelled(cancelled);
                        int expected = (int) Math.min(chunkSize, size - offset);
                        byte[] chunk = input.readNBytes(expected);
                        if (chunk.length != expected) throw new IOException("Tệp gốc đã thay đổi trong khi gửi.");
                        digest.update(chunk);
                        Packet reply = request(MessageType.FILE_CHUNK, MessageType.FILE_PROGRESS, Map.of(
                                "uploadId", uploadId, "offset", offset, "chunk", Base64.getEncoder().encodeToString(chunk)));
                        offset += chunk.length;
                        if (reply.data().path("received").asLong(-1) != offset) {
                            throw new IOException("Máy chủ chưa nhận đủ dữ liệu tệp.");
                        }
                        lastPercent = reportProgress(progress, lastPercent, offset, size);
                    }
                    if (input.read() != -1) throw new IOException("Tệp gốc đã thay đổi trong khi gửi.");
                    checkCancelled(cancelled);
                    Packet result = request(MessageType.FILE_END, MessageType.MESSAGE,
                            Map.of("uploadId", uploadId, "sha256", HexFormat.of().formatHex(digest.digest())));
                    published = true;
                    return JsonUtil.treeToValue(result.data(), MessageDto.class);
                } finally {
                    if (!published) cancelOnServer(uploadId);
                }
            }
        });
    }

    public CompletableFuture<byte[]> preview(long messageId) {
        return CompletableFuture.completedFuture(null).thenComposeAsync(ignored ->
                sendRequest(MessageType.FILE_PREVIEW, Map.of("messageId", messageId)), previewExecutor).thenApply(reply -> {
            if (reply.type() != MessageType.FILE_PREVIEW) {
                throw new CompletionException(new IOException("Máy chủ không trả về ảnh xem trước."));
            }
            return Base64.getDecoder().decode(reply.data().path("image").asText());
        });
    }

    public Transfer<Path> download(MessageDto message, DoubleConsumer progress) {
        AttachmentDto attachment = message.attachment();
        return start(cancelled -> {
            if (attachment == null || attachment.sizeBytes() < 0) throw new IOException("Thông tin tệp không hợp lệ.");
            Files.createDirectories(downloadDirectory);
            Path partial = Files.createTempFile(downloadDirectory, "download-", ".part");
            try {
                MessageDigest digest = FileDigests.sha256();
                long size = attachment.sizeBytes();
                long offset = 0;
                int lastPercent = 0;
                try (OutputStream output = Files.newOutputStream(partial)) {
                    do {
                        checkCancelled(cancelled);
                        Packet packet = request(MessageType.FILE_DOWNLOAD, MessageType.FILE_CHUNK,
                                Map.of("messageId", message.id(), "offset", offset));
                        byte[] chunk = Base64.getDecoder().decode(packet.data().path("chunk").asText());
                        if (packet.data().path("offset").asLong(-1) != offset || chunk.length > size - offset
                                || (chunk.length == 0 && offset < size)) {
                            throw new IOException("Dữ liệu tải về không đúng kích thước hoặc thứ tự.");
                        }
                        output.write(chunk);
                        digest.update(chunk);
                        offset += chunk.length;
                        lastPercent = reportProgress(progress, lastPercent, offset, size);
                    } while (offset < size);
                }
                checkCancelled(cancelled);
                if (!HexFormat.of().formatHex(digest.digest()).equalsIgnoreCase(attachment.sha256())) {
                    throw new IOException("Mã SHA-256 của tệp tải về không khớp.");
                }
                return saveDownload(partial, FileNames.safeName(attachment.fileName()));
            } finally {
                Files.deleteIfExists(partial);
            }
        });
    }

    private Path saveDownload(Path partial, String name) throws IOException {
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        for (int suffix = 0; ; suffix++) {
            String candidate = suffix == 0 ? name : stem + " (" + suffix + ")" + extension;
            try {
                return Files.move(partial, downloadDirectory.resolve(candidate));
            } catch (FileAlreadyExistsException ignored) {
                // Try the next unused name without overwriting an existing download.
            }
        }
    }

    private Packet request(MessageType type, MessageType response, Map<String, ?> data) throws IOException, InterruptedException {
        CompletableFuture<Packet> reply = sendRequest(type, data);
        try {
            Packet packet = reply.get();
            if (packet.type() != response) throw new IOException("Máy chủ trả lời sai loại dữ liệu tệp.");
            return packet;
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof TimeoutException) {
                throw new IOException("Hết thời gian chờ máy chủ truyền tệp.", exception.getCause());
            }
            throw new IOException(exception.getCause().getMessage(), exception.getCause());
        } catch (InterruptedException exception) {
            reply.cancel(false);
            throw exception;
        }
    }

    private CompletableFuture<Packet> sendRequest(MessageType type, Map<String, ?> data) {
        String id = UUID.randomUUID().toString();
        CompletableFuture<Packet> reply = new CompletableFuture<>();
        pending.put(id, reply);
        reply.orTimeout(30, TimeUnit.SECONDS).whenComplete((packet, error) -> pending.remove(id, reply));
        try {
            tcp.send(Packet.of(type, id, data));
        } catch (IOException exception) {
            reply.completeExceptionally(exception);
        }
        return reply;
    }

    private void receive(Packet packet) {
        if (packet.requestId() == null) return;
        CompletableFuture<Packet> reply = pending.get(packet.requestId());
        if (reply == null) return;
        if (packet.type() == MessageType.ERROR) {
            reply.completeExceptionally(new IOException(packet.data().path("message").asText("Máy chủ từ chối truyền tệp.")));
        } else {
            reply.complete(packet);
        }
    }

    private void cancelOnServer(String uploadId) {
        try {
            tcp.send(Packet.of(MessageType.FILE_CANCEL, null, Map.of("uploadId", uploadId)));
        } catch (IOException ignored) {
            // The server discards the partial upload when the connection closes.
        }
    }

    private <T> Transfer<T> start(TransferJob<T> job) {
        AtomicBoolean cancelled = new AtomicBoolean();
        if (!busy.compareAndSet(false, true)) {
            return new Transfer<>(CompletableFuture.failedFuture(new IOException("Đang truyền một tệp khác.")), () -> {});
        }
        CompletableFuture<T> result;
        try {
            result = CompletableFuture.supplyAsync(() -> {
                try {
                    return job.run(cancelled);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new CancellationException("Đã hủy truyền tệp.");
                } catch (IOException exception) {
                    throw new CompletionException(exception);
                } finally {
                    busy.set(false);
                }
            }, executor);
        } catch (RejectedExecutionException exception) {
            busy.set(false);
            result = CompletableFuture.failedFuture(new IOException("Phiên truyền tệp đã kết thúc."));
        }
        return new Transfer<>(result, () -> cancelled.set(true));
    }

    private static void checkCancelled(AtomicBoolean cancelled) {
        if (cancelled.get()) throw new CancellationException("Đã hủy truyền tệp.");
    }

    private static int reportProgress(DoubleConsumer progress, int lastPercent, long done, long size) {
        int percent = size == 0 ? 100 : (int) (100.0 * done / size);
        if (percent != lastPercent) progress.accept(percent / 100.0);
        return percent;
    }

    private void failPending(IOException error) {
        pending.values().forEach(reply -> reply.completeExceptionally(error));
    }

    @Override public void close() {
        failPending(new IOException("Phiên truyền tệp đã kết thúc."));
        executor.shutdown();
        previewExecutor.shutdown();
    }

    public record Transfer<T>(CompletableFuture<T> result, Runnable cancel) { }

    @FunctionalInterface
    private interface TransferJob<T> {
        T run(AtomicBoolean cancelled) throws IOException, InterruptedException;
    }
}
