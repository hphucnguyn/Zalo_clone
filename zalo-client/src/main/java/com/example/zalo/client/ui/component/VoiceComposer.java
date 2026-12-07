package com.example.zalo.client.ui.component;

import com.example.zalo.client.service.VoiceRecorder;
import com.example.zalo.client.util.UiThread;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.function.Function;

/** Records, stages and sends a voice message for the conversation currently selected. */
public final class VoiceComposer extends HBox implements AutoCloseable {
    private final Button microphone;
    private final Label status = new Label();
    private final Button send = new Button("Gửi bản ghi");
    private final Button discard = new Button("Bỏ");
    private final VoiceRecorder recorder = new VoiceRecorder();
    private final Function<Path, CompletableFuture<?>> upload;
    private final Consumer<String> onError;
    private VoiceRecorder.Recording recording;
    private Path staged;
    private Path sending;
    private boolean chatAvailable;
    private boolean busy;
    private boolean stopping;

    public VoiceComposer(Button microphone, Function<Path, CompletableFuture<?>> upload, Consumer<String> onError) {
        super(8);
        this.microphone = microphone;
        this.upload = upload;
        this.onError = onError;
        setId("voiceComposer");
        status.setId("voiceStatus");
        send.setId("sendVoiceButton");
        discard.setId("discardVoiceButton");
        setAlignment(Pos.CENTER_LEFT);
        setStyle("-fx-background-color: white; -fx-padding: 6 14;");
        getChildren().addAll(status, send, discard);
        microphone.setOnAction(event -> recordOrStop());
        send.setOnAction(event -> sendStaged());
        discard.setOnAction(event -> close());
        updateControls();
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
        VoiceRecorder.Recording started = recorder.start();
        recording = started;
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
            stopping = false;
            if (error == null) {
                staged = path;
                status.setText("Bản ghi đã sẵn sàng");
            } else {
                onError.accept(errorMessage(error));
            }
            updateControls();
        }));
    }

    private void sendStaged() {
        Path path = staged;
        if (path == null || busy || sending != null) return;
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
        boolean hasRecording = recording != null || staged != null;
        setManaged(hasRecording);
        setVisible(hasRecording);
        send.setVisible(staged != null);
        send.setManaged(staged != null);
        send.setDisable(busy || sending != null);
        discard.setDisable(sending != null);
        microphone.setText(recording == null ? "🎤" : "Dừng ghi");
        microphone.setDisable(!chatAvailable || stopping || (recording == null && (busy || staged != null)));
    }

    @Override
    public void close() {
        if (recording != null) {
            recording.stop();
            recording = null;
        }
        stopping = false;
        if (staged != null && !staged.equals(sending)) delete(staged);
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
