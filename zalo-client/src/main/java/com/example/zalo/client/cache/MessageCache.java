package com.example.zalo.client.cache;

import com.example.zalo.common.model.ConversationDto;
import com.example.zalo.common.model.AttachmentDto;
import com.example.zalo.common.model.MessageDto;
import com.example.zalo.common.model.MessageStatus;
import com.example.zalo.common.model.UserDto;
import com.example.zalo.common.util.JsonUtil;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongFunction;

/** Per-account SQLite replica of chat history. Every operation runs on one background thread. */
public final class MessageCache implements AutoCloseable {

    private final String jdbcUrl;
    private final int maxMessagesPerConversation;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private MessageCache(String jdbcUrl, int maxMessagesPerConversation) {
        this.jdbcUrl = jdbcUrl;
        this.maxMessagesPerConversation = maxMessagesPerConversation;
    }

    public static MessageCache open(Path cacheDirectory, String username, int maxMessagesPerConversation) {
        Objects.requireNonNull(cacheDirectory, "cacheDirectory must not be null");
        String safeName = Objects.requireNonNull(username, "username must not be null").replaceAll("[^a-zA-Z0-9_-]", "_");
        try {
            Files.createDirectories(cacheDirectory);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not create cache directory", exception);
        }
        MessageCache cache = new MessageCache("jdbc:sqlite:" + cacheDirectory.resolve(safeName + ".db").toAbsolutePath(), maxMessagesPerConversation);
        cache.initialize();
        return cache;
    }

    public CompletableFuture<Void> saveConversation(ConversationDto conversation) {
        return submit(() -> {
            try (Connection connection = connect(); PreparedStatement statement = upsertConversation(connection)) {
                bindConversation(statement, conversation, System.currentTimeMillis());
                statement.executeUpdate();
            }
            return null;
        });
    }

    public CompletableFuture<Void> replaceConversations(List<ConversationDto> conversations) {
        List<ConversationDto> snapshot = List.copyOf(conversations);
        return submit(() -> {
            try (Connection connection = connect(); Statement delete = connection.createStatement();
                 PreparedStatement insert = upsertConversation(connection)) {
                connection.setAutoCommit(false);
                try {
                    delete.executeUpdate("DELETE FROM cached_conversations");
                    long updatedAt = System.currentTimeMillis();
                    for (ConversationDto conversation : snapshot) {
                        bindConversation(insert, conversation, updatedAt--);
                        insert.addBatch();
                    }
                    insert.executeBatch();
                    connection.commit();
                } catch (SQLException | RuntimeException exception) {
                    connection.rollback();
                    throw exception;
                }
            }
            return null;
        });
    }

    private static PreparedStatement upsertConversation(Connection connection) throws SQLException {
        return connection.prepareStatement("""
                INSERT INTO cached_conversations (id, type, name, counterpart_id, counterpart_username,
                    counterpart_display_name, members_json, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET type = excluded.type, name = excluded.name,
                    counterpart_id = excluded.counterpart_id, counterpart_username = excluded.counterpart_username,
                    counterpart_display_name = excluded.counterpart_display_name, members_json = excluded.members_json,
                    updated_at = excluded.updated_at
                """);
    }

    private static void bindConversation(PreparedStatement statement, ConversationDto conversation, long updatedAt) throws SQLException {
        UserDto counterpart = conversation.counterpart();
        statement.setLong(1, conversation.id());
        statement.setString(2, conversation.type());
        statement.setString(3, conversation.name());
        statement.setObject(4, counterpart == null ? null : counterpart.id());
        statement.setString(5, counterpart == null ? null : counterpart.username());
        statement.setString(6, counterpart == null ? null : counterpart.displayName());
        statement.setString(7, conversation.members().isEmpty() ? null : JsonUtil.valueToTree(conversation.members()).toString());
        statement.setLong(8, updatedAt);
    }

