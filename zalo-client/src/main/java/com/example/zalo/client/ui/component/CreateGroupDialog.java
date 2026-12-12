package com.example.zalo.client.ui.component;

import com.example.zalo.client.service.ChatClient;
import com.example.zalo.client.service.FriendClient;
import com.example.zalo.client.util.UiThread;
import com.example.zalo.common.model.ConversationDto;
import com.example.zalo.common.model.UserDto;
import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.control.cell.CheckBoxListCell;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import javafx.util.StringConverter;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Creates a group and its initial membership in one server request. */
public final class CreateGroupDialog {
    private CreateGroupDialog() { }

    public static Optional<ConversationDto> show(Window owner, FriendClient friends, ChatClient chat) {
        Dialog<ConversationDto> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("Tạo nhóm");
        ButtonType create = new ButtonType("Tạo nhóm", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().setAll(create, ButtonType.CANCEL);

        TextField name = new TextField();
        name.setId("groupNameField");
        name.setPromptText("Tên nhóm");
        Label instructions = new Label("Chọn ít nhất 2 bạn bè");
        Label placeholder = new Label("Đang tải danh sách bạn bè…");
        Label feedback = new Label();
        feedback.setWrapText(true);
        ListView<UserDto> candidates = new ListView<>();
        candidates.setId("groupFriendsList");
        candidates.setPrefSize(350, 240);
        candidates.setPlaceholder(placeholder);
        Map<UserDto, BooleanProperty> checked = new HashMap<>();
        var selected = FXCollections.<Long>observableArrayList();
        candidates.setCellFactory(CheckBoxListCell.forListView(checked::get, new StringConverter<UserDto>() {
            @Override public String toString(UserDto user) {
                return user == null ? "" : user.displayName() + " (@" + user.username() + ")";
            }
            @Override public UserDto fromString(String text) { throw new UnsupportedOperationException(); }
        }));
        dialog.getDialogPane().setContent(new VBox(8, name, instructions, candidates, feedback));

        var submitting = new SimpleBooleanProperty(false);
        Button confirm = (Button) dialog.getDialogPane().lookupButton(create);
        confirm.setId("confirmCreateGroupButton");
        confirm.disableProperty().bind(submitting.or(Bindings.createBooleanBinding(() -> {
            String title = name.getText().trim();
            return title.isEmpty() || title.length() > 60 || selected.size() < 2;
        }, name.textProperty(), selected)));
        dialog.getDialogPane().lookupButton(ButtonType.CANCEL).disableProperty().bind(submitting);
        name.disableProperty().bind(submitting);
        candidates.disableProperty().bind(submitting);
        dialog.setOnCloseRequest(event -> {
            if (submitting.get()) event.consume();
        });
        confirm.addEventFilter(ActionEvent.ACTION, event -> {
            event.consume();
            submitting.set(true);
            feedback.setText("Đang tạo nhóm…");
            chat.createGroup(name.getText().trim(), List.copyOf(selected)).whenComplete((conversation, error) ->
                    UiThread.run(() -> {
                        submitting.set(false);
                        if (error == null) {
                            dialog.setResult(conversation);
                            dialog.close();
                        } else {
                            feedback.setText(error.getMessage());
                        }
                    }));
        });
        dialog.setResultConverter(button -> null);

        friends.friends().whenComplete((users, error) -> UiThread.run(() -> {
            if (error != null) {
                placeholder.setText("Không tải được danh sách bạn bè.");
                return;
            }
            placeholder.setText("Chưa có bạn bè trong danh bạ.");
            for (UserDto user : users) {
                var choice = new SimpleBooleanProperty();
                checked.put(user, choice);
                choice.addListener((observable, previous, chosen) -> {
                    if (chosen) selected.add(user.id());
                    else selected.remove(Long.valueOf(user.id()));
                });
            }
            candidates.getItems().setAll(users);
        }));
        return dialog.showAndWait();
    }
}
