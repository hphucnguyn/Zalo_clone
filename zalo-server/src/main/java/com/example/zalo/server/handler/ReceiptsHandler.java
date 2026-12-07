package com.example.zalo.server.handler;

import com.example.zalo.common.protocol.ErrorCode;
import com.example.zalo.common.protocol.MessageType;
import com.example.zalo.common.protocol.Packet;
import com.example.zalo.server.net.PacketWriter;
import com.example.zalo.server.service.MessageService;
import com.example.zalo.server.session.ClientSession;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Restores receipts for messages authored by the requesting member. */
public final class ReceiptsHandler implements PacketHandler {
    private final MessageService messages;
    private final PacketWriter writer;

    public ReceiptsHandler(MessageService messages, PacketWriter writer) {
        this.messages = messages;
        this.writer = writer;
    }

    @Override
    public void handle(ClientSession session, Packet packet) throws IOException {
        var ids = packet.data().path("messageIds");
        if (!ids.isArray() || ids.size() > 100) {
            error(session, packet, ErrorCode.VALIDATION_FAILED, "Danh sách tin nhắn không hợp lệ.");
            return;
        }
        List<Long> messageIds = new ArrayList<>(ids.size());
        for (var id : ids) {
            if (!id.isIntegralNumber() || !id.canConvertToLong() || id.asLong() <= 0) {
                error(session, packet, ErrorCode.VALIDATION_FAILED, "Mã tin nhắn không hợp lệ.");
                return;
            }
            messageIds.add(id.asLong());
        }
        try {
            long conversationId = packet.data().path("conversationId").asLong(-1);
            var statuses = messages.senderStatuses(conversationId, session.authenticatedUser().id(), messageIds);
            writer.write(session, Packet.of(MessageType.RECEIPTS_LIST, packet.requestId(), Map.of("statuses", statuses)));
        } catch (MessageService.UnauthorizedConversationException exception) {
            error(session, packet, ErrorCode.UNAUTHORIZED, "Không có quyền xem trạng thái trong hội thoại này.");
        }
    }

    private void error(ClientSession session, Packet packet, ErrorCode code, String message) throws IOException {
        writer.write(session, Packet.of(MessageType.ERROR, packet.requestId(), Map.of("code", code.name(), "message", message)));
    }
}
