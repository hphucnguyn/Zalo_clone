package com.example.zalo.client.service;

import com.example.zalo.common.model.MessageDto;

import java.util.List;

/** One chronological history response. hasMore refers to the direction requested. */
public record HistoryPage(List<MessageDto> messages, boolean hasMore) {
}
