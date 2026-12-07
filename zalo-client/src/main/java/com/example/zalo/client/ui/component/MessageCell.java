package com.example.zalo.client.ui.component;

import com.example.zalo.common.model.MessageDto;
import com.example.zalo.common.model.MessageStatus;
import com.example.zalo.common.model.AttachmentKind;
import com.example.zalo.client.util.UiThread;
import com.example.zalo.client.service.AvatarClient;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongPredicate;

/**
 * Zalo-style message bubble cell.
 *
 * <ul>
 *   <li>Sent messages: right-aligned, light-blue bubble (#dcf1ff)</li>
 *   <li>Received messages: left-aligned, white bubble with avatar circle</li>
 *   <li>Footer shows time and, for sent messages, the delivery status tick</li>
 * </ul>
 */
public final class MessageCell extends ListCell<MessageDto> {

    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    // Avatar colours by sender-id hash (simple palette)
    private static final String[] AVATAR_COLORS = {
        "#0068ff", "#f97316", "#8b5cf6", "#ec4899",
        "#14b8a6", "#f59e0b", "#06b6d4", "#10b981"
    };

    private final Function<Long, MessageStatus> statusProvider;
    private final long currentUserId;
    private final Consumer<MessageDto> downloadFile;
    private final Consumer<MessageDto> openFile;
    private final LongPredicate isDownloaded;
    private final Consumer<MessageDto> showMedia;
    private final Function<MessageDto, CompletableFuture<Image>> previewProvider;
    private final AvatarClient avatars;
    private Node messageBubble;
    private AvatarView senderAvatar;
    private Label sentFooter;

    public MessageCell(Function<Long, MessageStatus> statusProvider, long currentUserId,
                       Consumer<MessageDto> downloadFile, Consumer<MessageDto> openFile, LongPredicate isDownloaded,
                       Consumer<MessageDto> showMedia, Function<MessageDto, CompletableFuture<Image>> previewProvider,
                       AvatarClient avatars) {
        this.statusProvider  = statusProvider;
        this.currentUserId   = currentUserId;
        this.downloadFile = downloadFile;
        this.openFile = openFile;
        this.isDownloaded = isDownloaded;
        this.showMedia = showMedia;
        this.previewProvider = previewProvider;
        this.avatars = avatars;
        getStyleClass().add("chat-message-cell");
        // Remove default list-cell chrome
        setStyle("-fx-background-color: transparent; -fx-padding: 2 16;");
    }

    @Override
    protected void updateItem(MessageDto msg, boolean empty) {
        super.updateItem(msg, empty);
        setText(null);
        messageBubble = null;
        senderAvatar = null;
        sentFooter = null;
        if (empty || msg == null) {
            setGraphic(null);
            return;
        }

        HBox row = msg.senderId() == currentUserId ? buildSentRow(msg) : buildReceivedRow(msg);
        row.setId("message-row-" + msg.id());
        LocalDate date = dayOf(msg);
        int index = getIndex();
        LocalDate previousDay = index > 0 && index < getListView().getItems().size()
                ? dayOf(getListView().getItems().get(index - 1)) : null;
        if (!date.equals(previousDay)) {
            setGraphic(new VBox(6, dateSeparator(date, msg.id()), row));
        } else {
            setGraphic(row);
        }
    }

    private static LocalDate dayOf(MessageDto message) {
        return Instant.ofEpochMilli(message.sentAt()).atZone(ZoneId.systemDefault()).toLocalDate();
    }

    private static Node dateSeparator(LocalDate date, long messageId) {
        LocalDate today = LocalDate.now();
        String prefix = date.equals(today) ? "Hôm nay · " : date.equals(today.minusDays(1)) ? "Hôm qua · " : "";
        Label label = new Label(prefix + DATE_FMT.format(date));
        label.setId("message-date-" + messageId);
        label.setStyle("-fx-background-color: #e2e8f0; -fx-background-radius: 10; -fx-padding: 3 10; -fx-font-size: 11px; -fx-text-fill: #475569;");
        HBox separator = new HBox(label);
        separator.setAlignment(Pos.CENTER);
        return separator;
    }

    public MessageDto renderedIn(Bounds viewport) {
        if (isEmpty() || !isVisible() || messageBubble == null || messageBubble.getScene() == null) return null;
        Bounds bounds = messageBubble.localToScene(messageBubble.getBoundsInLocal());
        double visibleHeight = Math.min(bounds.getMaxY(), viewport.getMaxY()) - Math.max(bounds.getMinY(), viewport.getMinY());
        return bounds.intersects(viewport) && visibleHeight >= Math.min(12, bounds.getHeight()) ? getItem() : null;
    }

    // ── Sent bubble (right-aligned) ──────────────────────────────────────────

    public void refreshStatus() {
        MessageDto msg = getItem();
        if (sentFooter == null || msg == null) return;
        MessageStatus status = statusProvider.apply(msg.id());
        String statusTick = switch (status) {
            case SENT      -> "✓";
            case DELIVERED -> "✓✓";
            case SEEN      -> "✓✓";
        };
        String tickColor = (status == MessageStatus.SEEN) ? "#0068ff" : "#90a4ae";
        sentFooter.setText(TIME_FMT.format(Instant.ofEpochMilli(msg.sentAt())) + "  " + statusTick);
        sentFooter.setStyle("-fx-font-size: 10px; -fx-text-fill: " + tickColor + ";");
        String statusText = switch (status) {
            case SENT -> "Đã gửi";
            case DELIVERED -> "Đã nhận";
            case SEEN -> "Đã xem";
        };
        sentFooter.setAccessibleText(statusText);
        sentFooter.getTooltip().setText(statusText);
    }

