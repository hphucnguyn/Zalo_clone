package com.example.zalo.server.repository;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import com.example.zalo.common.model.AttachmentDto;
import com.example.zalo.common.model.AttachmentKind;
import com.example.zalo.common.model.MessageDto;

/** JDBC persistence for text messages. */
public class MessageRepository {

    private final DataSource dataSource;

    public MessageRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource must not be null");
    }

    public long insertText(long conversationId, long senderId, String content, long sentAt) {
        String sql = """
                INSERT INTO messages (conversation_id, sender_id, message_type, content, sent_at)
                SELECT id, ?, 'TEXT', ?, ? FROM (
                    SELECT id FROM conversations WHERE id = ? FOR NO KEY UPDATE
                ) locked_conversation
                """;
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setLong(1, senderId);
            statement.setString(2, content);
            statement.setLong(3, sentAt);
            statement.setLong(4, conversationId);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new IllegalStateException("Message insert returned no generated id");
                }
                return keys.getLong(1);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not save message", exception);
        }
    }

    public OptionalLong insertFile(long conversationId, long senderId, StoredAttachment attachment, long sentAt) {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement membership = connection.prepareStatement("""
                    SELECT 1 FROM conversation_members WHERE conversation_id = ? AND user_id = ? FOR KEY SHARE
                    """)) {
                membership.setLong(1, conversationId);
                membership.setLong(2, senderId);
                try (ResultSet result = membership.executeQuery()) {
                    if (!result.next()) {
                        connection.rollback();
                        return OptionalLong.empty();
                    }
                }
                long attachmentId;
                try (PreparedStatement insert = connection.prepareStatement("""
                        INSERT INTO attachments (file_name, stored_path, size_bytes, uploaded_by, uploaded_at, sha256)
                        VALUES (?, ?, ?, ?, ?, ?) RETURNING id
                        """)) {
                    insert.setString(1, attachment.metadata().fileName());
                    insert.setString(2, attachment.storageKey());
                    insert.setLong(3, attachment.metadata().sizeBytes());
                    insert.setLong(4, senderId);
                    insert.setLong(5, sentAt);
                    insert.setString(6, attachment.metadata().sha256());
                    try (ResultSet keys = insert.executeQuery()) {
                        keys.next();
                        attachmentId = keys.getLong(1);
                    }
                }
                try (PreparedStatement insert = connection.prepareStatement("""
                        INSERT INTO messages (conversation_id, sender_id, message_type, content, attachment_id, sent_at)
                        SELECT id, ?, ?, ?, ?, ? FROM (
                            SELECT id FROM conversations WHERE id = ? FOR NO KEY UPDATE
                        ) locked_conversation RETURNING id
                        """)) {
                    insert.setLong(1, senderId);
                    insert.setString(2, attachment.metadata().kind().name());
                    insert.setString(3, attachment.metadata().fileName());
                    insert.setLong(4, attachmentId);
                    insert.setLong(5, sentAt);
                    insert.setLong(6, conversationId);
                    try (ResultSet keys = insert.executeQuery()) {
                        keys.next();
                        long messageId = keys.getLong(1);
                        connection.commit();
                        return OptionalLong.of(messageId);
                    }
                }
            } catch (SQLException | RuntimeException exception) {
                connection.rollback();
                throw exception;
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not save file message", exception);
        }
    }

    public Optional<StoredAttachment> findFileForMember(long messageId, long userId) {
        String sql = """
                SELECT a.file_name, a.size_bytes, a.sha256, a.stored_path, m.message_type
                FROM messages m JOIN attachments a ON a.id = m.attachment_id
                JOIN conversation_members cm ON cm.conversation_id = m.conversation_id AND cm.user_id = ?
                WHERE m.id = ? AND m.message_type IN ('FILE', 'IMAGE', 'VIDEO', 'SOUND') AND a.sha256 IS NOT NULL
                """;
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, userId);
            statement.setLong(2, messageId);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? Optional.of(new StoredAttachment(readAttachment(result), result.getString("stored_path")))
                        : Optional.empty();
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not load file for download", exception);
        }
    }

    /** Loads one cursor page plus one sentinel row so callers can determine whether older messages exist. */
    public List<MessageDto> findPage(long conversationId, long beforeId, long afterId, int limit) {
        boolean loadingNewer = afterId >= 0;
        String cursorClause = loadingNewer ? "AND m.id > ?" : beforeId > 0 ? "AND m.id < ?" : "";
        String order = loadingNewer ? "ASC" : "DESC";
        String sql = """
                SELECT m.id, m.conversation_id, m.sender_id, u.display_name, m.content, m.sent_at,
                       a.file_name, a.size_bytes, a.sha256, m.message_type
                FROM messages m
                JOIN users u ON u.id = m.sender_id
                LEFT JOIN attachments a ON a.id = m.attachment_id AND m.message_type IN ('FILE', 'IMAGE', 'VIDEO', 'SOUND')
                WHERE m.conversation_id = ?
                """ + cursorClause + " ORDER BY m.id " + order + " LIMIT ?";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, conversationId);
            int parameter = 2;
            if (!cursorClause.isEmpty()) {
                statement.setLong(parameter++, loadingNewer ? afterId : beforeId);
            }
            statement.setInt(parameter, limit + 1);
            try (ResultSet result = statement.executeQuery()) {
                List<MessageDto> messages = new ArrayList<>();
                while (result.next()) {
                    messages.add(new MessageDto(
                            result.getLong("id"),
                            result.getLong("conversation_id"),
                            result.getLong("sender_id"),
                            result.getString("display_name"),
                            result.getString("content"),
                            result.getLong("sent_at"), readAttachment(result)));
                }
                return messages;
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not load message history", exception);
        }
    }

    private static AttachmentDto readAttachment(ResultSet result) throws SQLException {
        String hash = result.getString("sha256");
        return hash == null ? null : new AttachmentDto(result.getString("file_name"), result.getLong("size_bytes"), hash,
                AttachmentKind.valueOf(result.getString("message_type")));
    }

    public record StoredAttachment(AttachmentDto metadata, String storageKey) { }

    public OptionalLong findSenderId(long messageId, long conversationId) {
        String sql = "SELECT sender_id FROM messages WHERE id = ? AND conversation_id = ?";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, messageId);
            statement.setLong(2, conversationId);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? OptionalLong.of(result.getLong(1)) : OptionalLong.empty();
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not load message sender", exception);
        }
    }
}
