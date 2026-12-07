package com.example.zalo.client.ui.controller;

import com.example.zalo.client.service.ChatClient;
import com.example.zalo.client.ui.component.MessageCell;
import com.example.zalo.client.util.UiThread;
import com.example.zalo.common.model.ConversationDto;
import com.example.zalo.common.model.MessageDto;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import com.example.zalo.common.model.UserDto;

/** Controls the active conversation section of the main screen. */
public final class ChatController {
    private static final int HISTORY_PAGE_SIZE = 50;

    private final ChatClient chatClient;
    private final ObservableList<MessageDto> visibleMessages = FXCollections.observableArrayList();
    private volatile ConversationDto activeConversation;
    private ListView<MessageDto> messagesView;
    private TextField messageField;
    private Button sendButton;
    private Button loadOlderButton;
    private Label conversationLabel;
    private Label statusLabel;
    private final Map<Long, Long> historyWindowStarts = new HashMap<>();
    private long historySelection;

    private final UserDto currentUser;

    public ChatController(ChatClient chatClient, UserDto currentUser) {
        this.chatClient = chatClient;
        this.currentUser = currentUser;
    }

    public void bind(
            ListView<MessageDto> messagesView,
            TextField messageField,
            Button sendButton,
            Button loadOlderButton,
            Label conversationLabel,
            Label statusLabel) {
        this.messagesView = messagesView;
        this.messageField = messageField;
        this.sendButton = sendButton;
        this.loadOlderButton = loadOlderButton;
        this.conversationLabel = conversationLabel;
        this.statusLabel = statusLabel;
        messagesView.setItems(visibleMessages);
        messagesView.setCellFactory(ignored -> new MessageCell(chatClient::status, currentUser.id()));
        sendButton.setDisable(true);
        loadOlderButton.setDisable(true);
        chatClient.addMessageConsumer(this::receiveMessage);
        chatClient.addStatusConsumer(ignored -> UiThread.run(messagesView::refresh));
        chatClient.addPresenceConsumer(ignored -> UiThread.run(this::refreshConversationHeader));
    }

    public void showConversation(ConversationDto conversation) {
        long selection = ++historySelection;
        activeConversation = conversation;
        refreshConversationHeader();
        visibleMessages.clear();
        sendButton.setDisable(false);
        loadOlderButton.setDisable(true);
        chatClient.loadCachedMessages(conversation.id(), HISTORY_PAGE_SIZE).whenComplete((messages, exception) -> UiThread.run(() -> {
            if (historySelection != selection) {
                return;
            }
            refreshVisibleMessages(true);
            chatClient.syncNewMessages(conversation.id(), HISTORY_PAGE_SIZE).whenComplete((initialOldest, syncError) -> UiThread.run(() -> {
                if (syncError == null && initialOldest > 0) historyWindowStarts.put(conversation.id(), initialOldest);
                if (historySelection != selection) {
                    return;
                }
                refreshVisibleMessages(true);
                if (syncError == null) {
                    updateOlderAvailability(conversation.id(), selection);
                } else {
                    statusLabel.setText("Không thể đồng bộ thêm tin nhắn. Đang hiển thị lịch sử đã tải.");
                }
            }));
        }));
        messageField.requestFocus();
        chatClient.messages(conversation.id()).forEach(chatClient::markSeen);
    }

    public void updateConversation(ConversationDto conversation) {
        activeConversation = conversation;
        refreshConversationHeader();
    }

    public void clearConversation() {
        historySelection++;
        activeConversation = null;
        visibleMessages.clear();
        messageField.clear();
        sendButton.setDisable(true);
        loadOlderButton.setDisable(true);
        conversationLabel.setText("Chọn hội thoại");
    }

    public void loadOlder() {
        if (activeConversation == null || visibleMessages.isEmpty()) {
            return;
        }
        ConversationDto conversation = activeConversation;
        long selection = historySelection;
        long beforeId = visibleMessages.get(0).id();
        loadOlderButton.setDisable(true);
        chatClient.loadOlderMessages(conversation.id(), beforeId, HISTORY_PAGE_SIZE).whenComplete((page, error) -> UiThread.run(() -> {
            if (error == null && !page.messages().isEmpty()) {
                historyWindowStarts.merge(conversation.id(), page.messages().get(0).id(), Math::min);
            }
            if (historySelection != selection) return;
            if (error != null) {
                statusLabel.setText("Không thể tải thêm lịch sử.");
                loadOlderButton.setDisable(false);
                return;
            }
            refreshVisibleMessages(false);
            messagesView.scrollTo(0);
            loadOlderButton.setDisable(!page.hasMore());
        }));
    }

    private void updateOlderAvailability(long conversationId, long selection) {
        if (visibleMessages.isEmpty()) return;
        long beforeId = visibleMessages.get(0).id();
        chatClient.hasOlderMessages(conversationId, beforeId).whenComplete((hasOlder, error) -> UiThread.run(() -> {
            if (historySelection == selection && error == null) loadOlderButton.setDisable(!hasOlder);
        }));
    }

    public void send() {
        if (activeConversation == null || messageField.getText().isBlank()) {
            return;
        }
        try {
            chatClient.sendText(activeConversation.id(), messageField.getText());
            messageField.clear();
        } catch (IOException exception) {
            statusLabel.setText("Không gửi được tin nhắn: mất kết nối server.");
        }
    }

    private void receiveMessage(MessageDto message) {
        UiThread.run(() -> {
            if (activeConversation != null && message.conversationId() == activeConversation.id()) {
                refreshVisibleMessages(false);
                messagesView.scrollTo(message);
                chatClient.markSeen(message);
            }
        });
    }

    public ConversationDto activeConversation() {
        return activeConversation;
    }

    private boolean isActive(ConversationDto conversation) {
        return activeConversation != null && activeConversation.id() == conversation.id();
    }

    private void refreshVisibleMessages(boolean scrollToLatest) {
        if (activeConversation == null) {
            return;
        }
        long id = activeConversation.id();
        long start = historyWindowStarts.getOrDefault(id, 0L);
        visibleMessages.setAll(chatClient.messages(id).stream().filter(message -> message.id() >= start).toList());
        if (scrollToLatest && !visibleMessages.isEmpty()) {
            messagesView.scrollTo(visibleMessages.get(visibleMessages.size() - 1));
        }
    }

    private void refreshConversationHeader() {
        if (activeConversation == null) return;
        if ("GROUP".equals(activeConversation.type())) {
            conversationLabel.setText("Nhóm: " + activeConversation.name());
            return;
        }
        boolean online = chatClient.isOnline(activeConversation.counterpart().id());
        conversationLabel.setText((online ? "● " : "○ ") + "Đang chat với " + activeConversation.counterpart().displayName());
    }
}
