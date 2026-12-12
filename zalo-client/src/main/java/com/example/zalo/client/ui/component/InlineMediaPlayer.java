package com.example.zalo.client.ui.component;

import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.media.Media;
import javafx.scene.media.MediaException;
import javafx.scene.media.MediaPlayer;
import javafx.scene.media.MediaView;
import javafx.util.Duration;

import java.nio.file.Path;
import java.util.function.Consumer;

/** Owns the player currently shown in the conversation and its native playback resources. */
public final class InlineMediaPlayer extends VBox implements AutoCloseable {
    private final Label title = new Label();
    private final Label clock = new Label();
    private final Button toggle = new Button("Phát");
    private final Slider position = new Slider();
    private final MediaView video = new MediaView();
    private final StackPane screen = new StackPane(video);
    private final Consumer<String> onError;
    private MediaPlayer player;
    private Path playingPath;

    public InlineMediaPlayer(Consumer<String> onError) {
        this.onError = onError;
        setId("inlineMediaPlayer");
        setSpacing(6);
        setStyle("-fx-background-color: white; -fx-padding: 8 14; -fx-border-color: #e2e8f0 transparent transparent transparent;");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Button close = new Button("Đóng");
        close.setOnAction(event -> close());
        HBox header = new HBox(6, title, spacer, close);
        header.setAlignment(Pos.CENTER_LEFT);
        toggle.setId("toggleMediaPlayback");
        toggle.setOnAction(event -> togglePlayback());
        position.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(position, Priority.ALWAYS);
        position.setOnMouseReleased(event -> {
            if (player != null && !position.isDisabled()) player.seek(Duration.seconds(position.getValue()));
        });
        HBox transport = new HBox(8, toggle, position, clock);
        transport.setAlignment(Pos.CENTER_LEFT);
        video.setId("inlineVideoView");
        video.setFitWidth(360);
        video.setFitHeight(164);
        video.setPreserveRatio(true);
        screen.setStyle("-fx-background-color: #111827; -fx-background-radius: 4;");
        screen.setMinHeight(164);
        getChildren().addAll(header, screen, transport);
        setVisible(false);
        setManaged(false);
    }

    public void play(Path path, boolean withVideo) {
        close();
        try {
            Media media = new Media(path.toUri().toString());
            MediaPlayer next = new MediaPlayer(media);
            player = next;
            playingPath = path;
            title.setText(path.getFileName().toString());
            toggle.setText("Đang tải…");
            toggle.setDisable(true);
            position.setValue(0);
            position.setDisable(true);
            clock.setText("0:00");
            screen.setVisible(withVideo);
            screen.setManaged(withVideo);
            video.setMediaPlayer(withVideo ? next : null);
            media.setOnError(() -> fail(next));
            next.setOnError(() -> fail(next));
            next.setOnReady(() -> {
                if (player != next) return;
                toggle.setText("Phát");
                toggle.setDisable(false);
                Duration duration = next.getTotalDuration();
                if (!duration.isUnknown() && !duration.isIndefinite() && duration.greaterThan(Duration.ZERO)) {
                    position.setMax(duration.toSeconds());
                    position.setDisable(false);
                }
                next.play();
            });
            next.setOnPlaying(() -> {
                if (player == next) toggle.setText("Tạm dừng");
            });
            next.setOnPaused(() -> {
                if (player == next) toggle.setText("Phát");
            });
            next.setOnEndOfMedia(() -> {
                if (player != next) return;
                next.pause();
                next.seek(Duration.ZERO);
                toggle.setText("Phát");
            });
            next.currentTimeProperty().addListener((obs, oldTime, now) -> {
                if (player != next || now.isUnknown() || now.isIndefinite()) return;
                if (!position.isValueChanging()) position.setValue(now.toSeconds());
                long seconds = (long) now.toSeconds();
                clock.setText(String.format("%d:%02d", seconds / 60, seconds % 60));
            });
            setManaged(true);
            setVisible(true);
        } catch (MediaException | IllegalArgumentException error) {
            close();
            onError.accept("Không phát được tệp trong chat. Bạn có thể mở tệp bằng ứng dụng trên máy.");
        }
    }

    private void togglePlayback() {
        if (player == null) return;
        if (player.getStatus() == MediaPlayer.Status.PLAYING) player.pause();
        else player.play();
    }

    private void fail(MediaPlayer failed) {
        if (player != failed) return;
        close();
        onError.accept("Không phát được tệp trong chat. Bạn có thể mở tệp bằng ứng dụng trên máy.");
    }

    public void closeIfPlaying(Path path) {
        if (path.equals(playingPath)) close();
    }

    @Override
    public void close() {
        MediaPlayer previous = player;
        player = null;
        playingPath = null;
        video.setMediaPlayer(null);
        if (previous != null) previous.dispose();
        setVisible(false);
        setManaged(false);
    }
}
