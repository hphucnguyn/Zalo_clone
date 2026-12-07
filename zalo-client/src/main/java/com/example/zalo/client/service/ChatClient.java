package com.example.zalo.client.service;

import com.example.zalo.client.net.TcpClient;
import com.example.zalo.client.cache.MessageCache;
import com.example.zalo.common.model.ConversationDto;
import com.example.zalo.common.model.MessageDto;
import com.example.zalo.common.model.MessageStatus;
import com.example.zalo.common.model.UserDto;
import com.example.zalo.common.protocol.MessageType;
import com.example.zalo.common.protocol.Packet;
import com.example.zalo.common.util.JsonUtil;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.BiConsumer;

/** Client-side protocol facade for direct conversations and realtime messages. */
public final class ChatClient {

    private final TcpClient tcpClient;
    private final ConcurrentMap<String, CompletableFuture<ConversationDto>> pendingDirects = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, CompletableFuture<HistoryPage>> pendingHistory = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, CompletableFuture<ConversationDto>> pendingGroups = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, CompletableFuture<List<ConversationDto>>> pendingLists = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, CompletableFuture<Void>> pendingMembershipChanges = new ConcurrentHashMap<>();
    private final Set<Long> knownConversations = new HashSet<>();
    private final Set<Long> discoveringConversations = new HashSet<>();
    private final CopyOnWriteArrayList<Consumer<List<ConversationDto>>> conversationConsumers = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<BiConsumer<Long, String>> systemConsumers = new CopyOnWriteArrayList<>();
    private final ConcurrentMap<Long, CopyOnWriteArrayList<MessageDto>> messagesByConversation = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<Consumer<MessageDto>> messageConsumers = new CopyOnWriteArrayList<>();
    private final ConcurrentMap<Long, MessageStatus> statusesByMessage = new ConcurrentHashMap<>();
    private final ConcurrentMap<Long, Boolean> presenceByUser = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<Consumer<Long>> statusConsumers = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<Consumer<Long>> presenceConsumers = new CopyOnWriteArrayList<>();
    private volatile MessageCache messageCache;
    private volatile UserDto currentUser;

    public ChatClient(TcpClient tcpClient) {
        this.tcpClient = tcpClient;
        tcpClient.addPacketConsumer(this::handlePacket);
        tcpClient.addDisconnectConsumer(this::handleDisconnect);
    }

    public CompletableFuture<ConversationDto> openDirect(String username) {
        return request(MessageType.OPEN_DIRECT, Map.of("username", username), pendingDirects);
    }

    public void sendText(long conversationId, String content) throws IOException {
        tcpClient.send(Packet.of(MessageType.SEND_MESSAGE, UUID.randomUUID().toString(), Map.of(
                "conversationId", conversationId,
                "content", content)));
    }

    public CompletableFuture<ConversationDto> createGroup(String name) {
        return request(MessageType.CREATE_GROUP, Map.of("name", name), pendingGroups);
    }

    public CompletableFuture<Void> addMember(long conversationId, String username) {
        return request(MessageType.ADD_MEMBER, Map.of("conversationId", conversationId, "username", username), pendingMembershipChanges);
    }

    public CompletableFuture<Void> removeMember(long conversationId, long userId) {
        return request(MessageType.REMOVE_MEMBER, Map.of("conversationId", conversationId, "userId", userId), pendingMembershipChanges);
    }

    public CompletableFuture<Void> leaveGroup(long conversationId) {
        return request(MessageType.LEAVE_GROUP, Map.of("conversationId", conversationId), pendingMembershipChanges);
    }

    public CompletableFuture<List<ConversationDto>> refreshConversations() {
        return request(MessageType.LIST_CONVERSATIONS, Map.of(), pendingLists);
    }

