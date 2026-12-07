package com.example.zalo.server.repository;

import com.example.zalo.common.model.MessageStatus;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Persists per-recipient delivery and read receipts. Updates only move a receipt forward. */
public class ReceiptRepository {

    private final DataSource dataSource;

    public ReceiptRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource must not be null");
    }

    public void createSentReceipts(long messageId, long senderId, long[] memberIds) {
        String sql = "INSERT INTO message_receipts (message_id, user_id) VALUES (?, ?) ON CONFLICT DO NOTHING";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            for (long userId : memberIds) {
                if (userId == senderId) {
                    continue;
                }
                statement.setLong(1, messageId);
                statement.setLong(2, userId);
                statement.addBatch();
            }
            statement.executeBatch();
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not create message receipts", exception);
        }
    }

    public boolean markDelivered(long messageId, long userId, long timestamp) {
        return update(messageId, userId, timestamp, false);
    }

    public boolean markSeen(long messageId, long userId, long timestamp) {
        return update(messageId, userId, timestamp, true);
    }

    private boolean update(long messageId, long userId, long timestamp, boolean seen) {
        String sql = """
                INSERT INTO message_receipts (message_id, user_id, delivered_at, seen_at) VALUES (?, ?, ?, ?)
                ON CONFLICT (message_id, user_id) DO UPDATE SET
                    delivered_at = COALESCE(message_receipts.delivered_at, EXCLUDED.delivered_at),
                    seen_at = COALESCE(message_receipts.seen_at, EXCLUDED.seen_at)
                WHERE message_receipts.delivered_at IS NULL
                    OR (message_receipts.seen_at IS NULL AND EXCLUDED.seen_at IS NOT NULL)
                """;
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, messageId);
            statement.setLong(2, userId);
            statement.setLong(3, timestamp);
            if (seen) statement.setLong(4, timestamp);
            else statement.setNull(4, Types.BIGINT);
            return statement.executeUpdate() > 0;
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not update message receipt", exception);
        }
    }

    public Set<Long> markHistoryDelivered(long conversationId, long userId, List<Long> ids, long timestamp) {
        String sql = """
                INSERT INTO message_receipts (message_id, user_id, delivered_at)
                SELECT m.id, cm.user_id, ? FROM messages m
                JOIN conversation_members cm ON cm.conversation_id = m.conversation_id AND cm.user_id = ?
                WHERE m.conversation_id = ? AND m.sender_id <> cm.user_id AND m.id = ANY (?)
                ORDER BY m.id
                ON CONFLICT (message_id, user_id) DO UPDATE SET delivered_at = EXCLUDED.delivered_at
                WHERE message_receipts.delivered_at IS NULL
                RETURNING message_id
                """;
        try (Connection connection = dataSource.getConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, timestamp);
            statement.setLong(2, userId);
            statement.setLong(3, conversationId);
            var array = connection.createArrayOf("bigint", ids.toArray(Long[]::new));
            try {
                statement.setArray(4, array);
                try (ResultSet result = statement.executeQuery()) {
                    Set<Long> changed = new HashSet<>();
                    while (result.next()) changed.add(result.getLong(1));
                    return changed;
                }
            } finally {
                array.free();
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not mark history delivered", exception);
        }
    }

    public Map<Long, MessageStatus> findSenderStatuses(long conversationId, long senderId, List<Long> ids) {
        String sql = """
                SELECT m.id,
                       CASE WHEN BOOL_OR(r.seen_at IS NOT NULL) THEN 'SEEN'
                            WHEN BOOL_OR(r.delivered_at IS NOT NULL) THEN 'DELIVERED'
                            ELSE 'SENT' END AS status
                FROM messages m LEFT JOIN message_receipts r ON r.message_id = m.id
                WHERE m.conversation_id = ? AND m.sender_id = ? AND m.id = ANY (?)
                GROUP BY m.id
                """;
        try (Connection connection = dataSource.getConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, conversationId);
            statement.setLong(2, senderId);
            var array = connection.createArrayOf("bigint", ids.toArray(Long[]::new));
            try {
                statement.setArray(3, array);
                try (ResultSet result = statement.executeQuery()) {
                    Map<Long, MessageStatus> statuses = new HashMap<>();
                    while (result.next()) statuses.put(result.getLong(1), MessageStatus.valueOf(result.getString(2)));
                    return statuses;
                }
            } finally {
                array.free();
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not load sender receipts", exception);
        }
    }
}
