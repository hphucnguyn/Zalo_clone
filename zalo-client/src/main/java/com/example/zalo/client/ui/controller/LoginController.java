package com.example.zalo.client.ui.controller;

import com.example.zalo.client.net.TcpClient;
import com.example.zalo.client.service.AuthClient;
import com.example.zalo.client.state.ConnectionState;
import com.example.zalo.client.util.UiThread;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;

import java.util.function.Consumer;
import com.example.zalo.common.model.UserDto;

/** Login screen; connects to server and handles authentication. */
public final class LoginController {

    private final TcpClient tcpClient;
    private final AuthClient authClient;
    private final Consumer<UserDto> authenticatedConsumer;
    private final Runnable onGoToRegister;

    @FXML private TextField usernameField;
    @FXML private PasswordField passwordField;
    @FXML private Button loginButton;
    @FXML private Hyperlink registerLink;
    @FXML private Label statusLabel;

    public LoginController(
            TcpClient tcpClient,
            AuthClient authClient,
            Consumer<UserDto> authenticatedConsumer,
            Runnable onGoToRegister) {
        this.tcpClient = tcpClient;
        this.authClient = authClient;
        this.authenticatedConsumer = authenticatedConsumer;
        this.onGoToRegister = onGoToRegister;
    }

    public LoginController(
            TcpClient tcpClient,
            AuthClient authClient,
            Consumer<UserDto> authenticatedConsumer) {
        this(tcpClient, authClient, authenticatedConsumer, () -> {});
    }

    @FXML
    private void initialize() {
        setActionsDisabled(true);
        statusLabel.setText("Đang kết nối an toàn tới server...");
        authClient.setDisconnectConsumer(ignored -> UiThread.run(() -> {
            if (loginButton.getScene() == null || loginButton.getScene().getWindow() == null) return;
            setActionsDisabled(false);
            statusLabel.setStyle("-fx-text-fill: #e53935;");
            statusLabel.setText("Mất kết nối với server. Bấm Đăng nhập để thử lại.");
        }));

        authClient.ensureConnected().whenComplete((ignored, exception) -> UiThread.run(() -> {
            setActionsDisabled(false);
            if (exception == null && tcpClient.state() != ConnectionState.DISCONNECTED) {
                statusLabel.setStyle("-fx-text-fill: #2e7d32;");
                statusLabel.setText("Đã kết nối TLS. Hãy đăng nhập.");
            } else {
                statusLabel.setStyle("-fx-text-fill: #e53935;");
                statusLabel.setText("Không thể kết nối an toàn tới server. Bấm Đăng nhập để thử lại.");
            }
        }));
    }

    @FXML
    private void login() {
        String username = usernameField.getText() == null ? "" : usernameField.getText().trim();
        String password = passwordField.getText() == null ? "" : passwordField.getText();

        if (username.isEmpty() || password.isEmpty()) {
            statusLabel.setStyle("-fx-text-fill: #e53935;");
            statusLabel.setText("Vui lòng nhập tên đăng nhập và mật khẩu.");
            return;
        }

        setActionsDisabled(true);
        statusLabel.setStyle("-fx-text-fill: #3c4043;");
        statusLabel.setText("Đang đăng nhập...");

        authClient.login(username, password).whenComplete((response, exception) -> UiThread.run(() -> {
            if (exception != null) {
                statusLabel.setStyle("-fx-text-fill: #e53935;");
                statusLabel.setText("Lỗi đăng nhập: Kiểm tra kết nối và thử lại.");
                setActionsDisabled(false);
                return;
            }
            if (!response.successful()) {
                statusLabel.setStyle("-fx-text-fill: #e53935;");
                statusLabel.setText(response.message());
                setActionsDisabled(false);
                return;
            }
            passwordField.clear();
            authenticatedConsumer.accept(response.user());
        }));
    }

    @FXML
    private void goToRegister() {
        if (onGoToRegister != null) {
            onGoToRegister.run();
        }
    }

    private void setActionsDisabled(boolean disabled) {
        if (loginButton != null) {
            loginButton.setDisable(disabled);
            registerLink.setDisable(disabled);
        }
    }
}