    public CompletableFuture<HistoryPage> requestHistory(long conversationId, long beforeId, long afterId, int limit) {
        Map<String, Object> data = new HashMap<>();
        data.put("conversationId", conversationId);
        data.put("limit", limit);
        if (beforeId > 0) {
            data.put("beforeId", beforeId);
        }
        if (afterId > 0) {
            data.put("afterId", afterId);
        }
        return request(MessageType.HISTORY_REQUEST, data, pendingHistory);
    }

    private <T> CompletableFuture<T> request(MessageType type, Map<String, ?> data,
                                              ConcurrentMap<String, CompletableFuture<T>> pending) {
        String requestId = UUID.randomUUID().toString();
        CompletableFuture<T> future = new CompletableFuture<>();
        pending.put(requestId, future);
        try {
            tcpClient.send(Packet.of(type, requestId, data));
        } catch (IOException exception) {
            pending.remove(requestId);
            future.completeExceptionally(exception);
        }
        return future;
    }

    public CompletableFuture<List<MessageDto>> loadCachedMessages(long conversationId, int limit) {
        MessageCache cache = messageCache;
        if (cache == null) {
            return CompletableFuture.completedFuture(messages(conversationId));
        }
        return cache.loadRecent(conversationId, limit).thenApply(messages -> {
            mergeMessages(messages);
            return this.messages(conversationId);
        });
    }

    public CompletableFuture<List<ConversationDto>> loadCachedConversations() {
        MessageCache cache = messageCache;
        if (cache == null) {
            return CompletableFuture.completedFuture(List.of());
        }
        return cache.loadConversations();
    }

    public CompletableFuture<HistoryPage> syncNewMessages(long conversationId, int limit) {
        MessageCache cache = messageCache;
        if (cache == null) {
            long latest = messages(conversationId).stream().mapToLong(MessageDto::id).max().orElse(0);
            return requestHistory(conversationId, 0, latest, limit);
        }
        return cache.lastMessageId(conversationId)
                .thenCompose(lastId -> requestHistory(conversationId, 0, lastId, limit));
    }

    public void attachCache(MessageCache cache) {
        this.messageCache = cache;
    }

    public void resetSession() {
        messagesByConversation.clear();
        statusesByMessage.clear();
        presenceByUser.clear();
        pendingDirects.clear();
        pendingHistory.clear();
        pendingGroups.clear();
        currentUser = null;
    }

    public void setCurrentUser(UserDto user) {
        currentUser = user;
    }

    public MessageStatus status(long messageId) {
        return statusesByMessage.getOrDefault(messageId, MessageStatus.SENT);
    }

    public boolean isOnline(long userId) {
        return presenceByUser.getOrDefault(userId, false);
    }

    public void addStatusConsumer(Consumer<Long> consumer) {
        statusConsumers.add(consumer);
    }

    public void addPresenceConsumer(Consumer<Long> consumer) {
        presenceConsumers.add(consumer);
    }

    public void addConversationConsumer(Consumer<List<ConversationDto>> consumer) {
        conversationConsumers.add(consumer);
    }

    public void addSystemConsumer(BiConsumer<Long, String> consumer) {
        systemConsumers.add(consumer);
    }

    public void markSeen(MessageDto message) {
        UserDto user = currentUser;
        if (user == null || message.senderId() == user.id()) {
            return;
        }
        try {
            tcpClient.send(Packet.of(MessageType.MARK_SEEN, UUID.randomUUID().toString(), Map.of(
                    "messageId", message.id(), "conversationId", message.conversationId())));
        } catch (IOException ignored) {
            // Offline clients cannot update receipts; the next open chat can retry.
        }
    }