    public CompletableFuture<List<ConversationDto>> loadConversations() {
        return submit(() -> {
            try (Connection connection = connect();
                 PreparedStatement statement = connection.prepareStatement(
                     """
                     SELECT id, type, name, counterpart_id, counterpart_username,
                            counterpart_display_name, members_json
                     FROM cached_conversations ORDER BY updated_at DESC
                     """)) {
                try (ResultSet result = statement.executeQuery()) {
                    List<ConversationDto> list = new ArrayList<>();
                    while (result.next()) {
                        long id = result.getLong("id");
                        String type = result.getString("type");
                        String name = result.getString("name");
                        UserDto counterpart = null;
                        if ("DIRECT".equalsIgnoreCase(type)) {
                            long counterpartId = result.getLong("counterpart_id");
                            if (result.wasNull()) counterpartId = -1;
                            String username = result.getString("counterpart_username");
                            String displayName = result.getString("counterpart_display_name");
                            counterpart = new UserDto(counterpartId, username != null ? username : name,
                                    displayName != null ? displayName : name, null, false);
                        }
                        String membersJson = result.getString("members_json");
                        List<ConversationDto.Member> members = membersJson == null ? List.of()
                                : List.of(JsonUtil.readValue(membersJson, ConversationDto.Member[].class));
                        list.add(new ConversationDto(id, type, name, counterpart, members));
                    }
                    return list;
                }
            }
        });
    }

    public CompletableFuture<Void> saveMessages(List<MessageDto> messages) {
        return saveMessages(messages, ignored -> MessageStatus.SENT);
    }

    public CompletableFuture<Void> saveMessages(List<MessageDto> messages, LongFunction<MessageStatus> statuses) {
        return saveMessages(messages, 0, -1, statuses);
    }

    public CompletableFuture<Void> saveHistoryPage(long conversationId, List<MessageDto> messages, long checkpoint) {
        return saveHistoryPage(conversationId, messages, checkpoint, ignored -> MessageStatus.SENT);
    }

    public CompletableFuture<Void> saveHistoryPage(long conversationId, List<MessageDto> messages, long checkpoint,
                                                    LongFunction<MessageStatus> statuses) {
        return saveMessages(messages, conversationId, checkpoint, statuses);
    }

    private CompletableFuture<Void> saveMessages(List<MessageDto> messages, long conversationId, long checkpoint,
                                                 LongFunction<MessageStatus> statuses) {
        List<MessageDto> copy = List.copyOf(messages);
        return submit(() -> {
            if (copy.isEmpty() && checkpoint < 0) {
                return null;
            }
            try (Connection connection = connect()) {
                connection.setAutoCommit(false);
                try (PreparedStatement insert = connection.prepareStatement("""
                        INSERT INTO cached_messages (id, conversation_id, sender_id, sender_name, message_type, content,
                            attachment_json, status, sent_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT(id) DO UPDATE SET status = CASE
                            WHEN cached_messages.status = 'SEEN' OR excluded.status = 'SEEN' THEN 'SEEN'
                            ELSE 'DELIVERED'
                        END WHERE excluded.status <> 'SENT'
                        """);
                     PreparedStatement sync = connection.prepareStatement("""
                        INSERT INTO sync_state (conversation_id, last_message_id) VALUES (?, ?)
                        ON CONFLICT(conversation_id) DO UPDATE SET last_message_id = MAX(last_message_id, excluded.last_message_id)
                        """)) {
                    for (MessageDto message : copy) {
                        insert.setLong(1, message.id());
                        insert.setLong(2, message.conversationId());
                        insert.setLong(3, message.senderId());
                        insert.setString(4, message.senderName());
                        AttachmentDto attachment = message.attachment();
                        insert.setString(5, attachment == null ? "TEXT" : attachment.kind().name());
                        insert.setString(6, message.content());
                        insert.setString(7, attachment == null ? null : JsonUtil.valueToTree(attachment).toString());
                        insert.setString(8, statuses.apply(message.id()).name());
                        insert.setLong(9, message.sentAt());
                        insert.addBatch();
                        sync.setLong(1, message.conversationId());
                        sync.setLong(2, message.id());
                        sync.addBatch();
                    }
                    insert.executeBatch();
                    sync.executeBatch();
                    trimConversations(connection, copy);
                    if (checkpoint >= 0) {
                        try (PreparedStatement statement = connection.prepareStatement("""
                                INSERT INTO history_checkpoint (conversation_id, last_synced_id) VALUES (?, ?)
                                ON CONFLICT(conversation_id) DO UPDATE SET last_synced_id = MAX(last_synced_id, excluded.last_synced_id)
                                """)) {
                            statement.setLong(1, conversationId);
                            statement.setLong(2, checkpoint);
                            statement.executeUpdate();
                        }
                    }
                    connection.commit();
                } catch (SQLException exception) {
                    connection.rollback();
                    throw exception;
                }
            }
            return null;
        });
    }

