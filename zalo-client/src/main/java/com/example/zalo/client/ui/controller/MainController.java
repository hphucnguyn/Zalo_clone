package com.example.zalo.client.ui.controller;

import com.example.zalo.client.net.TcpClient;
import com.example.zalo.client.service.ChatClient;
import com.example.zalo.client.service.FriendClient;
import com.example.zalo.client.ui.component.ConversationCell;
import com.example.zalo.client.ui.component.ProfileDialog;
import com.example.zalo.client.ui.component.SettingsDialog;
import com.example.zalo.client.util.UiThread;
import com.example.zalo.common.model.ConversationDto;
import com.example.zalo.common.model.MessageDto;
import com.example.zalo.common.model.UserDto;
import com.example.zalo.common.model.FriendRequestDto;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;
import javafx.stage.Stage;
import javafx.stage.FileChooser;
import javafx.scene.layout.GridPane;
import javafx.stage.Popup;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Main window controller with 100% REAL data:
 * - Real conversations from database and SQLite cache
 * - Real direct contacts & presence
 * - Real group members and chat history
 * - Clean empty states when user hasn't added any data yet
 */
public final class MainController {

    private final ChatClient chatClient;
    private final TcpClient tcpClient;
    private final UserDto currentUser;
    private final Runnable onLogout;
    private final ChatController chatController;
    private final FriendClient friendClient;

    private final ObservableList<ConversationDto> conversations = FXCollections.observableArrayList();
    private final ObservableList<UserDto> contacts = FXCollections.observableArrayList();
    private final ObservableList<FriendRequestDto> friendRequests = FXCollections.observableArrayList();
    private boolean showingRequests;
    private boolean showingGroups;
    private boolean updatingConversations;
    private final ObservableList<String> todoItems = FXCollections.observableArrayList();
    private final ObservableList<String> cloudItems = FXCollections.observableArrayList();

    // ── Nav Sidebar ──
    @FXML private StackPane navAvatarBtn;
    @FXML private Label welcomeLabel;
    @FXML private StackPane navChatBtn;
    @FXML private StackPane navContactsBtn;
    @FXML private StackPane navTodoBtn;
    @FXML private StackPane navCloudBtn;
    @FXML private StackPane navSettingsBtn;

    // ── Tab Containers ──
    @FXML private HBox chatViewContainer;
    @FXML private HBox contactsViewContainer;
    @FXML private VBox todoViewContainer;
    @FXML private VBox cloudViewContainer;

    // ── Chat View Controls ──
    @FXML private TextField recipientUsernameField;
    @FXML private Button openDirectButton;
    @FXML private TextField groupNameField;
    @FXML private Button createGroupButton;
    @FXML private Label statusLabel;
    @FXML private Label offlineBanner;
    @FXML private ListView<ConversationDto> conversationsView;
    @FXML private Button btnEmoji;

    @FXML private Label topbarAvatarIcon;
    @FXML private Label conversationLabel;
    @FXML private Label presenceLabel;
    @FXML private Button addMemberButton;
    @FXML private Button leaveGroupButton;
    @FXML private HBox addMemberBar;
    @FXML private TextField memberUsernameField;

    @FXML private ListView<MessageDto> messagesView;
    @FXML private Button loadOlderButton;
    @FXML private TextField messageField;
    @FXML private Button sendButton;

    // ── Right Info Panel ──
    @FXML private VBox infoPanel;
    @FXML private Label infoAvatarLabel;
    @FXML private Label infoNameLabel;
    @FXML private Label infoStatusLabel;
    @FXML private VBox infoMembersBox;
    @FXML private VBox infoMembersList;
    @FXML private VBox infoMediaContainer;
    @FXML private VBox infoFilesContainer;

    // ── Contacts View Controls ──
    @FXML private TextField contactSearchField;
    @FXML private ListView<UserDto> contactsListView;
    @FXML private Button subContactsFriendsBtn;
    @FXML private Button subContactsGroupsBtn;
    @FXML private Button subContactsRequestsBtn;

    // ── Todo View Controls ──
    @FXML private TextField newTodoField;
    @FXML private ListView<String> todoListView;

    // ── Cloud View Controls ──
    @FXML private TextField cloudNoteField;
    @FXML private ListView<String> cloudListView;

    public MainController(ChatClient chatClient, TcpClient tcpClient, UserDto currentUser, Runnable onLogout) {
        this(chatClient, tcpClient, currentUser, onLogout, new FriendClient(tcpClient));
    }

    public MainController(ChatClient chatClient, TcpClient tcpClient, UserDto currentUser, Runnable onLogout, FriendClient friendClient) {
        this.chatClient = chatClient;
        this.tcpClient = tcpClient;
        this.currentUser = currentUser;
        this.onLogout = onLogout;
        this.chatController = new ChatController(chatClient, currentUser);
        this.friendClient = friendClient;
    }

    public MainController(ChatClient chatClient, TcpClient tcpClient, UserDto currentUser) {
        this(chatClient, tcpClient, currentUser, () -> {});
    }

