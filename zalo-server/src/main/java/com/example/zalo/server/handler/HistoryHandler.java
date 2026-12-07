package com.example.zalo.server.handler;

import com.example.zalo.common.protocol.ErrorCode;
import com.example.zalo.common.protocol.MessageType;
import com.example.zalo.common.protocol.Packet;
import com.example.zalo.server.net.PacketWriter;
import com.example.zalo.server.service.MessageService;
import com.example.zalo.server.session.ClientSession;
import com.example.zalo.server.session.SessionRegistry;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;

/** Returns a cursor page of persisted messages to an authenticated conversation member. */
public final class HistoryHandler implements PacketHandler {

    private final MessageService messageService;
    private final PacketWriter packetWriter;
    private final SessionRegistry sessions;

    public HistoryHandler(MessageService messageService, PacketWriter packetWriter, SessionRegistry sessions) {
        this.messageService = Objects.requireNonNull(messageService, "messageService must not be null");
        this.packetWriter = Objects.requireNonNull(packetWriter, "packetWriter must not be null");
        this.sessions = Objects.requireNonNull(sessions, "sessions must not be null");
    }

    @Override
    public void handle(ClientSession session, Packet packet) throws IOException {
        try {
            long conversationId = packet.data().path("conversationId").asLong(-1);
            MessageService.HistoryPage page = messageService.history(
                    session.authenticatedUser(),
                    conversationId,
                    packet.data().path("beforeId").asLong(0),
                    packet.data().path("afterId").asLong(-1),
                    packet.data().path("limit").asInt(50));
            packetWriter.write(session, Packet.of(MessageType.HISTORY_RESPONSE, packet.requestId(), Map.of(
                    "messages", page.messages(),
                    "hasMore", page.hasMore())));
            if (!packet.data().path("checkOnly").asBoolean()) {
                messageService.markHistoryDelivered(conversationId, session.authenticatedUser().id(), page.messages())
                        .forEach(update -> ReceiptNotifier.notifySender(update, sessions, packetWriter));
            }
        } catch (MessageService.UnauthorizedConversationException exception) {
            sendError(session, packet.requestId(), ErrorCode.UNAUTHORIZED, "Không có quyền xem hội thoại này.");
        } catch (IllegalArgumentException exception) {
            sendError(session, packet.requestId(), ErrorCode.VALIDATION_FAILED, "Yêu cầu lịch sử không hợp lệ.");
        }
    }

    private void sendError(ClientSession session, String requestId, ErrorCode code, String message) throws IOException {
        packetWriter.write(session, Packet.of(MessageType.ERROR, requestId, Map.of("code", code.name(), "message", message)));
    }
}
