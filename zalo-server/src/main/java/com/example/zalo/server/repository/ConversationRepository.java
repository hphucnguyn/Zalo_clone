package com.example.zalo.server.repository;

import com.example.zalo.common.model.ConversationDto;
import com.example.zalo.common.model.ConversationSummary;
import com.example.zalo.common.model.UserDto;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;

/** JDBC persistence for direct conversations and their memberships. */
public class ConversationRepository {

    private static final String UNREAD_MESSAGES = """
            SELECT 1 FROM messages m
            LEFT JOIN message_receipts receipt ON receipt.message_id = m.id AND receipt.user_id = mine.user_id
            WHERE m.conversation_id = mine.conversation_id AND m.sender_id <> mine.user_id
              AND (c.type = 'DIRECT' OR m.sent_at >= mine.joined_at) AND receipt.seen_at IS NULL
            """;

    private final DataSource dataSource;

    public ConversationRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource must not be null");
    }

    public long findOrCreateDirect(long firstUserId, long secondUserId, long createdAt) {
        if (firstUserId == secondUserId) {
            throw new IllegalArgumentException("A direct conversation requires two different users");
        }
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                // Both users can open the conversation at once. Lock the same row for either direction.
                try (PreparedStatement lock = connection.prepareStatement("SELECT id FROM users WHERE id = ? FOR NO KEY UPDATE")) {
                    lock.setLong(1, Math.min(firstUserId, secondUserId));
                    lock.executeQuery().close();
                }
                OptionalLong existing = findDirect(connection, firstUserId, secondUserId);
                long conversationId = existing.isPresent()
                        ? existing.getAsLong()
                        : createDirect(connection, firstUserId, secondUserId, createdAt);
                connection.commit();
                return conversationId;
            } catch (SQLException | RuntimeException exception) {
                connection.rollback();
                throw exception;
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not open direct conversation", exception);
        }
    }

    public List<ConversationDto> listForUser(long userId) {
        String sql = """
                SELECT c.id AS conversation_id, c.type, c.name, member.role,
                       u.id AS user_id, u.username, u.display_name, u.avatar_path
                FROM conversation_members mine
                JOIN conversations c ON c.id = mine.conversation_id
                JOIN conversation_members member ON member.conversation_id = c.id
                  AND (c.type = 'GROUP' OR member.user_id <> mine.user_id)
                JOIN users u ON u.id = member.user_id
                WHERE mine.user_id = ?
                ORDER BY c.id DESC, CASE WHEN member.role = 'OWNER' THEN 0 ELSE 1 END, u.id
                """;
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, userId);
            try (ResultSet rows = statement.executeQuery()) {
                Map<Long, ConversationDto> conversations = new LinkedHashMap<>();
                Map<Long, List<ConversationDto.Member>> rosters = new LinkedHashMap<>();
                while (rows.next()) {
                    long id = rows.getLong("conversation_id");
                    String type = rows.getString("type");
                    String name = rows.getString("name");
                    UserDto user = new UserDto(rows.getLong("user_id"), rows.getString("username"),
                            rows.getString("display_name"), rows.getString("avatar_path"), false);
                    if ("GROUP".equals(type)) {
                        conversations.putIfAbsent(id, new ConversationDto(id, type, name, null));
                        rosters.computeIfAbsent(id, ignored -> new ArrayList<>())
                                .add(new ConversationDto.Member(user, rows.getString("role")));
                    } else {
                        conversations.putIfAbsent(id, new ConversationDto(id, type, name, user));
                    }
                }
                return conversations.values().stream().map(conversation -> new ConversationDto(
                        conversation.id(), conversation.type(), conversation.name(), conversation.counterpart(),
                        rosters.get(conversation.id()))).toList();
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not list conversations", exception);
        }
    }

    public List<ConversationSummary> listSummaries(long userId) {
        String sql = """
                SELECT mine.conversation_id, EXISTS (%s) AS unread, recent.id, recent.display_name,
                       recent.preview, recent.sent_at
                FROM conversation_members mine JOIN conversations c ON c.id = mine.conversation_id
                LEFT JOIN LATERAL (
                    SELECT m.id, sender.display_name, LEFT(m.content, 160) AS preview, m.sent_at
                    FROM messages m JOIN users sender ON sender.id = m.sender_id
                    WHERE m.conversation_id = mine.conversation_id
                      AND (c.type = 'DIRECT' OR m.sent_at >= mine.joined_at)
                    ORDER BY m.id DESC LIMIT 1
                ) recent ON TRUE
                WHERE mine.user_id = ?
                """.formatted(UNREAD_MESSAGES);
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, userId);
            try (ResultSet rows = statement.executeQuery()) {
                List<ConversationSummary> summaries = new ArrayList<>();
                while (rows.next()) {
                    summaries.add(new ConversationSummary(rows.getLong("conversation_id"), rows.getBoolean("unread"),
                            rows.getLong("id"), rows.getString("display_name"), rows.getString("preview"),
                            rows.getLong("sent_at")));
                }
                return List.copyOf(summaries);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not load conversation summaries", exception);
        }
    }

    public boolean hasUnreadMessages(long conversationId, long userId) {
        String sql = """
                SELECT EXISTS (
                    SELECT 1 FROM conversation_members mine JOIN conversations c ON c.id = mine.conversation_id
                    WHERE mine.conversation_id = ? AND mine.user_id = ? AND EXISTS (%s)
                )
                """.formatted(UNREAD_MESSAGES);
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, conversationId);
            statement.setLong(2, userId);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() && rows.getBoolean(1);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not check for unread messages", exception);
        }
    }

    public boolean isMember(long conversationId, long userId) {
        String sql = "SELECT 1 FROM conversation_members WHERE conversation_id = ? AND user_id = ?";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, conversationId);
            statement.setLong(2, userId);
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not verify conversation membership", exception);
        }
    }

    public long[] memberIds(long conversationId) {
        String sql = "SELECT user_id FROM conversation_members WHERE conversation_id = ? ORDER BY user_id";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, conversationId);
            try (ResultSet result = statement.executeQuery()) {
                java.util.ArrayList<Long> ids = new java.util.ArrayList<>();
                while (result.next()) {
                    ids.add(result.getLong(1));
                }
                return ids.stream().mapToLong(Long::longValue).toArray();
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not load conversation members", exception);
        }
    }

    /** Returns users sharing at least one conversation with {@code userId}, excluding the user themselves. */
    public long[] relatedUserIds(long userId) {
        String sql = """
                SELECT DISTINCT other_members.user_id
                FROM conversation_members mine
                JOIN conversation_members other_members ON other_members.conversation_id = mine.conversation_id
                WHERE mine.user_id = ? AND other_members.user_id <> ?
                """;
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, userId);
            statement.setLong(2, userId);
            try (ResultSet result = statement.executeQuery()) {
                java.util.ArrayList<Long> ids = new java.util.ArrayList<>();
                while (result.next()) {
                    ids.add(result.getLong(1));
                }
                return ids.stream().mapToLong(Long::longValue).toArray();
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not load related users", exception);
        }
    }

    public long createGroup(long ownerId, String name, long createdAt) {
        return createGroup(ownerId, name, createdAt, List.of());
    }

    public long createGroup(long ownerId, String name, long createdAt, List<Long> memberIds) {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO conversations (type, name, owner_id, created_at) VALUES ('GROUP', ?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
                insert.setString(1, name);
                insert.setLong(2, ownerId);
                insert.setLong(3, createdAt);
                insert.executeUpdate();
                try (ResultSet keys = insert.getGeneratedKeys()) {
                    if (!keys.next()) throw new SQLException("Group insert returned no id");
                    long id = keys.getLong(1);
                    addMember(connection, id, ownerId, "OWNER", createdAt);
                    for (long memberId : memberIds) {
                        addMember(connection, id, memberId, "MEMBER", createdAt);
                    }
                    connection.commit();
                    return id;
                }
            } catch (SQLException | RuntimeException exception) {
                connection.rollback();
                throw exception;
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not create group", exception);
        }
    }

    public boolean isOwner(long conversationId, long userId) {
        String sql = "SELECT 1 FROM conversation_members WHERE conversation_id = ? AND user_id = ? AND role = 'OWNER'";
        try (Connection connection = dataSource.getConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, conversationId); statement.setLong(2, userId);
            try (ResultSet result = statement.executeQuery()) { return result.next(); }
        } catch (SQLException exception) { throw new IllegalStateException("Could not check group owner", exception); }
    }

    public boolean addGroupMember(long conversationId, long userId, long joinedAt) {
        try (Connection connection = dataSource.getConnection(); PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO conversation_members (conversation_id, user_id, role, joined_at)
                VALUES (?, ?, 'MEMBER', ?) ON CONFLICT (conversation_id, user_id) DO NOTHING
                """)) {
            statement.setLong(1, conversationId);
            statement.setLong(2, userId);
            statement.setLong(3, joinedAt);
            return statement.executeUpdate() > 0;
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not add group member", exception);
        }
    }

    public boolean removeGroupMember(long conversationId, long userId) {
        try (Connection connection = dataSource.getConnection(); PreparedStatement statement = connection.prepareStatement(
                "DELETE FROM conversation_members WHERE conversation_id = ? AND user_id = ?")) {
            statement.setLong(1, conversationId); statement.setLong(2, userId);
            return statement.executeUpdate() > 0;
        } catch (SQLException exception) { throw new IllegalStateException("Could not remove group member", exception); }
    }

    public boolean isGroup(long conversationId) {
        try (Connection connection = dataSource.getConnection(); PreparedStatement statement = connection.prepareStatement(
                "SELECT 1 FROM conversations WHERE id = ? AND type = 'GROUP'")) {
            statement.setLong(1, conversationId);
            try (ResultSet result = statement.executeQuery()) { return result.next(); }
        } catch (SQLException exception) { throw new IllegalStateException("Could not check group", exception); }
    }

    private static void addMember(Connection connection, long conversationId, long userId, String role, long joinedAt) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO conversation_members (conversation_id, user_id, role, joined_at) VALUES (?, ?, ?, ?)")) {
            statement.setLong(1, conversationId); statement.setLong(2, userId); statement.setString(3, role); statement.setLong(4, joinedAt);
            statement.executeUpdate();
        }
    }

    private static OptionalLong findDirect(Connection connection, long firstUserId, long secondUserId) throws SQLException {
        String sql = """
                SELECT c.id
                FROM conversations c
                JOIN conversation_members cm ON cm.conversation_id = c.id
                WHERE c.type = 'DIRECT'
                GROUP BY c.id
                HAVING COUNT(*) = 2
                   AND COUNT(*) FILTER (WHERE cm.user_id IN (?, ?)) = 2
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, firstUserId);
            statement.setLong(2, secondUserId);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? OptionalLong.of(result.getLong(1)) : OptionalLong.empty();
            }
        }
    }

    private static long createDirect(Connection connection, long firstUserId, long secondUserId, long createdAt) throws SQLException {
        long conversationId;
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO conversations (type, created_at) VALUES ('DIRECT', ?)", Statement.RETURN_GENERATED_KEYS)) {
            statement.setLong(1, createdAt);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("Conversation insert returned no generated id");
                }
                conversationId = keys.getLong(1);
            }
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO conversation_members (conversation_id, user_id, role, joined_at) VALUES (?, ?, 'MEMBER', ?)")) {
            statement.setLong(1, conversationId);
            statement.setLong(2, firstUserId);
            statement.setLong(3, createdAt);
            statement.addBatch();
            statement.setLong(1, conversationId);
            statement.setLong(2, secondUserId);
            statement.setLong(3, createdAt);
            statement.addBatch();
            statement.executeBatch();
        }
        return conversationId;
    }
}