        public List<MessageDto> messages(long conversationId) {
        // 1. Lấy dữ liệu từ RAM (nếu có tin nhắn mới vừa gửi/nhận)
        List<MessageDto> inMemory = messagesByConversation.getOrDefault(conversationId, new CopyOnWriteArrayList<>());
        
        // 2. Nếu RAM có dữ liệu, trả về luôn
        if (!inMemory.isEmpty()) {
            return List.copyOf(inMemory);
        }
        
        // 3. Nếu RAM trống (vừa mới đăng nhập), đọc từ SQLite lên
        MessageCache cache = this.messageCache;
        if (cache != null) {
            try {
                // Gọi loadRecent và chờ kết quả (chờ tối đa 1 giây để không bị treo giao diện)
                List<MessageDto> fromDb = cache.loadRecent(conversationId, 50).get(1, java.util.concurrent.TimeUnit.SECONDS);
                if (!fromDb.isEmpty()) {
                    // Lưu lại vào RAM để lần sau lấy cho nhanh
                    mergeMessages(fromDb); 
                    return fromDb;
                }
            } catch (Exception e) {
                // Bỏ qua lỗi timeout để không treo app
            }
        }
        
        // 4. Nếu cả 2 đều rỗng, trả về danh sách rỗng
        return List.of();
    }

    public void addMessageConsumer(Consumer<MessageDto> consumer) {
        messageConsumers.add(consumer);
    }

    private void handlePacket(Packet packet) {
        if (packet.type() == MessageType.ERROR) {
            if (packet.requestId() == null) {
                return;
            }
            IOException error = new IOException(packet.data().path("message").asText("Server error"));
            CompletableFuture<ConversationDto> direct = pendingDirects.remove(packet.requestId());
            if (direct != null) {
                direct.completeExceptionally(error);
            }
            CompletableFuture<HistoryPage> history = pendingHistory.remove(packet.requestId());
            if (history != null) {
                history.completeExceptionally(error);
            }
            CompletableFuture<ConversationDto> group = pendingGroups.remove(packet.requestId());
            if (group != null) group.completeExceptionally(error);
            CompletableFuture<List<ConversationDto>> list = pendingLists.remove(packet.requestId());
            if (list != null) list.completeExceptionally(error);
            CompletableFuture<Void> membership = pendingMembershipChanges.remove(packet.requestId());
            if (membership != null) membership.completeExceptionally(error);
            return;
        }
        if (packet.type() == MessageType.DIRECT_OPENED) {
            CompletableFuture<ConversationDto> pending = pendingDirects.remove(packet.requestId());
            if (pending == null) {
                return;
            }
            if (!packet.data().path("success").asBoolean(false)) {
                pending.completeExceptionally(new IOException(packet.data().path("message").asText("Không thể mở hội thoại.")));
                return;
            }
            pending.complete(saveConversation(packet));
            return;
        }
        if (packet.type() == MessageType.GROUP_CREATED) {
            CompletableFuture<ConversationDto> pending = pendingGroups.remove(packet.requestId());
            if (pending != null) pending.complete(saveConversation(packet));
            return;
        }
        if (packet.type() == MessageType.CONVERSATIONS_LIST) {
            CompletableFuture<List<ConversationDto>> pending = pendingLists.remove(packet.requestId());
            if (pending == null) return;
            List<ConversationDto> conversations = List.of(JsonUtil.treeToValue(
                    packet.data().path("conversations"), ConversationDto[].class));
            knownConversations.clear();
            conversations.forEach(conversation -> knownConversations.add(conversation.id()));
            MessageCache cache = messageCache;
            if (cache != null) cache.replaceConversations(conversations);
            conversationConsumers.forEach(consumer -> consumer.accept(conversations));
            pending.complete(conversations);
            return;
        }
        if (packet.type() == MessageType.CONVERSATION_UPDATED) {
            refreshConversations();
            if (packet.requestId() != null) {
                CompletableFuture<Void> pending = pendingMembershipChanges.remove(packet.requestId());
                if (pending != null) pending.complete(null);
            }
            return;
        }
        if (packet.type() == MessageType.SYSTEM) {
            long conversationId = packet.data().path("conversationId").asLong();
            String content = packet.data().path("content").asText();
            systemConsumers.forEach(consumer -> consumer.accept(conversationId, content));
            return;
        }
        if (packet.type() == MessageType.MESSAGE) {
            MessageDto message = JsonUtil.treeToValue(packet.data(), MessageDto.class);
            if (mergeMessage(message)) {
                saveToCache(List.of(message));
                notifyMessageConsumers(message);
            }
            long id = message.conversationId();
            if (!knownConversations.contains(id) && discoveringConversations.add(id)) {
                refreshConversations().whenComplete((list, error) -> discoveringConversations.remove(id));
            }
            return;
        }
        if (packet.type() == MessageType.MESSAGE_STATUS) {
            long messageId = packet.data().path("messageId").asLong(-1);
            if (messageId > 0) {
                MessageStatus status = MessageStatus.valueOf(packet.data().path("status").asText("SENT"));
                statusesByMessage.merge(messageId, status,
                        (previous, next) -> next.ordinal() > previous.ordinal() ? next : previous);
                for (Consumer<Long> consumer : statusConsumers) {
                    consumer.accept(messageId);
                }
            }
            return;
        }
        if (packet.type() == MessageType.PRESENCE) {
            long userId = packet.data().path("userId").asLong(-1);
            if (userId > 0) {
                presenceByUser.put(userId, packet.data().path("online").asBoolean(false));
                for (Consumer<Long> consumer : presenceConsumers) {
                    consumer.accept(userId);
                }
            }
            return;
        }
        if (packet.type() == MessageType.HISTORY_RESPONSE) {
            CompletableFuture<HistoryPage> pending = pendingHistory.remove(packet.requestId());
            if (pending == null) {
                return;
            }
            List<MessageDto> messages = new java.util.ArrayList<>();
            packet.data().path("messages").forEach(node -> messages.add(JsonUtil.treeToValue(node, MessageDto.class)));
            mergeMessages(messages);
            saveToCache(messages);
            pending.complete(new HistoryPage(List.copyOf(messages), packet.data().path("hasMore").asBoolean(false)));
        }
    }

