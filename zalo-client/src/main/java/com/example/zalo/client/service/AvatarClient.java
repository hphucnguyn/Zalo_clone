package com.example.zalo.client.service;

import com.example.zalo.client.net.TcpClient;
import com.example.zalo.common.protocol.MessageType;
import com.example.zalo.common.protocol.Packet;
import com.example.zalo.common.util.AvatarThumbnail;
import javafx.scene.image.Image;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/** Fetches one small image per sender and conversation, and invalidates it when the owner changes it. */
public final class AvatarClient {
    private final TcpClient tcp;
    private final Map<String, CompletableFuture<Packet>> pending = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<Runnable> changeListeners = new CopyOnWriteArrayList<>();
    private final Map<AvatarKey, CompletableFuture<Image>> images = new LinkedHashMap<>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<AvatarKey, CompletableFuture<Image>> eldest) {
            return size() > 128;
        }
    };

    AvatarClient(TcpClient tcp) {
        this.tcp = tcp;
        tcp.addPacketConsumer(this::receive);
        tcp.addDisconnectConsumer(error -> pending.values().forEach(future -> future.completeExceptionally(error)));
    }

    public CompletableFuture<Image> image(long userId, long conversationId) {
        synchronized (images) {
            return images.computeIfAbsent(new AvatarKey(userId, conversationId), ignored ->
                    CompletableFuture.completedFuture(null).thenComposeAsync(nothing -> request(MessageType.AVATAR_GET,
                            Map.of("userId", userId, "conversationId", conversationId))).thenApply(packet -> {
                        String encoded = packet.data().path("image").asText();
                        return encoded.isEmpty() ? null : new Image(new ByteArrayInputStream(Base64.getDecoder().decode(encoded)));
                    }));
        }
    }

    public CompletableFuture<Void> upload(Path file) {
        return CompletableFuture.supplyAsync(() -> {
            try (var input = Files.newInputStream(file)) {
                byte[] thumbnail = AvatarThumbnail.create(input.readNBytes(AvatarThumbnail.MAX_SOURCE_BYTES + 1));
                return Base64.getEncoder().encodeToString(thumbnail);
            } catch (IOException exception) {
                throw new CompletionException(exception);
            }
        }).thenCompose(image -> request(MessageType.AVATAR_SET, Map.of("image", image))).thenApply(ignored -> null);
    }

    public void onChange(Runnable listener) {
        changeListeners.add(listener);
    }

    private CompletableFuture<Packet> request(MessageType type, Map<String, ?> data) {
        String requestId = UUID.randomUUID().toString();
        CompletableFuture<Packet> reply = new CompletableFuture<>();
        pending.put(requestId, reply);
        reply.orTimeout(15, TimeUnit.SECONDS).whenComplete((packet, error) -> pending.remove(requestId, reply));
        try {
            tcp.send(Packet.of(type, requestId, data));
        } catch (IOException exception) {
            reply.completeExceptionally(exception);
        }
        return reply;
    }

    private void receive(Packet packet) {
        if (packet.type() == MessageType.AVATAR_CHANGED) {
            long userId = packet.data().path("userId").asLong();
            synchronized (images) {
                images.keySet().removeIf(key -> key.userId() == userId);
            }
            changeListeners.forEach(Runnable::run);
        }
        if (packet.requestId() == null) return;
        CompletableFuture<Packet> reply = pending.get(packet.requestId());
        if (reply == null) return;
        if (packet.type() == MessageType.ERROR) {
            reply.completeExceptionally(new IOException(packet.data().path("message").asText("Không tải được ảnh đại diện.")));
        } else if (packet.type() == MessageType.AVATAR_CHANGED || packet.type() == MessageType.AVATAR_RESULT) {
            reply.complete(packet);
        }
    }

    private record AvatarKey(long userId, long conversationId) { }
}
