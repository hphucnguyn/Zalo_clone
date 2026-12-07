package com.example.zalo.server.handler;

import com.example.zalo.common.protocol.ErrorCode;
import com.example.zalo.common.protocol.MessageType;
import com.example.zalo.common.protocol.Packet;
import com.example.zalo.common.util.AvatarThumbnail;
import com.example.zalo.server.net.PacketWriter;
import com.example.zalo.server.repository.ConversationRepository;
import com.example.zalo.server.repository.UserRepository;
import com.example.zalo.server.session.ClientSession;
import com.example.zalo.server.session.SessionRegistry;

import java.io.IOException;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;

/** Provides chat-scoped avatar reads and updates the authenticated account's own photo. */
public final class AvatarHandler implements PacketHandler {
    private final UserRepository users;
    private final ConversationRepository conversations;
    private final SessionRegistry sessions;
    private final PacketWriter writer;

    public AvatarHandler(UserRepository users, ConversationRepository conversations, SessionRegistry sessions, PacketWriter writer) {
        this.users = users;
        this.conversations = conversations;
        this.sessions = sessions;
        this.writer = writer;
    }

    @Override
    public void handle(ClientSession session, Packet packet) throws IOException {
        if (packet.type() == MessageType.AVATAR_GET) {
            fetch(session, packet);
        } else {
            update(session, packet);
        }
    }

    private void fetch(ClientSession session, Packet packet) throws IOException {
        long userId = packet.data().path("userId").asLong(-1);
        long conversationId = packet.data().path("conversationId").asLong(0);
        Optional<UserRepository.UserAvatar> avatar = users.findChatAvatar(session.authenticatedUser().id(), conversationId, userId);
        if (avatar.isEmpty()) {
            error(session, packet, ErrorCode.UNAUTHORIZED, "Không có quyền xem ảnh đại diện này.");
            return;
        }
        byte[] image = avatar.get().image();
        String encoded = image == null ? "" : Base64.getEncoder().encodeToString(image);
        writer.write(session, Packet.of(MessageType.AVATAR_RESULT, packet.requestId(), Map.of("image", encoded)));
    }

    private void update(ClientSession session, Packet packet) throws IOException {
        String encoded = packet.data().path("image").asText();
        if (encoded.length() > (AvatarThumbnail.MAX_THUMBNAIL_BYTES + 2) / 3 * 4) {
            error(session, packet, ErrorCode.TOO_LARGE, "Ảnh đại diện vượt kích thước cho phép.");
            return;
        }
        byte[] thumbnail;
        try {
            thumbnail = AvatarThumbnail.create(Base64.getDecoder().decode(encoded));
        } catch (IOException | RuntimeException exception) {
            error(session, packet, ErrorCode.UNSUPPORTED_FILE_TYPE, "Không đọc được ảnh đại diện JPG hoặc PNG.");
            return;
        }
        long ownerId = session.authenticatedUser().id();
        users.saveAvatar(ownerId, thumbnail);
        Map<String, Long> data = Map.of("userId", ownerId);
        Packet changed = Packet.of(MessageType.AVATAR_CHANGED, null, data);
        for (long related : conversations.relatedUserIds(ownerId)) {
            publish(related, changed, session);
        }
        publish(ownerId, changed, session);
        writer.write(session, Packet.of(MessageType.AVATAR_CHANGED, packet.requestId(), data));
    }

    private void publish(long userId, Packet packet, ClientSession origin) {
        for (ClientSession recipient : sessions.findByUserId(userId)) {
            if (recipient == origin) continue;
            try {
                writer.write(recipient, packet);
            } catch (IOException ignored) {
                sessions.unregister(recipient);
            }
        }
    }

    private void error(ClientSession session, Packet packet, ErrorCode code, String message) throws IOException {
        writer.write(session, Packet.of(MessageType.ERROR, packet.requestId(), Map.of("code", code.name(), "message", message)));
    }
}
