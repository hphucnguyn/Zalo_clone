package com.example.zalo.client.cache;

import com.example.zalo.common.model.ConversationDto;
import com.example.zalo.common.model.AttachmentDto;
import com.example.zalo.common.model.MessageDto;
import com.example.zalo.common.model.MessageStatus;
import com.example.zalo.common.model.UserDto;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MessageCacheTest {

    @Test
    void restoresReceiptsWithoutDowngradingWhenHistoryIsSavedAgain() throws Exception {
        Path directory = Files.createTempDirectory("zalo-cached-receipts-");
        MessageDto first = new MessageDto(10, 7, 1, "An", "Tin đầu", 1_000);
        MessageDto second = new MessageDto(11, 7, 1, "An", "Tin thứ hai", 2_000);
        try (MessageCache cache = MessageCache.open(directory, "an", 100)) {
            cache.saveMessages(List.of(first)).get(3, TimeUnit.SECONDS);
            cache.saveStatuses(Map.of(10L, MessageStatus.SEEN)).get(3, TimeUnit.SECONDS);
            cache.saveStatuses(Map.of(10L, MessageStatus.DELIVERED)).get(3, TimeUnit.SECONDS);
            cache.saveMessages(List.of(first, second), id -> id == 11 ? MessageStatus.DELIVERED : MessageStatus.SENT)
                    .get(3, TimeUnit.SECONDS);
        }
        try (MessageCache cache = MessageCache.open(directory, "an", 100)) {
            assertEquals(Map.of(10L, MessageStatus.SEEN, 11L, MessageStatus.DELIVERED),
                    cache.loadStatuses(7).get(3, TimeUnit.SECONDS));
        }
    }

    @Test
    void persistsDirectConversationCounterpartIdentity() throws Exception {
        Path directory = Files.createTempDirectory("zalo-cache-conversation-test-");
        ConversationDto conversation = new ConversationDto(
                7,
                "DIRECT",
                null,
                new UserDto(42, "abc", "ABC", null, true));

        try (MessageCache cache = MessageCache.open(directory, "an", 100)) {
            cache.saveConversation(conversation).get(3, TimeUnit.SECONDS);
        }

        try (MessageCache reopened = MessageCache.open(directory, "an", 100)) {
            List<ConversationDto> conversations =
                    reopened.loadConversations().get(3, TimeUnit.SECONDS);
            assertEquals(1, conversations.size());
            assertEquals(42L, conversations.get(0).counterpart().id());
            assertEquals("abc", conversations.get(0).counterpart().username());
            assertEquals("ABC", conversations.get(0).counterpart().displayName());
        }
    }

    @Test
    void persistsHistoryAcrossReopenAndDoesNotDuplicateSyncedMessages() throws Exception {
        Path directory = Files.createTempDirectory("zalo-cache-test-");
        List<MessageDto> messages = List.of(
                new MessageDto(10, 7, 1, "An", "Tin đầu", 1_000),
                new MessageDto(11, 7, 2, "Bình", "Tin sau", 2_000));

        try (MessageCache first = MessageCache.open(directory, "an", 100)) {
            first.saveMessages(messages).get(3, TimeUnit.SECONDS);
            first.saveMessages(messages).get(3, TimeUnit.SECONDS);
            assertEquals(11, first.lastMessageId(7).get(3, TimeUnit.SECONDS));
        }

        try (MessageCache reopened = MessageCache.open(directory, "an", 100)) {
            List<MessageDto> restored = reopened.loadRecent(7, 50).get(3, TimeUnit.SECONDS);
            assertEquals(messages, restored);
        }
    }

    @Test
    void restoresAttachmentMetadataAndUnicodeFromCachedHistory() throws Exception {
        Path directory = Files.createTempDirectory("zalo-file-cache-test-");
        AttachmentDto file = new AttachmentDto("Tài liệu.txt", 13, "a".repeat(64));
        List<MessageDto> messages = List.of(
                new MessageDto(10, 7, 1, "An", file.fileName(), 1_000, file),
                new MessageDto(11, 7, 2, "Bình", "Tuyệt 👍🏽 🇻🇳", 2_000));

        try (MessageCache cache = MessageCache.open(directory, "an", 100)) {
            cache.saveMessages(messages).get(3, TimeUnit.SECONDS);
        }
        try (MessageCache cache = MessageCache.open(directory, "an", 100)) {
            assertEquals(messages, cache.loadRecent(7, 50).get(3, TimeUnit.SECONDS));
        }
    }

    @Test
    void realtimeMessageCannotAdvanceHistoryCheckpointPastMissedMessages() throws Exception {
        Path directory = Files.createTempDirectory("zalo-history-checkpoint-");
        try (MessageCache cache = MessageCache.open(directory, "an", 100)) {
            cache.saveHistoryPage(7, List.of(), 0).get(3, TimeUnit.SECONDS);
            cache.saveMessages(List.of(new MessageDto(120, 7, 2, "Bình", "Realtime", 1_000)))
                    .get(3, TimeUnit.SECONDS);
            assertEquals(120, cache.lastMessageId(7).get(3, TimeUnit.SECONDS));
        }
        try (MessageCache cache = MessageCache.open(directory, "an", 100)) {
            assertEquals(0, cache.loadHistoryCheckpoint(7).get(3, TimeUnit.SECONDS).orElseThrow());
            cache.saveHistoryPage(7, List.of(new MessageDto(60, 7, 2, "Bình", "Catch-up", 500)), 60)
                    .get(3, TimeUnit.SECONDS);
            assertEquals(60, cache.loadHistoryCheckpoint(7).get(3, TimeUnit.SECONDS).orElseThrow());
            assertEquals(List.of(60L, 120L), cache.loadRecent(7, 50).get(3, TimeUnit.SECONDS)
                    .stream().map(MessageDto::id).toList());
        }
    }

    @Test
    void migratesLegacyHistoryFromBeforeItsEarliestCachedMessage() throws Exception {
        Path directory = Files.createTempDirectory("zalo-legacy-history-");
        try (MessageCache cache = MessageCache.open(directory, "an", 100)) {
            cache.saveMessages(List.of(new MessageDto(40, 7, 1, "An", "Cũ", 1_000),
                    new MessageDto(120, 7, 2, "Bình", "Trực tiếp", 2_000))).get(3, TimeUnit.SECONDS);
        }
        try (var sqlite = java.sql.DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("an.db"));
             var statement = sqlite.createStatement()) {
            statement.execute("DROP TABLE history_checkpoint");
        }
        try (MessageCache cache = MessageCache.open(directory, "an", 100)) {
            assertEquals(39, cache.loadHistoryCheckpoint(7).get(3, TimeUnit.SECONDS).orElseThrow());
            assertEquals(120, cache.lastMessageId(7).get(3, TimeUnit.SECONDS));
        }
    }
}
