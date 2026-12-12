package com.example.zalo.client.service;

import com.example.zalo.client.net.TcpClient;
import com.example.zalo.client.cache.MessageCache;
import com.example.zalo.common.model.ConversationDto;
import com.example.zalo.common.model.ConversationSummary;
import com.example.zalo.common.model.MessageDto;
import com.example.zalo.common.model.MessageStatus;
import com.example.zalo.common.model.UserDto;
import com.example.zalo.common.protocol.MessageType;
import com.example.zalo.common.protocol.Packet;
import com.example.zalo.common.util.JsonUtil;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.OptionalLong;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.BiConsumer;

/** Client-side protocol facade for direct conversations and realtime messages. */
public final class ChatClient implements AutoCloseable {

    private final TcpClient tcpClient;
    private final AttachmentClient attachments;
    private final AvatarClient avatars;
    private final ConcurrentMap<String, CompletableFuture<ConversationDto>> pendingDirects = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, CompletableFuture<HistoryPage>> pendingHistory = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, CompletableFuture<ConversationDto>> pendingGroups = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, CompletableFuture<List<ConversationDto>>> pendingLists = new ConcurrentHashMap<>();
    private final AtomicBoolean summaryRefreshScheduled = new AtomicBoolean();
    private volatile Map<Long, ConversationSummary> summariesByConversation = Map.of();
    private final ConcurrentMap<String, CompletableFuture<Void>> pendingMembershipChanges = new ConcurrentHashMap<>();
    private final Set<Long> knownConversations = new HashSet<>();
    private final Set<Long> discoveringConversations = new HashSet<>();
    private final CopyOnWriteArrayList<Consumer<List<ConversationDto>>> conversationConsumers = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<BiConsumer<Long, String>> systemConsumers = new CopyOnWriteArrayList<>();
    private final ConcurrentMap<Long, NavigableMap<Long, MessageDto>> messagesByConversation = new ConcurrentHashMap<>();
    private final ConcurrentMap<Long, Long> historyCheckpoints = new ConcurrentHashMap<>();
    private final ConcurrentMap<Long, CompletableFuture<Long>> historySyncs = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<Consumer<MessageDto>> messageConsumers = new CopyOnWriteArrayList<>();
    private final ConcurrentMap<Long, MessageStatus> statusesByMessage = new ConcurrentHashMap<>();
    private final Set<Long> reportedSeen = ConcurrentHashMap.newKeySet();
    private final ConcurrentMap<Long, Boolean> presenceByUser = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<Runnable> statusConsumers = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<Consumer<Long>> presenceConsumers = new CopyOnWriteArrayList<>();
    private volatile MessageCache messageCache;
    private volatile UserDto currentUser;

    public ChatClient(TcpClient tcpClient) {
        this(tcpClient, Path.of("downloads"), 32_768);
    }

    public ChatClient(TcpClient tcpClient, Path downloadDirectory, int uploadChunkBytes) {
        this.tcpClient = tcpClient;
        tcpClient.addPacketConsumer(this::handlePacket);
        tcpClient.addDisconnectConsumer(this::handleDisconnect);
        this.attachments = new AttachmentClient(tcpClient, downloadDirectory, uploadChunkBytes);
        this.avatars = new AvatarClient(tcpClient);
    }

    public AttachmentClient attachments() {
        return attachments;
    }

    public AvatarClient avatars() {
        return avatars;
    }

    @Override
    public void close() {
        attachments.close();
    }

    public CompletableFuture<ConversationDto> openDirect(String username) {
        return request(MessageType.OPEN_DIRECT, Map.of("username", username), pendingDirects);
    }

    public void sendText(long conversationId, String content) throws IOException {
        tcpClient.send(Packet.of(MessageType.SEND_MESSAGE, UUID.randomUUID().toString(), Map.of(
                "conversationId", conversationId,
                "content", content)));
    }

    public CompletableFuture<ConversationDto> createGroup(String name, List<Long> memberIds) {
        return request(MessageType.CREATE_GROUP, Map.of("name", name, "memberIds", memberIds), pendingGroups);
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
        return request(MessageType.LIST_CONVERSATIONS, Map.of("includeSummaries", true), pendingLists);
    }

    public ConversationSummary conversationSummary(long conversationId) {
        return summariesByConversation.get(conversationId);
    }

    private void scheduleSummaryRefresh() {
        if (!summaryRefreshScheduled.compareAndSet(false, true)) return;
        CompletableFuture.delayedExecutor(100, TimeUnit.MILLISECONDS).execute(() -> {
            summaryRefreshScheduled.set(false);
            if (tcpClient.state() == com.example.zalo.client.state.ConnectionState.AUTHENTICATED) {
                refreshConversations();
            }
        });
    }

    public CompletableFuture<HistoryPage> loadOlderMessages(long conversationId, long beforeId, int limit) {
        return fetchHistory(conversationId, beforeId, -1, limit, false).thenApply(page -> {
            mergeMessages(page.messages());
            saveToCache(page.messages());
            refreshReceipts(conversationId, page.messages());
            return page;
        });
    }

