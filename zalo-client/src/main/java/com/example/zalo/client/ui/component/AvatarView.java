package com.example.zalo.client.ui.component;

import com.example.zalo.client.util.UiThread;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;

import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/** Shows a circular profile photo with a letter while a photo is unavailable. */
public final class AvatarView extends StackPane {
    private final ImageView photo = new ImageView();
    private CompletableFuture<Image> request;

    public AvatarView(String name, String color, double size) {
        String initial = name == null || name.isBlank() ? "?"
                : new String(Character.toChars(name.codePointAt(0))).toUpperCase(Locale.ROOT);
        Circle background = new Circle(size / 2, Color.web(color));
        Label placeholder = new Label(initial);
        placeholder.setStyle("-fx-font-size: " + Math.round(size * 0.36) + "px; -fx-font-weight: bold; -fx-text-fill: white;");
        photo.setFitWidth(size);
        photo.setFitHeight(size);
        photo.setClip(new Circle(size / 2, size / 2, size / 2));
        photo.setVisible(false);
        photo.getStyleClass().add("avatar-photo");
        photo.setAccessibleText(name);
        setMinSize(size, size);
        setMaxSize(size, size);
        getChildren().addAll(background, placeholder, photo);
    }

    public void show(CompletableFuture<Image> image) {
        request = image;
        image.whenComplete((value, error) -> UiThread.run(() -> {
            if (request != image) return;
            boolean hasPhoto = error == null && value != null && !value.isError();
            photo.setImage(hasPhoto ? value : null);
            photo.setVisible(hasPhoto);
        }));
    }
}
