package com.example.zalo.client.ui.controller;

import com.example.zalo.client.service.ChatClient;
import com.example.zalo.client.service.AttachmentClient.Transfer;
import com.example.zalo.client.ui.component.MessageCell;
import com.example.zalo.client.ui.component.InlineMediaPlayer;
import com.example.zalo.client.ui.component.VoiceComposer;
import com.example.zalo.client.util.UiThread;
import com.example.zalo.common.model.ConversationDto;
import com.example.zalo.common.model.AttachmentKind;
import com.example.zalo.common.model.MessageDto;
import javafx.animation.AnimationTimer;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuButton;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TextField;
import javafx.scene.Scene;
import javafx.scene.Node;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

import java.awt.Desktop;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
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
    private Button attachButton;
    private HBox transferBar;
    private Label transferLabel;
    private Label attachmentError;
    private ProgressBar transferProgress;
    private Button cancelTransferButton;
    private Transfer<?> activeTransfer;
    private final Map<Long, Path> downloadedFiles = new HashMap<>();
    private final Map<Long, Long> historyWindowStarts = new HashMap<>();
    private long historySelection;
    private InlineMediaPlayer inlinePlayer;
    private VoiceComposer voiceComposer;
    private Stage fullImage;
    private Button imageButton;
    private Button videoButton;
    private final Map<Long, CompletableFuture<Image>> previews = new LinkedHashMap<>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, CompletableFuture<Image>> eldest) {
            return size() > 128;
        }
    };

    private final UserDto currentUser;
    private final AnimationTimer renderedMessages = new AnimationTimer() {
        private long lastCheck;

        @Override
        public void handle(long now) {
            if (now - lastCheck < 150_000_000) return;
            lastCheck = now;
            markRenderedMessagesSeen();
        }
    };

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
        messagesView.setCellFactory(ignored -> new MessageCell(chatClient::status, currentUser.id(),
                this::downloadFile, this::openFile, downloadedFiles::containsKey, this::showMedia, this::loadPreview,
                chatClient.avatars()));
        sendButton.setDisable(true);
        loadOlderButton.setDisable(true);
        chatClient.addMessageConsumer(this::receiveMessage);
        chatClient.addStatusConsumer(() -> UiThread.run(() -> refreshMessageCells(MessageCell::refreshStatus)));
        chatClient.addPresenceConsumer(ignored -> UiThread.run(this::refreshConversationHeader));
        chatClient.avatars().onChange(() -> UiThread.run(() -> refreshMessageCells(MessageCell::refreshAvatar)));
    }

    private void refreshMessageCells(Consumer<MessageCell> refresh) {
        for (Node node : messagesView.lookupAll(".chat-message-cell")) refresh.accept((MessageCell) node);
    }

    public void bindMedia(VBox host, Button imageButton, Button videoButton, Button microphone, MenuButton microphoneMenu) {
        this.imageButton = imageButton;
        this.videoButton = videoButton;
        inlinePlayer = new InlineMediaPlayer(statusLabel::setText);
        voiceComposer = new VoiceComposer(microphone, microphoneMenu, inlinePlayer,
                path -> sendAttachment(activeConversation, path, AttachmentKind.SOUND));
        host.getChildren().addAll(inlinePlayer, voiceComposer);
        updateAttachmentControls();
    }

    public void bindAttachments(Button attachButton, HBox transferBar, Label transferLabel, Label attachmentError,
                                ProgressBar transferProgress, Button cancelTransferButton) {
        this.attachButton = attachButton;
        this.transferBar = transferBar;
        this.transferLabel = transferLabel;
        this.attachmentError = attachmentError;
        this.transferProgress = transferProgress;
        this.cancelTransferButton = cancelTransferButton;
        attachmentError.managedProperty().bind(attachmentError.visibleProperty());
        attachButton.setDisable(true);
        cancelTransferButton.setOnAction(event -> {
            if (activeTransfer != null) {
                cancelTransferButton.setDisable(true);
                activeTransfer.cancel().run();
            }
        });
    }

    public void showConversation(ConversationDto conversation) {
        long selection = ++historySelection;
        closeMedia();
        activeConversation = conversation;
        renderedMessages.start();
        refreshConversationHeader();
        visibleMessages.clear();
        sendButton.setDisable(false);
        updateAttachmentControls();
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
                    chatClient.refreshReceipts(conversation.id());
                } else {
                    statusLabel.setText("Không thể đồng bộ thêm tin nhắn. Đang hiển thị lịch sử đã tải.");
                }
            }));
        }));
        messageField.requestFocus();
    }

    public void updateConversation(ConversationDto conversation) {
        activeConversation = conversation;
        refreshConversationHeader();
    }

    public void clearConversation() {
        historySelection++;
        closeMedia();
        activeConversation = null;
        visibleMessages.clear();
        messageField.clear();
        sendButton.setDisable(true);
        updateAttachmentControls();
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

    public void sendFile(ConversationDto conversation, Path path) {
        sendAttachment(conversation, path, AttachmentKind.FILE);
    }

    public CompletableFuture<MessageDto> sendAttachment(ConversationDto conversation, Path path, AttachmentKind kind) {
        if (activeTransfer != null || conversation == null || !isActive(conversation)) {
            String message = activeTransfer != null ? "Đang truyền một tệp khác." : "Hội thoại đã thay đổi. Hãy chọn lại tệp.";
            showAttachmentError(message);
            return CompletableFuture.failedFuture(new IOException(message));
        }
        Transfer<MessageDto> transfer = chatClient.attachments().upload(conversation.id(), path, kind, this::updateProgress);
        showTransfer(transfer, "Đang gửi " + path.getFileName(),
                message -> statusLabel.setText("Đã gửi " + message.attachment().fileName()));
        return transfer.result();
    }

    private void downloadFile(MessageDto message) {
        downloadFile(message, path -> {});
    }

    private void downloadFile(MessageDto message, Consumer<Path> afterDownload) {
        if (activeTransfer != null) return;
        Transfer<Path> transfer = chatClient.attachments().download(message, this::updateProgress);
        showTransfer(transfer, "Đang tải " + message.attachment().fileName(), path -> {
            downloadedFiles.put(message.id(), path);
            statusLabel.setText("Đã tải về " + path.getFileName());
            messagesView.refresh();
            afterDownload.accept(path);
        });
    }

    private CompletableFuture<Image> loadPreview(MessageDto message) {
        return previews.computeIfAbsent(message.id(), id -> chatClient.attachments().preview(id)
                .thenApply(bytes -> new Image(new ByteArrayInputStream(bytes))));
    }

    private void showMedia(MessageDto message) {
        Path local = downloadedFiles.get(message.id());
        if (local == null) downloadFile(message, path -> displayMedia(message, path));
        else displayMedia(message, local);
    }

    private void displayMedia(MessageDto message, Path path) {
        if (activeConversation == null || activeConversation.id() != message.conversationId()) return;
        AttachmentKind kind = message.attachment().kind();
        if (kind == AttachmentKind.IMAGE) {
            showImage(path);
        } else {
            inlinePlayer.play(path, kind == AttachmentKind.VIDEO);
        }
    }

    private void showImage(Path path) {
        if (fullImage != null) fullImage.close();
        Stage viewer = new Stage();
        fullImage = viewer;
        viewer.initOwner(messagesView.getScene().getWindow());
        viewer.setTitle(path.getFileName().toString());
        Image image = new Image(path.toUri().toString(), 1800, 1400, true, true, true);
        ImageView view = new ImageView(image);
        view.setId("fullImageView");
        view.setPreserveRatio(true);
        StackPane pane = new StackPane(view);
        pane.setStyle("-fx-background-color: #18212f;");
        view.fitWidthProperty().bind(pane.widthProperty().subtract(24));
        view.fitHeightProperty().bind(pane.heightProperty().subtract(24));
        image.errorProperty().addListener((observable, oldValue, failed) -> {
            if (failed) {
                viewer.close();
                statusLabel.setText("Không mở được ảnh đã tải.");
            }
        });
        viewer.setOnHidden(event -> {
            if (fullImage == viewer) fullImage = null;
        });
        viewer.setScene(new Scene(pane, 760, 560));
        viewer.show();
    }

    public void closeMedia() {
        renderedMessages.stop();
        if (attachmentError != null) attachmentError.setVisible(false);
        if (fullImage != null) fullImage.close();
        if (inlinePlayer != null) inlinePlayer.close();
        if (voiceComposer != null) voiceComposer.close();
    }

    private void openFile(MessageDto message) {
        Path path = downloadedFiles.get(message.id());
        if (path == null) return;
        CompletableFuture.runAsync(() -> {
            try {
                if (!Files.isRegularFile(path)) throw new IOException("Tệp không còn trên máy.");
                Desktop.getDesktop().open(path.toFile());
            } catch (IOException | RuntimeException exception) {
                UiThread.run(() -> statusLabel.setText("Không mở được tệp. Vị trí đã lưu: " + path));
            }
        });
    }

    private <T> void showTransfer(Transfer<T> transfer, String label, Consumer<T> success) {
        activeTransfer = transfer;
        attachmentError.setVisible(false);
        transferLabel.setText(label);
        transferProgress.setProgress(0);
        transferBar.setManaged(true);
        transferBar.setVisible(true);
        updateAttachmentControls();
        cancelTransferButton.setDisable(false);
        transfer.result().whenComplete((result, error) -> UiThread.run(() -> {
            activeTransfer = null;
            transferBar.setVisible(false);
            transferBar.setManaged(false);
            updateAttachmentControls();
            if (error == null) {
                success.accept(result);
            } else {
                Throwable cause = error instanceof CompletionException ? error.getCause() : error;
                showAttachmentError(cause.getMessage());
            }
        }));
    }

    private void showAttachmentError(String message) {
        attachmentError.setText(message == null || message.isBlank() ? "Không thể truyền tệp." : message);
        attachmentError.setVisible(true);
    }

    private void updateAttachmentControls() {
        boolean disabled = activeConversation == null || activeTransfer != null;
        if (attachButton != null) attachButton.setDisable(disabled);
        if (imageButton != null) imageButton.setDisable(disabled);
        if (videoButton != null) videoButton.setDisable(disabled);
        if (voiceComposer != null) voiceComposer.update(activeConversation != null, activeTransfer != null);
    }

    private void updateProgress(double progress) {
        UiThread.run(() -> transferProgress.setProgress(progress));
    }

    private void receiveMessage(MessageDto message) {
        UiThread.run(() -> {
            if (activeConversation != null && message.conversationId() == activeConversation.id()) {
                refreshVisibleMessages(false);
                messagesView.scrollTo(message);
            }
        });
    }

    private void markRenderedMessagesSeen() {
        if (activeConversation == null || visibleMessages.isEmpty() || messagesView.getScene() == null) return;
        var window = messagesView.getScene().getWindow();
        if (window == null || !window.isShowing() || (window instanceof Stage stage && stage.isIconified())) return;
        for (Node parent = messagesView; parent != null; parent = parent.getParent()) {
            if (!parent.isVisible()) return;
        }
        Node flow = messagesView.lookup(".clipped-container");
        Node viewport = flow == null ? messagesView : flow;
        var bounds = viewport.localToScene(viewport.getBoundsInLocal());
        List<MessageDto> seen = new ArrayList<>();
        for (Node node : messagesView.lookupAll(".chat-message-cell")) {
            MessageDto message = ((MessageCell) node).renderedIn(bounds);
            if (message != null && message.conversationId() == activeConversation.id()
                    && message.senderId() != currentUser.id() && chatClient.needsSeenReceipt(message)) seen.add(message);
        }
        if (!seen.isEmpty()) CompletableFuture.runAsync(() -> seen.forEach(chatClient::markSeen));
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