    @FXML
    private void initialize() {
        // User avatar initial
        String initial = currentUser.displayName().isEmpty()
                ? "?"
                : String.valueOf(currentUser.displayName().charAt(0)).toUpperCase();
        welcomeLabel.setText(initial);

        // Tooltips on nav sidebar
        if (navAvatarBtn != null) Tooltip.install(navAvatarBtn, new Tooltip("Hồ sơ tài khoản"));
        if (navChatBtn != null) {
            Tooltip.install(navChatBtn, new Tooltip("Tin nhắn (Chat)"));
            setActiveNav(navChatBtn);
        }
        if (navContactsBtn != null) Tooltip.install(navContactsBtn, new Tooltip("Danh bạ"));
        if (navTodoBtn != null) Tooltip.install(navTodoBtn, new Tooltip("To-do (Giao việc)"));
        if (navCloudBtn != null) Tooltip.install(navCloudBtn, new Tooltip("Cloud của tôi"));
        if (navSettingsBtn != null) Tooltip.install(navSettingsBtn, new Tooltip("Cài đặt"));

        // Bind ChatController
        chatController.bind(messagesView, messageField, sendButton, loadOlderButton,
                conversationLabel, statusLabel);
        chatClient.setCurrentUser(currentUser);

        // Setup Conversations ListView
        Label emptyConvLabel = new Label("Chưa có hội thoại nào.\nNhập username để bắt đầu chat 1-1 hoặc tạo nhóm.");
        emptyConvLabel.setStyle("-fx-text-fill: #94a3b8; -fx-font-size: 12px; -fx-text-alignment: CENTER;");
        conversationsView.setPlaceholder(emptyConvLabel);
        conversationsView.setItems(conversations);
        conversationsView.setCellFactory(ignored ->
                new ConversationCell(chatClient::latestMessage, chatClient::isOnline));
        chatClient.loadCachedPreviews().thenRun(() -> UiThread.run(conversationsView::refresh));
        conversationsView.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, newVal) -> {
            if (!updatingConversations && newVal != null) {
                activateConversation(newVal);
            }
        });

        updateGroupControls(null);
        chatClient.addConversationConsumer(loaded -> UiThread.run(() -> applyConversations(loaded)));
        chatClient.addSystemConsumer((id, content) -> UiThread.run(() -> {
            ConversationDto active = chatController.activeConversation();
            if (active != null && active.id() == id) {
                statusLabel.setStyle("-fx-text-fill: #475569;");
                statusLabel.setText(content);
            }
        }));

        // Offline Banner
        offlineBanner.setManaged(false);
        offlineBanner.setVisible(false);
        tcpClient.addDisconnectConsumer(ignored -> UiThread.run(() -> {
            offlineBanner.setManaged(true);
            offlineBanner.setVisible(true);
            statusLabel.setStyle("-fx-text-fill: #b45309;");
            statusLabel.setText("Đang offline: xem lịch sử đã lưu.");
        }));

        chatClient.addPresenceConsumer(ignored -> UiThread.run(() -> {
            refreshPresence();
            conversationsView.refresh();
            contactsListView.refresh();
        }));

        chatClient.addMessageConsumer(msg -> UiThread.run(conversationsView::refresh));

        // Setup Contacts ListView with REAL data
        setupContactsView();
        loadFriends();
        friendClient.onUpdate(packet -> UiThread.run(() -> {
            if (packet.data().has("sender")) loadFriendRequests();
            if (packet.data().has("accepted")) { loadFriends(); loadFriendRequests(); }
        }));

        // Setup Todo ListView (starts empty for real user tasks)
        setupTodoView();

        // Setup Cloud ListView (starts empty for real user notes)
        setupCloudView();

        chatClient.refreshConversations().whenComplete((loaded, error) -> {
            if (error == null) return;
            chatClient.loadCachedConversations().whenComplete((cached, cacheError) -> UiThread.run(() -> {
                if (cacheError == null) applyConversations(cached);
                statusLabel.setText("Không thể đồng bộ hội thoại với server.");
            }));
        });
    }

    // ── Tab Switching ──

    @FXML
    public void navChat() {
        setActiveNav(navChatBtn);
        showContainer(chatViewContainer);
    }

    @FXML
    public void navContacts() {
        setActiveNav(navContactsBtn);
        showContainer(contactsViewContainer);
        showFriendsList();
    }

    @FXML
    public void navTodo() {
        setActiveNav(navTodoBtn);
        showContainer(todoViewContainer);
    }

    @FXML
    public void navCloud() {
        setActiveNav(navCloudBtn);
        showContainer(cloudViewContainer);
    }

    @FXML
    public void openSettings() {
        Stage stage = (Stage) welcomeLabel.getScene().getWindow();
        SettingsDialog.show(stage);
    }

    @FXML
    public void openProfile() {
        Stage stage = (Stage) welcomeLabel.getScene().getWindow();
        ProfileDialog.show(stage, currentUser, onLogout);
    }

    private void setActiveNav(StackPane targetBtn) {
        StackPane[] navBtns = {navChatBtn, navContactsBtn, navTodoBtn, navCloudBtn};
        for (StackPane btn : navBtns) {
            if (btn != null) {
                btn.getStyleClass().remove("active");
            }
        }
        if (targetBtn != null) {
            targetBtn.getStyleClass().add("active");
        }
    }

    private void showContainer(Node activeNode) {
        Node[] nodes = {chatViewContainer, contactsViewContainer, todoViewContainer, cloudViewContainer};
        for (Node node : nodes) {
            if (node != null) {
                boolean match = (node == activeNode);
                node.setVisible(match);
                node.setManaged(match);
            }
        }
    }

    // ── Right Info Panel ──

    @FXML
    public void toggleInfoPanel() {
        boolean isVisible = infoPanel.isVisible();
        infoPanel.setVisible(!isVisible);
        infoPanel.setManaged(!isVisible);
        if (!isVisible) {
            updateInfoPanelData();
        }
    }

    private void updateInfoPanelData() {
        ConversationDto active = chatController.activeConversation();
        if (active == null) {
            infoNameLabel.setText("Chưa chọn hội thoại");
            infoAvatarLabel.setText("?");
            infoStatusLabel.setText("");
            infoMembersBox.setVisible(false);
            infoMembersBox.setManaged(false);
            return;
        }

        boolean isGroup = "GROUP".equalsIgnoreCase(active.type());
        String name = isGroup
                ? (active.name() != null ? active.name() : "Nhóm")
                : (active.counterpart() != null ? active.counterpart().displayName() : "Hội thoại");

        infoNameLabel.setText(name);
        infoAvatarLabel.setText(name.isEmpty() ? "?" : String.valueOf(name.charAt(0)).toUpperCase());

        if (isGroup) {
            infoStatusLabel.setText("Nhóm trò chuyện");
            infoMembersBox.setVisible(true);
            infoMembersBox.setManaged(true);
            infoMembersList.getChildren().clear();

            for (ConversationDto.Member member : active.members()) {
                addMemberToInfoList(active, member);
            }
        } else {
            boolean online = active.counterpart() != null && chatClient.isOnline(active.counterpart().id());
            infoStatusLabel.setText(online ? "● Đang hoạt động" : "○ Offline");
            infoStatusLabel.setStyle(online ? "-fx-text-fill: #22c55e;" : "-fx-text-fill: #999;");
            infoMembersBox.setVisible(false);
            infoMembersBox.setManaged(false);
        }
    }

    private void addMemberToInfoList(ConversationDto group, ConversationDto.Member member) {
        boolean self = member.user().id() == currentUser.id();
        boolean owner = "OWNER".equals(member.role());
        String name = member.user().displayName() + (self ? " (Bạn)" : "");
        String role = switch (member.role()) {
            case "OWNER" -> "Trưởng nhóm";
            case "ADMIN" -> "Phó nhóm";
            default -> "Thành viên";
        };
        String color = owner ? "#0068ff" : "#8b5cf6";
        HBox row = new HBox(8);
        row.setAlignment(Pos.CENTER_LEFT);
        row.setStyle("-fx-padding: 4 0;");

        Circle av = new Circle(12);
        av.setStyle("-fx-fill: " + color + ";");
        Label initial = new Label(name.isEmpty() ? "?" : String.valueOf(name.charAt(0)).toUpperCase());
        initial.setStyle("-fx-font-size: 10px; -fx-font-weight: bold; -fx-text-fill: white;");
        StackPane avPane = new StackPane(av, initial);

        Label nameLbl = new Label(name);
        nameLbl.setStyle("-fx-font-size: 12px; -fx-text-fill: #333;");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Label roleLbl = new Label(role);
        roleLbl.setStyle("-fx-font-size: 10px; -fx-background-color: #e8f0fe; -fx-text-fill: #0068ff; -fx-padding: 1 6; -fx-background-radius: 6;");

        row.getChildren().addAll(avPane, nameLbl, spacer, roleLbl);
        if (isGroupOwner(group) && !self) {
            Button remove = new Button("Xóa");
            remove.setId("removeMember-" + member.user().id());
            remove.setOnAction(event -> {
                remove.setDisable(true);
                showMembershipResult(group, chatClient.removeMember(group.id(), member.user().id()),
                        () -> statusLabel.setText("Đã xóa " + member.user().displayName() + " khỏi nhóm."), remove);
            });
            row.getChildren().add(remove);
        }
        infoMembersList.getChildren().add(row);
    }

    // ── Add Member Bar ──

    @FXML
    public void toggleAddMemberBar() {
        if (!isGroupOwner(chatController.activeConversation())) return;
        boolean visible = addMemberBar.isVisible();
        addMemberBar.setVisible(!visible);
        addMemberBar.setManaged(!visible);
        if (!visible) {
            memberUsernameField.requestFocus();
        }
    }

    // ── Chat Actions (REAL) ──

    @FXML
    private void openDirect() {
        String username = recipientUsernameField.getText() == null ? "" : recipientUsernameField.getText().trim();
        if (username.isBlank()) {
            statusLabel.setStyle("-fx-text-fill: #e53935;");
            statusLabel.setText("Nhập username người bạn muốn chat.");
            return;
        }
        openDirectButton.setDisable(true);
        statusLabel.setStyle("-fx-text-fill: #3c4043;");
        statusLabel.setText("Đang mở hội thoại...");

        chatClient.openDirect(username).whenComplete((conversation, exception) -> UiThread.run(() -> {
            openDirectButton.setDisable(false);
            if (exception != null) {
                statusLabel.setStyle("-fx-text-fill: #e53935;");
                statusLabel.setText("Không tìm thấy username '" + username + "' trên server.");
                return;
            }
            addOrSelectConversation(conversation);
            recipientUsernameField.clear();
        }));
    }

    @FXML
    private void createGroup() {
        String groupName = groupNameField.getText() == null ? "" : groupNameField.getText().trim();
        if (groupName.isBlank()) {
            statusLabel.setStyle("-fx-text-fill: #e53935;");
            statusLabel.setText("Nhập tên nhóm.");
            return;
        }
        createGroupButton.setDisable(true);
        statusLabel.setStyle("-fx-text-fill: #3c4043;");
        statusLabel.setText("Đang tạo nhóm...");

        chatClient.createGroup(groupName).whenComplete((conversation, exception) -> UiThread.run(() -> {
            createGroupButton.setDisable(false);
            if (exception != null) {
                statusLabel.setStyle("-fx-text-fill: #e53935;");
                statusLabel.setText("Không thể tạo nhóm: " + exception.getMessage());
                return;
            }
            addOrSelectConversation(conversation);
            statusLabel.setStyle("-fx-text-fill: #2e7d32;");
            statusLabel.setText("Đã tạo nhóm: " + conversation.name());
            groupNameField.clear();
        }));
    }

    @FXML
    private void addMember() {
        ConversationDto active = chatController.activeConversation();
        String memberUser = memberUsernameField.getText() == null ? "" : memberUsernameField.getText().trim();

        if (!isGroupOwner(active) || memberUser.isBlank()) {
            statusLabel.setStyle("-fx-text-fill: #e53935;");
            statusLabel.setText("Mở một nhóm rồi nhập username thành viên.");
            return;
        }
        addMemberBar.setDisable(true);
        showMembershipResult(active, chatClient.addMember(active.id(), memberUser), () -> {
            memberUsernameField.clear();
            hideAddMemberBar();
            statusLabel.setText("Đã thêm " + memberUser + " vào nhóm.");
        }, addMemberBar);
    }

    @FXML
    private void leaveGroup() {
        ConversationDto active = chatController.activeConversation();
        if (active == null || !"GROUP".equals(active.type()) || isGroupOwner(active)) return;
        leaveGroupButton.setDisable(true);
        showMembershipResult(active, chatClient.leaveGroup(active.id()),
                () -> statusLabel.setText("Đã rời nhóm " + active.name() + "."), leaveGroupButton);
    }

    private void showMembershipResult(ConversationDto group, CompletableFuture<Void> result, Runnable success, Node control) {
        result.whenComplete((ignored, error) -> UiThread.run(() -> {
            control.setDisable(false);
            ConversationDto active = chatController.activeConversation();
            if (active == null || active.id() != group.id()) return;
            statusLabel.setStyle(error == null ? "-fx-text-fill: #2e7d32;" : "-fx-text-fill: #e53935;");
            if (error == null) success.run();
            else statusLabel.setText(error.getMessage());
        }));
    }

    private boolean isGroupOwner(ConversationDto conversation) {
        return conversation != null && conversation.members().stream()
                .anyMatch(member -> member.user().id() == currentUser.id() && "OWNER".equals(member.role()));
    }

    private void updateGroupControls(ConversationDto conversation) {
        boolean owner = isGroupOwner(conversation);
        boolean canLeave = conversation != null && conversation.members().stream()
                .anyMatch(member -> member.user().id() == currentUser.id() && !"OWNER".equals(member.role()));
        addMemberButton.setVisible(owner);
        addMemberButton.setManaged(owner);
        leaveGroupButton.setVisible(canLeave);
        leaveGroupButton.setManaged(canLeave);
        if (!owner) hideAddMemberBar();
    }

    private void hideAddMemberBar() {
        addMemberBar.setVisible(false);
        addMemberBar.setManaged(false);
    }

    @FXML private void sendMessage() { chatController.send(); }
    @FXML private void loadOlder() { chatController.loadOlder(); }

    private void addOrSelectConversation(ConversationDto conversation) {
        ConversationDto existing = findConversation(conversation.id());
        if (existing == null) {
            conversations.add(0, conversation);
            if (showingGroups) refreshGroupsList();
        }
        conversationsView.getSelectionModel().select(existing == null ? conversation : existing);
    }

    private ConversationDto findConversation(long id) {
        return conversations.stream().filter(conversation -> conversation.id() == id).findFirst().orElse(null);
    }

    private void applyConversations(List<ConversationDto> loaded) {
        if (conversations.equals(loaded)) return;
        ConversationDto previous = chatController.activeConversation();
        updatingConversations = true;
        try {
            conversations.setAll(loaded);
            ConversationDto selected = previous == null ? null : findConversation(previous.id());
            if (selected != null) {
                conversationsView.getSelectionModel().select(selected);
                chatController.updateConversation(selected);
            } else {
                conversationsView.getSelectionModel().clearSelection();
                if (previous != null) {
                    chatController.clearConversation();
                    topbarAvatarIcon.setText("💬");
                    statusLabel.setText("Bạn không còn trong hội thoại này.");
                }
            }
            updateGroupControls(selected);
        } finally {
            updatingConversations = false;
        }
        refreshPresence();
        if (showingGroups) refreshGroupsList();
        if (infoPanel.isVisible()) updateInfoPanelData();
    }

    private void activateConversation(ConversationDto conversation) {
        chatController.showConversation(conversation);
        refreshPresence();
        statusLabel.setText("");

        memberUsernameField.clear();
        hideAddMemberBar();
        updateGroupControls(conversation);

        boolean isGroup = "GROUP".equalsIgnoreCase(conversation.type());
        topbarAvatarIcon.setText(isGroup ? "👥" : "👤");

        if (infoPanel.isVisible()) {
            updateInfoPanelData();
        }
    }

    private void refreshPresence() {
        ConversationDto active = chatController.activeConversation();
        if (active == null || active.counterpart() == null) {
            presenceLabel.setText("");
            return;
        }
        long counterpartId = active.counterpart().id();
        boolean online = chatClient.isOnline(counterpartId);
        presenceLabel.setStyle(online
                ? "-fx-text-fill: #22c55e; -fx-font-size: 12px;"
                : "-fx-text-fill: #9e9e9e; -fx-font-size: 12px;");
        presenceLabel.setText(online ? "● Đang hoạt động" : "○ Offline");
    }

    // ── Additional Rich Chat Feature Stubs ──

    @FXML
    private void handleCall() {
        showInfoAlert("Cuộc gọi thoại", "Tính năng gọi thoại P2P yêu cầu giao thức UDP/Voice media.");
    }

    @FXML
    private void handlePinMessage() {
        statusLabel.setStyle("-fx-text-fill: #2e7d32;");
        statusLabel.setText("Đã ghim tin nhắn vào đầu hội thoại.");
    }

        @FXML
    private void handleInsertEmoji() {
        // 1. Tạo một cửa sổ nhỏ (Popup)
        Popup popup = new Popup();
        
        // 2. Tạo một lưới (GridPane) để chứa các nút Emoji
        GridPane emojiGrid = new GridPane();
        emojiGrid.setHgap(5);
        emojiGrid.setVgap(5);
        emojiGrid.setStyle("-fx-padding: 10; -fx-background-color: white; -fx-border-color: #ccc; -fx-background-radius: 10; -fx-effect: dropshadow(three-pass-box, rgba(0,0,0,0.2), 10, 0, 0, 0);");

        // 3. Danh sách các Emoji (bạn có thể thêm tùy thích)
        String[] emojis = {"😀", "😂", "❤️", "👍", "😎", "😭", "😡", "🎉", "🔥", "🙏", 
                           "😍", "🤔", "😅", "💔", "💯", "✨", "🥰", "😴", "🤩", "👏"};
        
        int col = 0;
        int row = 0;
        
        // 4. Vòng lặp tạo nút cho từng Emoji
        for (String emo : emojis) {
            Button emojiBtn = new Button(emo);
            emojiBtn.setStyle("-fx-font-size: 20px; -fx-background-color: transparent; -fx-cursor: hand; -fx-padding: 5;");
            
            // Bấm vào emoji nào thì chèn vào ô chat
            emojiBtn.setOnAction(e -> {
                messageField.appendText(emo);
                messageField.requestFocus(); // Đưa con trỏ về ô chat
                popup.hide(); // Ẩn bảng emoji đi
            });
            
            emojiGrid.add(emojiBtn, col, row);
            col++;
            if (col == 5) { // Cứ 5 con thì xuống dòng
                col = 0;
                row++;
            }
        }

        // 5. Gắn lưới vào Popup
        popup.getContent().add(emojiGrid);
        
        // 6. Hiển thị Popup ngay phía trên nút Emoji
        if (btnEmoji != null && btnEmoji.getScene() != null && btnEmoji.getScene().getWindow() != null) {
            popup.show(btnEmoji, 
                       btnEmoji.localToScreen(0, 0).getX(), 
                       btnEmoji.localToScreen(0, 0).getY() - 130); 
        }
    }

    // --- ĐÃ CẬP NHẬT: CÁC HÀM CHỌN FILE THỰC TẾ ---

    @FXML
    private void handleSendImage() {
        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Chọn ảnh để gửi");
        fileChooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Image Files", "*.png", "*.jpg", "*.jpeg", "*.gif")
        );
        File selectedFile = fileChooser.showOpenDialog(null);
        if (selectedFile != null) {
            System.out.println("Đã chọn ảnh: " + selectedFile.getAbsolutePath());
            showInfoAlert("Gửi hình ảnh", "Đã chọn ảnh: " + selectedFile.getName() + "\n(Chức năng gửi qua mạng đang phát triển)");
        }
    }

    @FXML
    private void handleSendFile() {
        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Chọn tệp tin để gửi");
        File selectedFile = fileChooser.showOpenDialog(null);
        if (selectedFile != null) {
            System.out.println("Đã chọn file: " + selectedFile.getAbsolutePath());
            showInfoAlert("Gửi file", "Đã chọn file: " + selectedFile.getName() + "\n(Chức năng gửi qua mạng đang phát triển)");
        }
    }

    @FXML
    private void handleSendVideo() {
        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Chọn video để gửi");
        fileChooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Video Files", "*.mp4", "*.avi", "*.mkv")
        );
        File selectedFile = fileChooser.showOpenDialog(null);
        if (selectedFile != null) {
            System.out.println("Đã chọn video: " + selectedFile.getAbsolutePath());
            showInfoAlert("Gửi video", "Đã chọn video: " + selectedFile.getName() + "\n(Chức năng gửi qua mạng đang phát triển)");
        }
    }

    @FXML
    private void handleRecordAudio() {
        showInfoAlert("Tin nhắn thoại", "Chức năng thu âm đang được nhóm phát triển.");
    }

    @FXML
    private void handleScreenshot() {
        showInfoAlert("Chụp ảnh màn hình", "Nhấn tổ hợp phím Alt + A để chụp màn hình.");
    }

    @FXML
    private void handleReminder() {
        showInfoAlert("Nhắc hẹn", "Tạo nhắc hẹn trong hội thoại.");
    }

    @FXML
    private void handleQuickLike() {
        ConversationDto active = chatController.activeConversation();
        if (active != null) {
            try {
                chatClient.sendText(active.id(), "👍");
            } catch (IOException e) {
                statusLabel.setText("Không gửi được like.");
            }
        }
    }

    // ── Contacts View (100% REAL) ──

    private void setupContactsView() {
        Label emptyContactsLabel = new Label(
                "Chưa có bạn bè trong danh bạ.\nNhấn nút '+ Thêm bạn mới' ở trên để kết nối với tài khoản đã đăng ký!");
        emptyContactsLabel.setStyle("-fx-text-fill: #94a3b8; -fx-font-size: 13px; -fx-text-alignment: CENTER;");
        contactsListView.setPlaceholder(emptyContactsLabel);
        contactsListView.setItems(contacts);

        contactsListView.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(UserDto user, boolean empty) {
                super.updateItem(user, empty);
                if (empty || user == null) {
                    setGraphic(null);
                    setText(null);
                    return;
                }
                HBox row = new HBox(12);
                row.setAlignment(Pos.CENTER_LEFT);
                row.setStyle("-fx-padding: 10 16; -fx-cursor: hand;");

                String name = user.displayName() != null ? user.displayName() : user.username();
                String initial = name.isEmpty() ? "?" : String.valueOf(name.charAt(0)).toUpperCase();

                Circle av = new Circle(18);
                av.setStyle("-fx-fill: #0068ff;");
                Label avLbl = new Label(initial);
                avLbl.setStyle("-fx-font-size: 14px; -fx-font-weight: bold; -fx-text-fill: white;");
                StackPane avPane = new StackPane(av, avLbl);

                boolean online = chatClient.isOnline(user.id());
                Label nameLbl = new Label(name);
                nameLbl.setStyle("-fx-font-size: 14px; -fx-font-weight: bold; -fx-text-fill: #111;");

                Label usernameLbl = new Label(showingGroups ? "Nhóm trò chuyện"
                        : "@" + user.username() + " · " + (online ? "● Online" : "○ Offline"));
                usernameLbl.setStyle("-fx-font-size: 11px; -fx-text-fill: " + (online ? "#22c55e;" : "#94a3b8;"));

                VBox textBox = new VBox(2, nameLbl, usernameLbl);

                Region sp = new Region();
                HBox.setHgrow(sp, Priority.ALWAYS);

                if (showingRequests) {
                    FriendRequestDto request = friendRequests.stream().filter(item -> item.user().id() == user.id()).findFirst().orElse(null);
                    Button accept = new Button("Chấp nhận");
                    accept.getStyleClass().add("button-primary");
                    accept.setOnAction(event -> respondToRequest(request, true));
                    Button reject = new Button("Từ chối");
                    reject.setOnAction(event -> respondToRequest(request, false));
                    row.getChildren().addAll(avPane, textBox, sp, accept, reject);
                    setGraphic(row);
                    return;
                }

                Button chatBtn = new Button("Nhắn tin");
                    chatBtn.getStyleClass().add("button-primary");
                chatBtn.setStyle("-fx-padding: 4 14; -fx-font-size: 12px;");
                chatBtn.setOnAction(e -> {
                    navChat();
                    if (showingGroups) {
                        ConversationDto group = findConversation(user.id());
                        if (group != null) addOrSelectConversation(group);
                        return;
                    }
                    recipientUsernameField.setText(user.username());
                    openDirect();
                });

                row.getChildren().addAll(avPane, textBox, sp, chatBtn);
                setGraphic(row);
                setText(null);
            }
        });
    }

    private void loadFriends() {
        friendClient.friends().thenAccept(users -> UiThread.run(() -> {
            if (!showingRequests && !showingGroups) contacts.setAll(users);
            contactsListView.refresh();
        })).exceptionally(error -> null);
    }

    private void loadFriendRequests() {
        friendClient.requests().thenAccept(requests -> UiThread.run(() -> {
            friendRequests.setAll(requests);
            if (showingRequests) {
                contacts.setAll(requests.stream().map(FriendRequestDto::user).toList());
                contactsListView.refresh();
            }
            subContactsRequestsBtn.setText("Lời mời kết bạn (" + requests.size() + ")");
        })).exceptionally(error -> null);
    }

    private void respondToRequest(FriendRequestDto request, boolean accept) {
        if (request == null) return;
        friendClient.respond(request.requestId(), accept).whenComplete((message, error) -> UiThread.run(() -> {
            if (error != null) showInfoAlert("Lời mời kết bạn", error.getMessage());
            else statusLabel.setText(message);
            loadFriendRequests();
            if (accept) loadFriends();
        }));
    }

    @FXML
    public void showFriendsList() {
        showingRequests = false;
        showingGroups = false;
        subContactsFriendsBtn.setStyle("-fx-background-color: #e8f0fe; -fx-text-fill: #0068ff; -fx-font-weight: bold; -fx-padding: 10 12; -fx-background-radius: 8; -fx-cursor: hand;");
        subContactsGroupsBtn.setStyle("-fx-background-color: transparent; -fx-text-fill: #444; -fx-padding: 10 12; -fx-background-radius: 8; -fx-cursor: hand;");
        subContactsRequestsBtn.setStyle("-fx-background-color: transparent; -fx-text-fill: #444; -fx-padding: 10 12; -fx-background-radius: 8; -fx-cursor: hand;");
        loadFriends();
    }

    @FXML
    public void showGroupsList() {
        showingRequests = false;
        showingGroups = true;
        subContactsGroupsBtn.setStyle("-fx-background-color: #e8f0fe; -fx-text-fill: #0068ff; -fx-font-weight: bold; -fx-padding: 10 12; -fx-background-radius: 8; -fx-cursor: hand;");
        subContactsFriendsBtn.setStyle("-fx-background-color: transparent; -fx-text-fill: #444; -fx-padding: 10 12; -fx-background-radius: 8; -fx-cursor: hand;");
        subContactsRequestsBtn.setStyle("-fx-background-color: transparent; -fx-text-fill: #444; -fx-padding: 10 12; -fx-background-radius: 8; -fx-cursor: hand;");

        refreshGroupsList();
    }

    private void refreshGroupsList() {
        contacts.setAll(conversations.stream().filter(c -> "GROUP".equals(c.type()))
                .map(c -> new UserDto(c.id(), c.name(), c.name(), null, false)).toList());
        contactsListView.refresh();
    }

    @FXML
    public void showRequestsList() {
        showingRequests = true;
        showingGroups = false;
        subContactsRequestsBtn.setStyle("-fx-background-color: #e8f0fe; -fx-text-fill: #0068ff; -fx-font-weight: bold; -fx-padding: 10 12; -fx-background-radius: 8; -fx-cursor: hand;");
        subContactsFriendsBtn.setStyle("-fx-background-color: transparent; -fx-text-fill: #444; -fx-padding: 10 12; -fx-background-radius: 8; -fx-cursor: hand;");
        subContactsGroupsBtn.setStyle("-fx-background-color: transparent; -fx-text-fill: #444; -fx-padding: 10 12; -fx-background-radius: 8; -fx-cursor: hand;");
        contacts.clear();
        loadFriendRequests();
        Label emptyRequests = new Label("Không có lời mời kết bạn mới.");
        emptyRequests.setStyle("-fx-text-fill: #94a3b8; -fx-font-size: 13px;");
        contactsListView.setPlaceholder(emptyRequests);
    }

    @FXML
    private void handleFilterContacts() {
        String q = contactSearchField.getText() == null ? "" : contactSearchField.getText().trim().toLowerCase();
        if (q.isBlank()) {
            if (showingGroups) refreshGroupsList();
            else if (showingRequests) loadFriendRequests();
            else loadFriends();
        } else {
            contacts.removeIf(u -> !u.displayName().toLowerCase().contains(q) && !u.username().toLowerCase().contains(q));
        }
    }

    @FXML
    private void searchPhoneAndAddFriend() {
        TextInputDialog dialog = new TextInputDialog();
        dialog.setTitle("Tìm bạn bằng số điện thoại");
        dialog.setHeaderText("Nhập số điện thoại đầy đủ theo mã quốc gia");
        dialog.setContentText("Ví dụ: +84901234567");
        dialog.showAndWait().ifPresent(phone -> friendClient.search(phone.trim()).whenComplete((user, error) -> UiThread.run(() -> {
            if (error != null) { showInfoAlert("Tìm bạn", error.getMessage()); return; }
            if (user == null) { showInfoAlert("Tìm bạn", "Không tìm thấy tài khoản với số điện thoại này."); return; }
            Alert profile = new Alert(Alert.AlertType.CONFIRMATION);
            profile.setTitle("Hồ sơ người dùng");
            profile.setHeaderText(user.displayName());
            profile.setContentText("@" + user.username() + (user.avatarUrl() == null ? "\nChưa có ảnh đại diện." : "\nẢnh đại diện: " + user.avatarUrl()) + "\nGửi lời mời kết bạn?");
            if (user.avatarUrl() != null && !user.avatarUrl().isBlank()) {
                try { profile.setGraphic(new javafx.scene.image.ImageView(new javafx.scene.image.Image(user.avatarUrl(), 48, 48, true, true))); }
                catch (RuntimeException ignored) { }
            }
            profile.showAndWait().filter(choice -> choice == javafx.scene.control.ButtonType.OK).ifPresent(choice ->
                    friendClient.request(user.id()).whenComplete((message, requestError) -> UiThread.run(() -> {
                        if (requestError != null) showInfoAlert("Lời mời kết bạn", requestError.getMessage());
                        else showInfoAlert("Lời mời kết bạn", message);
                    })));
        })));
    }



    // ── Todo View (REAL user-created tasks) ──

    private void setupTodoView() {
        Label emptyTodo = new Label("Chưa có công việc nào.\nNhập việc cần làm vào ô trên và nhấn Enter để tạo mới.");
        emptyTodo.setStyle("-fx-text-fill: #94a3b8; -fx-font-size: 13px; -fx-text-alignment: CENTER;");
        todoListView.setPlaceholder(emptyTodo);
        todoListView.setItems(todoItems);

        todoListView.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                    return;
                }
                HBox row = new HBox(12);
                row.setAlignment(Pos.CENTER_LEFT);
                row.setStyle("-fx-padding: 10 14;");

                CheckBox cb = new CheckBox();
                Label lbl = new Label(item);
                lbl.setStyle("-fx-font-size: 13px; -fx-text-fill: #333;");

                cb.selectedProperty().addListener((obs, oldV, isDone) -> {
                    if (isDone) {
                        lbl.setStyle("-fx-font-size: 13px; -fx-text-fill: #999; -fx-strikethrough: true;");
                    } else {
                        lbl.setStyle("-fx-font-size: 13px; -fx-text-fill: #333; -fx-strikethrough: false;");
                    }
                });

                row.getChildren().addAll(cb, lbl);
                setGraphic(row);
                setText(null);
            }
        });
    }

    @FXML
    private void handleCreateTodo() {
        String text = newTodoField.getText() == null ? "" : newTodoField.getText().trim();
        if (!text.isBlank()) {
            todoItems.add(0, text);
            newTodoField.clear();
        }
    }

    // ── Cloud View (REAL user-created notes) ──

    private void setupCloudView() {
        Label emptyCloud = new Label("Cloud của bạn đang trống.\nNhập ghi chú vào ô trên để lưu trữ cá nhân.");
        emptyCloud.setStyle("-fx-text-fill: #94a3b8; -fx-font-size: 13px; -fx-text-alignment: CENTER;");
        cloudListView.setPlaceholder(emptyCloud);
        cloudListView.setItems(cloudItems);

        cloudListView.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                    return;
                }
                HBox row = new HBox(10);
                row.setAlignment(Pos.CENTER_LEFT);
                row.setStyle("-fx-padding: 12 16;");
                Label lbl = new Label(item);
                lbl.setStyle("-fx-font-size: 13px; -fx-text-fill: #333;");
                row.getChildren().add(lbl);
                setGraphic(row);
                setText(null);
            }
        });
    }

    @FXML
    private void handleSaveCloudNote() {
        String note = cloudNoteField.getText() == null ? "" : cloudNoteField.getText().trim();
        if (!note.isBlank()) {
            cloudItems.add(0, "📝 " + note);
            cloudNoteField.clear();
        }
    }

    @FXML
    private void handleUploadCloud() {
        showInfoAlert("Tải lên Cloud", "Chức năng lưu trữ file cá nhân trên máy cục bộ.");
    }

    private void showInfoAlert(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.setContentText(message);
        alert.show();
    }
}
