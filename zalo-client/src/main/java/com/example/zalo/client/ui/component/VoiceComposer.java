package com.example.zalo.client.ui.component;

import com.example.zalo.client.service.VoiceRecorder;
import com.example.zalo.client.util.UiThread;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.RadioMenuItem;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.util.Duration;

import javax.sound.sampled.Mixer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Function;

/** Records, stages and sends a voice message for the conversation currently selected. */
public final class VoiceComposer extends HBox implements AutoCloseable {
    private final Button microphone;
    private final MenuButton microphoneMenu;
    private final Label status = new Label();
    private final Button send = new Button("Gửi bản ghi");
    private final Button preview = new Button("Nghe thử");
    private final Button discard = new Button("Bỏ");
    private final ProgressBar level = new ProgressBar(0);
    private final VoiceRecorder recorder = new VoiceRecorder();
    private final InlineMediaPlayer player;
    private final Function<Path, CompletableFuture<?>> upload;
    private VoiceRecorder.Recording recording;
    private Path staged;
    private Path sending;
    private boolean chatAvailable;
    private boolean busy;
    private boolean stopping;
    private boolean captureFailed;
    private Mixer.Info inputDevice;
    private final Timeline meter = new Timeline(new KeyFrame(Duration.millis(100), event -> {
        if (recording != null) level.setProgress(recording.level());
    }));

    public VoiceComposer(Button microphone, MenuButton microphoneMenu, InlineMediaPlayer player,
                         Function<Path, CompletableFuture<?>> upload) {
        super(8);
        this.microphone = microphone;
        this.microphoneMenu = microphoneMenu;
        this.player = player;
        this.upload = upload;
        setId("voiceComposer");
        status.setId("voiceStatus");
        status.setWrapText(true);
        send.setId("sendVoiceButton");
        preview.setId("previewVoiceButton");
        discard.setId("discardVoiceButton");
        level.setId("recordingLevel");
        level.setPrefWidth(90);
        level.setAccessibleText("Mức âm thanh từ mic");
        meter.setCycleCount(Timeline.INDEFINITE);
        setAlignment(Pos.CENTER_LEFT);
        setStyle("-fx-background-color: white; -fx-padding: 6 14;");
        getChildren().addAll(status, level, preview, send, discard);
        microphone.setOnAction(event -> recordOrStop());
        microphoneMenu.setOnShowing(event -> loadMicrophones());
        preview.setOnAction(event -> {
            if (staged != null) player.play(staged, false);
        });
        send.setOnAction(event -> sendStaged());
        discard.setOnAction(event -> close());
        updateControls();
    }

    private void loadMicrophones() {
        ToggleGroup choices = new ToggleGroup();
        RadioMenuItem defaultMic = microphoneOption("Mic mặc định", null, choices);
        microphoneMenu.getItems().setAll(defaultMic);
        CompletableFuture.supplyAsync(recorder::microphones).whenComplete((devices, error) -> UiThread.run(() -> {
            if (error != null || !microphoneMenu.isShowing() || !microphoneMenu.getItems().contains(defaultMic)) return;
            for (Mixer.Info device : devices) {
                microphoneMenu.getItems().add(microphoneOption(device.getName(), device, choices));
            }
        }));
    }

    private RadioMenuItem microphoneOption(String label, Mixer.Info device, ToggleGroup choices) {
        RadioMenuItem option = new RadioMenuItem(label);
        option.setToggleGroup(choices);
        option.setSelected(Objects.equals(device, inputDevice));
        option.setOnAction(event -> inputDevice = device);
        return option;
    }

    public void update(boolean chatAvailable, boolean busy) {
        this.chatAvailable = chatAvailable;
        this.busy = busy;
        updateControls();
    }

    private void recordOrStop() {
        if (recording != null) {
            stopping = true;
            status.setText("Đang lưu bản ghi…");
            recording.stop();
            updateControls();
            return;
        }
        if (!chatAvailable || busy || staged != null) return;
        captureFailed = false;
        VoiceRecorder.Recording started = recorder.start(inputDevice);
        recording = started;
        level.setProgress(0);
        meter.playFromStart();
        status.setText("Đang mở mic…");
        updateControls();
        started.started().thenRun(() -> UiThread.run(() -> {
            if (recording == started && !stopping) status.setText("Đang ghi âm…");
        }));
        started.result().whenComplete((path, error) -> UiThread.run(() -> {
            if (recording != started) {
                delete(path);
                return;
            }
            recording = null;
            meter.stop();
            stopping = false;
            if (error == null) {
                staged = path;
                status.setText("Bản ghi đã sẵn sàng");
            } else {
                captureFailed = true;
                status.setText(errorMessage(error));
            }
            updateControls();
        }));
    }

    private void sendStaged() {
        Path path = staged;
        if (path == null || busy || sending != null) return;
        player.closeIfPlaying(path);
        sending = path;
        updateControls();
        upload.apply(path).whenComplete((message, error) -> UiThread.run(() -> {
            sending = null;
            if (error == null || !path.equals(staged)) {
                delete(path);
                if (path.equals(staged)) staged = null;
            }
            updateControls();
        }));
    }

    private void updateControls() {
        boolean hasRecording = recording != null || staged != null || captureFailed;
        setManaged(hasRecording);
        setVisible(hasRecording);
        send.setVisible(staged != null);
        send.setManaged(staged != null);
        send.setDisable(busy || sending != null);
        preview.setVisible(staged != null);
        preview.setManaged(staged != null);
        preview.setDisable(sending != null);
        level.setVisible(recording != null);
        level.setManaged(recording != null);
        discard.setDisable(sending != null);
        microphone.setText(recording == null ? "🎤" : "Dừng ghi");
        microphone.setDisable(!chatAvailable || stopping || (recording == null && (busy || staged != null)));
        microphoneMenu.setDisable(!chatAvailable || recording != null);
    }

    @Override
    public void close() {
        if (recording != null) {
            recording.stop();
            recording = null;
        }
        stopping = false;
        captureFailed = false;
        meter.stop();
        if (staged != null) {
            player.closeIfPlaying(staged);
            if (!staged.equals(sending)) delete(staged);
        }
        staged = null;
        updateControls();
    }

    private static void delete(Path path) {
        if (path == null) return;
        CompletableFuture.runAsync(() -> {
            try {
                Files.deleteIfExists(path);
            } catch (IOException ignored) {
                path.toFile().deleteOnExit();
            }
        });
    }

    private static String errorMessage(Throwable error) {
        return error instanceof CompletionException ? error.getCause().getMessage() : error.getMessage();
    }
}
