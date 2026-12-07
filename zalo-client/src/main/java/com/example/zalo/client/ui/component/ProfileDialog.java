package com.example.zalo.client.ui.component;

import com.example.zalo.client.service.AvatarClient;
import com.example.zalo.client.util.UiThread;
import com.example.zalo.common.model.UserDto;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.FileChooser;
import javafx.stage.StageStyle;

/** Modal dialog showing the user profile and options including Logout. */
public final class ProfileDialog {

    private ProfileDialog() {}

    public static void show(Stage owner, UserDto user, Runnable onLogout, AvatarClient avatars) {
        Stage dialog = new Stage();
        dialog.initOwner(owner);
        dialog.initModality(Modality.APPLICATION_MODAL);
        dialog.initStyle(StageStyle.UTILITY);
        dialog.setTitle("Thông tin tài khoản");

        VBox content = new VBox(16);
        content.setPadding(new Insets(24));
        content.setAlignment(Pos.CENTER);
        content.setPrefWidth(340);
        content.setStyle("-fx-background-color: white;");

        AvatarView avatar = new AvatarView(user.displayName(), "#0068ff", 72);
        avatar.setId("profileAvatar");
        avatar.show(avatars.image(user.id(), 0));
        Label avatarStatus = new Label();
        avatarStatus.setId("avatarStatus");
        avatarStatus.setWrapText(true);
        avatarStatus.managedProperty().bind(avatarStatus.textProperty().isNotEmpty());
        Button changeAvatar = new Button("Đổi ảnh đại diện");
        changeAvatar.setId("changeAvatarButton");
        changeAvatar.setOnAction(event -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Chọn ảnh đại diện");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Ảnh JPG, PNG", "*.jpg", "*.jpeg", "*.png"));
            var file = chooser.showOpenDialog(dialog);
            if (file == null) return;
            changeAvatar.setDisable(true);
            avatarStatus.setText("Đang cập nhật ảnh…");
            avatars.upload(file.toPath()).whenComplete((ignored, error) -> UiThread.run(() -> {
                changeAvatar.setDisable(false);
                if (error == null) {
                    avatar.show(avatars.image(user.id(), 0));
                    avatarStatus.setText("Đã đổi ảnh đại diện.");
                } else {
                    Throwable cause = error instanceof java.util.concurrent.CompletionException ? error.getCause() : error;
                    avatarStatus.setText(cause.getMessage());
                }
            }));
        });

        Label nameLabel = new Label(user.displayName());
        nameLabel.setStyle("-fx-font-size: 18px; -fx-font-weight: bold; -fx-text-fill: #111;");

        Label usernameLabel = new Label("@" + user.username());
        usernameLabel.setStyle("-fx-font-size: 13px; -fx-text-fill: #666;");

        HBox statusRow = new HBox(6);
        statusRow.setAlignment(Pos.CENTER);
        Circle dot = new Circle(4);
        dot.setStyle("-fx-fill: #22c55e;");
        Label statusText = new Label("Đang hoạt động");
        statusText.setStyle("-fx-font-size: 12px; -fx-text-fill: #22c55e;");
        statusRow.getChildren().addAll(dot, statusText);

        Region separator = new Region();
        separator.setPrefHeight(1);
        separator.setStyle("-fx-background-color: #f0f0f0;");

        VBox infoBox = new VBox(8);
        infoBox.setAlignment(Pos.CENTER_LEFT);
        infoBox.setMaxWidth(Double.MAX_VALUE);
        infoBox.getChildren().addAll(
                new Label("ID người dùng: #" + user.id()),
                new Label("Bảo mật tài khoản: TLS 1.3"),
                new Label("Thiết bị: Zalo PC Desktop Client")
        );
        infoBox.getChildren().forEach(n -> n.setStyle("-fx-font-size: 12px; -fx-text-fill: #555;"));

        Button logoutBtn = new Button("Đăng xuất tài khoản");
        logoutBtn.setMaxWidth(Double.MAX_VALUE);
        logoutBtn.setStyle("-fx-background-color: #fee2e2; -fx-text-fill: #dc2626; -fx-font-weight: bold; -fx-padding: 10; -fx-background-radius: 8; -fx-cursor: hand;");
        logoutBtn.setOnAction(e -> {
            dialog.close();
            if (onLogout != null) {
                onLogout.run();
            }
        });

        Button closeBtn = new Button("Đóng");
        closeBtn.setMaxWidth(Double.MAX_VALUE);
        closeBtn.setStyle("-fx-background-color: #f3f4f6; -fx-text-fill: #374151; -fx-font-weight: bold; -fx-padding: 8; -fx-background-radius: 8; -fx-cursor: hand;");
        closeBtn.setOnAction(e -> dialog.close());

        content.getChildren().addAll(avatar, changeAvatar, avatarStatus, nameLabel, usernameLabel,
                statusRow, separator, infoBox, logoutBtn, closeBtn);

        Scene scene = new Scene(content);
        java.net.URL css = ProfileDialog.class.getResource("/css/zalo.css");
        if (css != null) {
            scene.getStylesheets().add(css.toExternalForm());
        }
        dialog.setScene(scene);
        dialog.setResizable(false);
        dialog.showAndWait();
    }
}
