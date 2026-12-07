package com.example.zalo.client.ui.component;

import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipInputStream;

/** Renders Unicode grapheme clusters with the bundled Twemoji PNGs. */
final class EmojiImages {
    private static final Pattern GRAPHEME = Pattern.compile("\\X");
    private static final Map<String, byte[]> PNGS = loadPngs();
    private static final Map<String, Image> IMAGES = new HashMap<>();

    private EmojiImages() { }

    static Node message(String content) {
        if (content == null || content.isEmpty()) return textLabel("");
        if (content.codePoints().noneMatch(codePoint -> codePoint >= 0x2000)) return textLabel(content);
        List<Part> parts = new ArrayList<>();
        Matcher matcher = GRAPHEME.matcher(content);
        StringBuilder text = new StringBuilder();
        int emojiCount = 0;
        boolean hasText = false;
        while (matcher.find()) {
            String grapheme = matcher.group();
            String key = imageKey(grapheme);
            if (key == null) {
                text.append(grapheme);
                hasText |= !grapheme.isBlank();
                continue;
            }
            if (!text.isEmpty()) {
                parts.add(new Part(text.toString(), null));
                text.setLength(0);
            }
            parts.add(new Part(grapheme, key));
            emojiCount++;
        }
        if (emojiCount == 0) return textLabel(content);
        if (!text.isEmpty()) parts.add(new Part(text.toString(), null));

        boolean large = !hasText && emojiCount <= 3;
        TextFlow flow = new TextFlow();
        flow.setStyle("-fx-font-size: 14px;");
        flow.setMaxWidth(380);
        flow.setAccessibleText(content);
        flow.getStyleClass().add("message-emoji-flow");
        for (Part part : parts) {
            flow.getChildren().add(part.imageKey == null ? new Text(part.text) : image(part.text, part.imageKey, large ? 48 : 19));
        }
        return flow;
    }

    static Node pickerIcon(String emoji) {
        String key = imageKey(emoji);
        return key == null ? textLabel(emoji) : image(emoji, key, 25);
    }

    private static Label textLabel(String text) {
        Label label = new Label(text);
        label.setWrapText(true);
        label.setMaxWidth(380);
        label.setStyle("-fx-font-size: 14px; -fx-text-fill: #111;");
        return label;
    }

    private static String imageKey(String grapheme) {
        if (grapheme.length() == 1 && grapheme.charAt(0) < 0x2000) return null;
        String key = toKey(grapheme);
        if (PNGS.containsKey(key)) return key;
        if (!grapheme.contains("\uFE0F")) return null;
        key = toKey(grapheme.replace("\uFE0F", ""));
        return PNGS.containsKey(key) ? key : null;
    }

    private static String toKey(String grapheme) {
        return grapheme.codePoints().mapToObj(Integer::toHexString).collect(Collectors.joining("-"));
    }

    private static ImageView image(String emoji, String key, double size) {
        ImageView view = new ImageView(IMAGES.computeIfAbsent(key, name -> new Image(new ByteArrayInputStream(PNGS.get(name)))));
        view.setFitWidth(size);
        view.setFitHeight(size);
        view.setPreserveRatio(true);
        view.setAccessibleText(emoji);
        view.getStyleClass().add("message-emoji-image");
        return view;
    }

    private static Map<String, byte[]> loadPngs() {
        InputStream resource = EmojiImages.class.getResourceAsStream("/emoji/twemoji-14.0.2-png.zip");
        if (resource == null) throw new IllegalStateException("Missing bundled emoji PNGs");
        Map<String, byte[]> pngs = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(resource)) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (!entry.isDirectory() && entry.getName().endsWith(".png")) {
                    String name = entry.getName();
                    pngs.put(name.substring(0, name.length() - 4), zip.readAllBytes());
                }
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Could not load bundled emoji PNGs", exception);
        }
        return Map.copyOf(pngs);
    }

    private record Part(String text, String imageKey) { }
}