    public CompletableFuture<Void> saveStatuses(Map<Long, MessageStatus> statuses) {
        Map<Long, MessageStatus> copy = Map.copyOf(statuses);
        return submit(() -> {
            try (Connection connection = connect(); PreparedStatement update = connection.prepareStatement("""
                    UPDATE cached_messages SET status = ?
                    WHERE id = ? AND (status = 'SENT' OR (status = 'DELIVERED' AND ? = 'SEEN'))
                    """)) {
                for (var receipt : copy.entrySet()) {
                    update.setString(1, receipt.getValue().name());
                    update.setLong(2, receipt.getKey());
                    update.setString(3, receipt.getValue().name());
                    update.addBatch();
                }
                update.executeBatch();
                return null;
            }
        });
    }

    public CompletableFuture<Map<Long, MessageStatus>> loadStatuses(long conversationId) {
        return submit(() -> {
            try (Connection connection = connect(); PreparedStatement select = connection.prepareStatement("""
                    SELECT id, status FROM cached_messages WHERE conversation_id = ? AND status IN ('DELIVERED', 'SEEN')
                    """)) {
                select.setLong(1, conversationId);
                try (ResultSet rows = select.executeQuery()) {
                    Map<Long, MessageStatus> statuses = new HashMap<>();
                    while (rows.next()) statuses.put(rows.getLong(1), MessageStatus.valueOf(rows.getString(2)));
                    return statuses;
                }
            }
        });
    }

    public CompletableFuture<OptionalLong> loadHistoryCheckpoint(long conversationId) {
        return submit(() -> {
            try (Connection connection = connect(); PreparedStatement statement = connection.prepareStatement(
                    "SELECT last_synced_id FROM history_checkpoint WHERE conversation_id = ?")) {
                statement.setLong(1, conversationId);
                try (ResultSet result = statement.executeQuery()) {
                    return result.next() ? OptionalLong.of(result.getLong(1)) : OptionalLong.empty();
                }
            }
        });
    }

    public CompletableFuture<List<MessageDto>> loadConversationPreviews() {
        return submit(() -> {
            try (Connection connection = connect(); PreparedStatement statement = connection.prepareStatement("""
                    SELECT m.id, m.conversation_id, m.sender_id, m.sender_name, m.content, m.sent_at, m.attachment_json
                    FROM cached_conversations c JOIN cached_messages m ON m.id = (
                        SELECT id FROM cached_messages WHERE conversation_id = c.id ORDER BY id DESC LIMIT 1)
                    """); ResultSet rows = statement.executeQuery()) {
                List<MessageDto> previews = new ArrayList<>();
                while (rows.next()) previews.add(readMessage(rows));
                return previews;
            }
        });
    }

    public CompletableFuture<List<MessageDto>> loadRecent(long conversationId, int limit) {
        return submit(() -> {
            try (Connection connection = connect();
                 PreparedStatement statement = connection.prepareStatement("""
                         SELECT id, conversation_id, sender_id, sender_name, content, sent_at, attachment_json
                         FROM cached_messages WHERE conversation_id = ? ORDER BY id DESC LIMIT ?
                         """)) {
                statement.setLong(1, conversationId);
                statement.setInt(2, Math.max(1, limit));
                try (ResultSet result = statement.executeQuery()) {
                    List<MessageDto> messages = new ArrayList<>();
                    while (result.next()) {
                        messages.add(readMessage(result));
                    }
                    Collections.reverse(messages);
                    return messages;
                }
            }
        });
    }