    private HBox buildSentRow(MessageDto msg) {
        Node content = messageContent(msg);
        sentFooter = new Label();
        sentFooter.setAlignment(Pos.CENTER_RIGHT);
        sentFooter.setId("message-status-" + msg.id());
        sentFooter.setTooltip(new Tooltip());
        refreshStatus();

        VBox bubble = new VBox(4, senderName(msg), content, sentFooter);
        bubble.setStyle("""
            -fx-background-color: #dcf1ff;
            -fx-background-radius: 16 4 16 16;
            -fx-padding: 9 13;
            """);
        bubble.setMaxWidth(400);

        messageBubble = bubble;
        HBox row = new HBox(10, bubble, avatar(msg));
        row.setAlignment(Pos.BOTTOM_RIGHT);
        HBox.setMargin(bubble, new Insets(2, 0, 2, 60));
        return row;
    }

    // ── Received bubble (left-aligned with avatar) ───────────────────────────

    private HBox buildReceivedRow(MessageDto msg) {
        Node content = messageContent(msg);

        Label footer = new Label(TIME_FMT.format(Instant.ofEpochMilli(msg.sentAt())));
        footer.setStyle("-fx-font-size: 10px; -fx-text-fill: #aaa;");

        VBox bubble = new VBox(3, senderName(msg), content, footer);
        bubble.setStyle("""
            -fx-background-color: white;
            -fx-background-radius: 4 16 16 16;
            -fx-padding: 9 13;
            -fx-effect: dropshadow(gaussian, rgba(0,0,0,0.07), 4, 0, 0, 1);
            """);
        bubble.setMaxWidth(400);

        messageBubble = bubble;
        HBox row = new HBox(10, avatar(msg), bubble);
        row.setAlignment(Pos.BOTTOM_LEFT);
        HBox.setMargin(bubble, new Insets(2, 60, 2, 0));
        return row;
    }

    private static String senderColor(MessageDto message) {
        return AVATAR_COLORS[Math.floorMod(message.senderId(), AVATAR_COLORS.length)];
    }

    private static Label senderName(MessageDto message) {
        Label name = new Label(message.senderName());
        name.setId("message-sender-" + message.id());
        name.setStyle("-fx-font-size: 11px; -fx-font-weight: bold; -fx-text-fill: " + senderColor(message) + ";");
        return name;
    }

    private AvatarView avatar(MessageDto message) {
        senderAvatar = new AvatarView(message.senderName(), senderColor(message), 32);
        senderAvatar.setId("message-avatar-" + message.id());
        refreshAvatar();
        return senderAvatar;
    }

    public void refreshAvatar() {
        MessageDto message = getItem();
        if (senderAvatar != null && message != null) senderAvatar.show(avatars.image(message.senderId(), message.conversationId()));
    }

    private Node messageContent(MessageDto message) {
        if (message.attachment() == null) return EmojiImages.message(message.content());
        AttachmentKind kind = message.attachment().kind();

        Label name = new Label(message.attachment().fileName());
        name.setWrapText(true);
        name.setMaxWidth(350);
        name.setStyle("-fx-font-size: 14px; -fx-font-weight: bold; -fx-text-fill: #172b4d;");
        Label size = new Label(formatSize(message.attachment().sizeBytes()));
        size.setStyle("-fx-font-size: 11px; -fx-text-fill: #64748b;");
        Button download = new Button("Tải về");
        download.setId("download-file-" + message.id());
        download.setOnAction(event -> downloadFile.accept(message));
        HBox actions = new HBox(6, download);
        if (isDownloaded.test(message.id())) {
            Button open = new Button("Mở tệp");
            open.setId("open-file-" + message.id());
            open.setOnAction(event -> openFile.accept(message));
            actions.getChildren().add(open);
        }
        VBox content = new VBox(4, name, size, actions);
        if (kind != AttachmentKind.FILE) {
            String label = switch (kind) {
                case IMAGE -> "Xem ảnh";
                case VIDEO -> "Phát video";
                case SOUND -> "Phát bản ghi";
                case FILE -> throw new IllegalStateException("Files do not have inline actions");
            };
            Button view = new Button(label);
            view.setId("view-media-" + message.id());
            view.setOnAction(event -> showMedia.accept(message));
            actions.getChildren().add(0, view);
            if (kind.hasPreview()) content.getChildren().add(0, mediaPreview(message));
        }
        return content;
    }

    private Node mediaPreview(MessageDto message) {
        ImageView image = new ImageView();
        image.setId("preview-media-" + message.id());
        image.setFitWidth(224);
        image.setFitHeight(132);
        image.setPreserveRatio(true);
        image.setAccessibleText(message.attachment().fileName());
        Label state = new Label("Đang tải ảnh xem trước…");
        StackPane preview = new StackPane(image, state);
        preview.setMinHeight(82);
        preview.setPrefSize(224, 132);
        preview.setStyle("-fx-background-color: #edf2f7; -fx-background-radius: 6;");
        previewProvider.apply(message).whenComplete((loaded, error) -> UiThread.run(() -> {
            if (error == null && !loaded.isError()) {
                image.setImage(loaded);
                state.setVisible(false);
                preview.setOnMouseClicked(event -> showMedia.accept(message));
            } else {
                state.setText("Không tải được ảnh xem trước");
            }
        }));
        return preview;
    }

    private static String formatSize(long size) {
        if (size < 1024) return size + " B";
        if (size < 1024 * 1024) return String.format("%.1f KiB", size / 1024.0);
        return String.format("%.1f MiB", size / (1024.0 * 1024));
    }
}
