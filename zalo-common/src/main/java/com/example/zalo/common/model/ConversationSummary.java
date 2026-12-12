package com.example.zalo.common.model;

/** A user's unread state and the latest message preview for a conversation row. */
public record ConversationSummary(long conversationId, boolean unread, long messageId,
                                  String senderName, String content, long sentAt) {
}