    public CompletableFuture<Long> lastMessageId(long conversationId) {
        return submit(() -> {
            try (Connection connection = connect();
                 PreparedStatement statement = connection.prepareStatement(
                         "SELECT last_message_id FROM sync_state WHERE conversation_id = ?")) {
                statement.setLong(1, conversationId);
                try (ResultSet result = statement.executeQuery()) {
                    return result.next() ? result.getLong(1) : 0L;
                }
            }
        });
    }

    private void initialize() {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            boolean migrateHistory;
            try (ResultSet tables = statement.executeQuery("SELECT 1 FROM sqlite_master WHERE name = 'history_checkpoint' AND type = 'table'")) {
                migrateHistory = !tables.next();
            }
            String sql = readSchema();
            for (String fragment : sql.split(";")) {
                if (!fragment.isBlank()) {
                    statement.execute(fragment);
                }
            }
            ensureConversationColumn(connection, "counterpart_id", "INTEGER");
            ensureConversationColumn(connection, "counterpart_username", "TEXT");
            ensureConversationColumn(connection, "counterpart_display_name", "TEXT");
            ensureConversationColumn(connection, "members_json", "TEXT");
            if (migrateHistory) {
                // Legacy caches could advance their cursor on a live packet even with missing messages.
                statement.executeUpdate("""
                        INSERT INTO history_checkpoint (conversation_id, last_synced_id)
                        SELECT conversation_id, MAX(MIN(id) - 1, 0) FROM cached_messages GROUP BY conversation_id
                        """);
            }
            connection.commit();
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not initialize local message cache", exception);
        }
    }

    private void ensureConversationColumn(Connection connection, String columnName, String columnType) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("PRAGMA table_info(cached_conversations)");
             ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                if (columnName.equalsIgnoreCase(result.getString("name"))) {
                    return;
                }
            }
        }
        try (Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE cached_conversations ADD COLUMN " + columnName + " " + columnType);
        }
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(jdbcUrl);
    }

    private static String readSchema() {
        try (InputStream input = MessageCache.class.getClassLoader().getResourceAsStream("cache-schema.sql")) {
            if (input == null) {
                throw new IllegalStateException("Missing cache-schema.sql");
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not read cache schema", exception);
        }
    }

    private static MessageDto readMessage(ResultSet result) throws SQLException {
        String attachment = result.getString("attachment_json");
        return new MessageDto(
                result.getLong("id"), result.getLong("conversation_id"), result.getLong("sender_id"),
                result.getString("sender_name"), result.getString("content"), result.getLong("sent_at"),
                attachment == null ? null : JsonUtil.readValue(attachment, AttachmentDto.class));
    }

    private void trimConversations(Connection connection, List<MessageDto> messages) throws SQLException {
        for (long conversationId : messages.stream().mapToLong(MessageDto::conversationId).distinct().toArray()) {
            try (PreparedStatement statement = connection.prepareStatement("""
                    DELETE FROM cached_messages
                    WHERE conversation_id = ? AND id NOT IN (
                        SELECT id FROM cached_messages WHERE conversation_id = ? ORDER BY id DESC LIMIT ?
                    )
                    """)) {
                statement.setLong(1, conversationId);
                statement.setLong(2, conversationId);
                statement.setInt(3, maxMessagesPerConversation);
                statement.executeUpdate();
            }
        }
    }

    private <T> CompletableFuture<T> submit(SqlTask<T> task) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return task.run();
            } catch (SQLException exception) {
                throw new IllegalStateException("Local message cache operation failed", exception);
            }
        }, executor);
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            executor.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    @FunctionalInterface
    private interface SqlTask<T> {
        T run() throws SQLException;
    }
}