    public CompletableFuture<Boolean> hasOlderMessages(long conversationId, long beforeId) {
        return fetchHistory(conversationId, beforeId, -1, 1, true).thenApply(page -> !page.messages().isEmpty());
    }

    private CompletableFuture<HistoryPage> fetchHistory(long conversationId, long beforeId, long afterId, int limit, boolean checkOnly) {
        Map<String, Object> data = new HashMap<>();
        data.put("conversationId", conversationId);
        data.put("limit", limit);
        if (checkOnly) data.put("checkOnly", true);
        if (beforeId > 0) {
            data.put("beforeId", beforeId);
        }
        if (afterId >= 0) {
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
        return cache.loadRecent(conversationId, limit).thenCombine(cache.loadStatuses(conversationId), (cached, statuses) -> {
            applyStatuses(statuses, false);
            mergeMessages(cached);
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

    public CompletableFuture<Void> loadCachedPreviews() {
        MessageCache cache = messageCache;
        return cache == null ? CompletableFuture.completedFuture(null)
                : cache.loadConversationPreviews().thenAccept(this::mergeMessages);
    }

    /** Returns the oldest ID of an initial recent page, or zero when continuing an established checkpoint. */
    public CompletableFuture<Long> syncNewMessages(long conversationId, int limit) {
        CompletableFuture<Long> result = new CompletableFuture<>();
        CompletableFuture<Long> running = historySyncs.putIfAbsent(conversationId, result);
        if (running != null) return running;

        historyCheckpoint(conversationId).thenCompose(checkpoint -> {
            if (checkpoint.isPresent()) return fetchMissedMessages(conversationId, checkpoint.getAsLong(), limit);
            return fetchHistory(conversationId, 0, -1, limit, false).thenCompose(page ->
                    saveHistoryPage(conversationId, page.messages(), 0).thenApply(ignored ->
                            page.messages().isEmpty() ? 0L : page.messages().get(0).id()));
        }).whenComplete((oldest, error) -> {
            historySyncs.remove(conversationId, result);
            if (error == null) result.complete(oldest);
            else result.completeExceptionally(error);
        });
        return result;
    }

    private CompletableFuture<OptionalLong> historyCheckpoint(long conversationId) {
        Long checkpoint = historyCheckpoints.get(conversationId);
        if (checkpoint != null) return CompletableFuture.completedFuture(OptionalLong.of(checkpoint));
        MessageCache cache = messageCache;
        return cache == null ? CompletableFuture.completedFuture(OptionalLong.empty())
                : cache.loadHistoryCheckpoint(conversationId);
    }

    private CompletableFuture<Long> fetchMissedMessages(long conversationId, long afterId, int limit) {
        return fetchHistory(conversationId, 0, afterId, limit, false).thenCompose(page -> {
            if (page.messages().isEmpty()) {
                return page.hasMore() ? CompletableFuture.failedFuture(new IOException("Server did not advance history cursor"))
                        : CompletableFuture.completedFuture(0L);
            }
            long last = page.messages().get(page.messages().size() - 1).id();
            if (last <= afterId) return CompletableFuture.failedFuture(new IOException("Server did not advance history cursor"));
            return saveHistoryPage(conversationId, page.messages(), afterId).thenCompose(ignored ->
                    page.hasMore() ? fetchMissedMessages(conversationId, last, limit) : CompletableFuture.completedFuture(0L));
        });
    }

    private CompletableFuture<Void> saveHistoryPage(long conversationId, List<MessageDto> messages, long previousCheckpoint) {
        long checkpoint = messages.isEmpty() ? previousCheckpoint : messages.get(messages.size() - 1).id();
        mergeMessages(messages);
        MessageCache cache = messageCache;
        CompletableFuture<Void> saved = cache == null ? CompletableFuture.completedFuture(null)
                : cache.saveHistoryPage(conversationId, messages, checkpoint, this::status);
        return saved.thenRun(() -> historyCheckpoints.merge(conversationId, checkpoint, Math::max));
    }

    public void attachCache(MessageCache cache) {
        this.messageCache = cache;
        if (cache != null) {
            saveToCache(messagesByConversation.values().stream().flatMap(messages -> messages.values().stream()).toList());
        }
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

    public void addStatusConsumer(Runnable consumer) {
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
        if (user == null || message.senderId() == user.id() || !reportedSeen.add(message.id())) {
            return;
        }
        try {
            tcpClient.send(Packet.of(MessageType.MARK_SEEN, UUID.randomUUID().toString(), Map.of(
                    "messageId", message.id(), "conversationId", message.conversationId())));
        } catch (IOException ignored) {
            reportedSeen.remove(message.id());
        }
    }

    public boolean needsSeenReceipt(MessageDto message) {
        return tcpClient.state() == com.example.zalo.client.state.ConnectionState.AUTHENTICATED
                && !reportedSeen.contains(message.id());
    }

    public void refreshReceipts(long conversationId) {
        CompletableFuture.runAsync(() -> refreshReceipts(conversationId, messages(conversationId)));
    }

    private void refreshReceipts(long conversationId, List<MessageDto> messages) {
        UserDto user = currentUser;
        if (user == null) return;
        List<Long> ids = messages.stream().filter(message -> message.senderId() == user.id()).map(MessageDto::id).toList();
        for (int from = 0; from < ids.size(); from += 100) {
            try {
                tcpClient.send(Packet.of(MessageType.RECEIPTS_REQUEST, UUID.randomUUID().toString(), Map.of(
                        "conversationId", conversationId, "messageIds", ids.subList(from, Math.min(from + 100, ids.size())))));
            } catch (IOException ignored) {
                return;
            }
        }
    }

    public List<MessageDto> messages(long conversationId) {
        NavigableMap<Long, MessageDto> messages = messagesByConversation.get(conversationId);
        return messages == null ? List.of() : List.copyOf(messages.values());
    }

    public MessageDto latestMessage(long conversationId) {
        NavigableMap<Long, MessageDto> messages = messagesByConversation.get(conversationId);
        Map.Entry<Long, MessageDto> latest = messages == null ? null : messages.lastEntry();
        return latest == null ? null : latest.getValue();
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
            Map<Long, ConversationSummary> summaries = new HashMap<>();
            packet.data().path("summaries").forEach(node -> {
                ConversationSummary summary = JsonUtil.treeToValue(node, ConversationSummary.class);
                summaries.put(summary.conversationId(), summary);
            });
            summariesByConversation = Map.copyOf(summaries);
            knownConversations.clear();
            conversations.forEach(conversation -> knownConversations.add(conversation.id()));
            MessageCache cache = messageCache;
            if (cache != null) cache.replaceConversations(conversations);
            conversationConsumers.forEach(consumer -> consumer.accept(conversations));
            pending.complete(conversations);
            return;
        }
        if (packet.type() == MessageType.CONVERSATION_UPDATED) {
            if ("READ_STATE_CHANGED".equals(packet.data().path("action").asText())) {
                scheduleSummaryRefresh();
                return;
            }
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
            boolean added = mergeMessage(message);
            if (added) {
                saveToCache(List.of(message));
                notifyMessageConsumers(message);
            }
            long id = message.conversationId();
            if (!knownConversations.contains(id) && discoveringConversations.add(id)) {
                refreshConversations().whenComplete((list, error) -> discoveringConversations.remove(id));
            } else if (added && currentUser != null && message.senderId() != currentUser.id()) {
                ConversationSummary summary = conversationSummary(id);
                if (summary == null || !summary.unread()) scheduleSummaryRefresh();
            }
            return;
        }
        if (packet.type() == MessageType.MESSAGE_STATUS) {
            long messageId = packet.data().path("messageId").asLong(-1);
            if (messageId > 0) {
                MessageStatus status = MessageStatus.valueOf(packet.data().path("status").asText("SENT"));
                applyStatuses(Map.of(messageId, status), true);
            }
            return;
        }
        if (packet.type() == MessageType.RECEIPTS_LIST) {
            Map<Long, MessageStatus> received = new HashMap<>();
            packet.data().path("statuses").fields().forEachRemaining(entry ->
                    received.put(Long.parseLong(entry.getKey()), MessageStatus.valueOf(entry.getValue().asText())));
            applyStatuses(received, true);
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
        List<Long> onlineUsers = presenceByUser.entrySet().stream().filter(Map.Entry::getValue).map(Map.Entry::getKey).toList();
        presenceByUser.clear();
        reportedSeen.clear();
        onlineUsers.forEach(id -> presenceConsumers.forEach(consumer -> consumer.accept(id)));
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
        return messagesByConversation.computeIfAbsent(message.conversationId(), ignored -> new ConcurrentSkipListMap<>())
                .putIfAbsent(message.id(), message) == null;
    }

    private void saveToCache(List<MessageDto> messages) {
        MessageCache cache = messageCache;
        if (cache != null && !messages.isEmpty()) {
            cache.saveMessages(messages, this::status).exceptionally(ignored -> null);
        }
    }

    private void applyStatuses(Map<Long, MessageStatus> updates, boolean persist) {
        Map<Long, MessageStatus> advanced = new HashMap<>();
        updates.forEach((id, status) -> statusesByMessage.compute(id, (key, previous) -> {
            MessageStatus current = previous == null ? MessageStatus.SENT : previous;
            if (status.ordinal() <= current.ordinal()) return previous;
            advanced.put(id, status);
            return status;
        }));
        if (advanced.isEmpty()) return;
        MessageCache cache = messageCache;
        if (persist && cache != null) cache.saveStatuses(advanced).exceptionally(ignored -> null);
        statusConsumers.forEach(Runnable::run);
    }

    private void notifyMessageConsumers(MessageDto message) {
        for (Consumer<MessageDto> consumer : messageConsumers) {
            consumer.accept(message);
        }
    }
}