    private ConversationDto saveConversation(Packet packet) {
        ConversationDto conversation = JsonUtil.treeToValue(packet.data().path("conversation"), ConversationDto.class);
        knownConversations.add(conversation.id());
        MessageCache cache = messageCache;
        if (cache != null) cache.saveConversation(conversation);
        return conversation;
    }

    private void handleDisconnect(Throwable cause) {
        IOException disconnected = new IOException("Disconnected from server", cause);
        pendingDirects.forEach((id, future) -> future.completeExceptionally(disconnected));
        pendingDirects.clear();
        pendingHistory.forEach((id, future) -> future.completeExceptionally(disconnected));
        pendingHistory.clear();
        pendingGroups.forEach((id, future) -> future.completeExceptionally(disconnected));
        pendingGroups.clear();
        pendingLists.forEach((id, future) -> future.completeExceptionally(disconnected));
        pendingLists.clear();
        pendingMembershipChanges.forEach((id, future) -> future.completeExceptionally(disconnected));
        pendingMembershipChanges.clear();
    }

    private void mergeMessages(List<MessageDto> messages) {
        for (MessageDto message : messages) {
            mergeMessage(message);
        }
    }

    private boolean mergeMessage(MessageDto message) {
        CopyOnWriteArrayList<MessageDto> conversationMessages = messagesByConversation
                .computeIfAbsent(message.conversationId(), ignored -> new CopyOnWriteArrayList<>());
        if (conversationMessages.stream().anyMatch(existing -> existing.id() == message.id())) {
            return false;
        }
        conversationMessages.add(message);
        conversationMessages.sort(java.util.Comparator.comparingLong(MessageDto::id));
        return true;
    }

    private void saveToCache(List<MessageDto> messages) {
        MessageCache cache = messageCache;
        if (cache != null && !messages.isEmpty()) {
            cache.saveMessages(messages).exceptionally(ignored -> null);
        }
    }

    private void notifyMessageConsumers(MessageDto message) {
        for (Consumer<MessageDto> consumer : messageConsumers) {
            consumer.accept(message);
        }
    }
}
