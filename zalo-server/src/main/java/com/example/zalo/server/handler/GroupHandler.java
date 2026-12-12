package com.example.zalo.server.handler;

import com.fasterxml.jackson.databind.JsonNode;
import com.example.zalo.common.model.ConversationDto;
import com.example.zalo.common.model.UserDto;
import com.example.zalo.common.protocol.ErrorCode;
import com.example.zalo.common.protocol.MessageType;
import com.example.zalo.common.protocol.Packet;
import com.example.zalo.server.net.PacketWriter;
import com.example.zalo.server.repository.ConversationRepository;
import com.example.zalo.server.service.GroupService;
import com.example.zalo.server.session.ClientSession;
import com.example.zalo.server.session.SessionRegistry;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Group creation and membership operations, plus system notifications to remaining members. */
public final class GroupHandler implements PacketHandler {
    private final GroupService groups;
    private final ConversationRepository conversations;
    private final SessionRegistry sessions;
    private final PacketWriter writer;

    public GroupHandler(GroupService groups, ConversationRepository conversations,
                        SessionRegistry sessions, PacketWriter writer) {
        this.groups = Objects.requireNonNull(groups); this.conversations = Objects.requireNonNull(conversations);
        this.sessions = Objects.requireNonNull(sessions); this.writer = Objects.requireNonNull(writer);
    }

    @Override public void handle(ClientSession session, Packet packet) throws IOException {
        try {
            switch (packet.type()) {
                case CREATE_GROUP -> create(session, packet);
                case ADD_MEMBER -> add(session, packet);
                case REMOVE_MEMBER -> remove(session, packet);
                case LEAVE_GROUP -> leave(session, packet);
                default -> throw new IllegalArgumentException("Unsupported group operation");
            }
        } catch (GroupService.UnauthorizedGroupException exception) {
            error(session, packet, ErrorCode.UNAUTHORIZED, "Chỉ trưởng nhóm mới có thể thực hiện thao tác này.");
        } catch (IllegalArgumentException exception) {
            error(session, packet, ErrorCode.VALIDATION_FAILED, "Thao tác không hợp lệ. Kiểm tra tên nhóm hoặc thành viên.");
        }
    }

    private void create(ClientSession session, Packet packet) throws IOException {
        UserDto owner = session.authenticatedUser();
        String name = packet.data().path("name").asText(null);
        JsonNode initialMembers = packet.data().get("memberIds");
        ConversationDto group = initialMembers == null ? groups.create(owner, name)
                : groups.create(owner, name, memberIds(initialMembers));
        try {
            writer.write(session, Packet.of(MessageType.GROUP_CREATED, packet.requestId(), Map.of("conversation", group)));
        } finally {
            Packet update = Packet.of(MessageType.CONVERSATION_UPDATED, null,
                    Map.of("conversationId", group.id(), "action", "GROUP_CREATED"));
            for (ConversationDto.Member member : group.members()) {
                for (ClientSession recipient : sessions.findByUserId(member.user().id())) {
                    if (recipient != session) writeNotification(recipient, update);
                }
            }
        }
    }

    private static List<Long> memberIds(JsonNode members) {
        if (!members.isArray()) throw new IllegalArgumentException("Expected a list of member IDs");
        List<Long> ids = new ArrayList<>();
        for (JsonNode member : members) {
            if (!member.isIntegralNumber() || !member.canConvertToLong() || member.asLong() <= 0) {
                throw new IllegalArgumentException("Invalid member ID");
            }
            ids.add(member.asLong());
        }
        return ids;
    }
    private void add(ClientSession session, Packet packet) throws IOException {
        long groupId = packet.data().path("conversationId").asLong(-1);
        UserDto added = groups.addMember(session.authenticatedUser(), groupId, packet.data().path("username").asText(null));
        publishChange(session, packet, groupId, "MEMBER_ADDED", null,
                session.authenticatedUser().displayName() + " đã thêm " + added.displayName() + " vào nhóm.");
    }
    private void remove(ClientSession session, Packet packet) throws IOException {
        long groupId = packet.data().path("conversationId").asLong(-1);
        long userId = packet.data().path("userId").asLong(-1);
        groups.removeMember(session.authenticatedUser(), groupId, userId);
        publishChange(session, packet, groupId, "MEMBER_REMOVED", userId,
                session.authenticatedUser().displayName() + " đã xóa một thành viên khỏi nhóm.");
    }
    private void leave(ClientSession session, Packet packet) throws IOException {
        long groupId = packet.data().path("conversationId").asLong(-1);
        String name = session.authenticatedUser().displayName();
        groups.leave(session.authenticatedUser(), groupId);
        publishChange(session, packet, groupId, "MEMBER_LEFT", session.authenticatedUser().id(), name + " đã rời nhóm.");
    }

    private void publishChange(ClientSession actor, Packet request, long groupId, String action,
                               Long formerMemberId, String text) throws IOException {
        Map<String, Object> data = Map.of("conversationId", groupId, "action", action);
        Packet update = Packet.of(MessageType.CONVERSATION_UPDATED, null, data);
        Packet system = Packet.of(MessageType.SYSTEM, null, Map.of("conversationId", groupId, "content", text));
        for (long memberId : conversations.memberIds(groupId)) {
            for (ClientSession member : sessions.findByUserId(memberId)) {
                if (member != actor) writeNotification(member, update);
                writeNotification(member, system);
            }
        }
        if (formerMemberId != null) {
            for (ClientSession formerMember : sessions.findByUserId(formerMemberId)) {
                if (formerMember != actor) writeNotification(formerMember, update);
            }
        }
        writer.write(actor, Packet.of(MessageType.CONVERSATION_UPDATED, request.requestId(), data));
    }

    private void writeNotification(ClientSession session, Packet packet) {
        try {
            writer.write(session, packet);
        } catch (IOException exception) {
            sessions.unregister(session);
        }
    }
    private void error(ClientSession session, Packet packet, ErrorCode code, String message) throws IOException {
        writer.write(session, Packet.of(MessageType.ERROR, packet.requestId(), Map.of("code", code.name(), "message", message)));
    }
}
