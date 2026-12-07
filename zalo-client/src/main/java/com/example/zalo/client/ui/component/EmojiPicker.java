package com.example.zalo.client.ui.component;

import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.layout.FlowPane;
import javafx.stage.Popup;

import java.util.List;
import java.util.function.Consumer;

/** Selects Unicode emoji using categories and the same PNGs as chat bubbles. */
public final class EmojiPicker {
    private static final List<Category> CATEGORIES = List.of(
            new Category("Cảm xúc", "😀 😂 😍 😎 😭 😡 🤔 😅 🥰 😴 🤩 🤣 😊 😮 😇 🥲"),
            new Category("Cử chỉ", "👍 👎 👏 🙏 👋 🤝 🙌 👌 ✌️ 💪 👍🏽 👩‍💻"),
            new Category("Thiên nhiên", "🐶 🐱 🐼 🦊 🌻 🌹 🌈 ⭐ ✨ 🌙 ☀️ 🔥"),
            new Category("Đồ ăn", "🍎 🍓 🍕 🍔 🍜 🍰 🍦 🧋 ☕ 🍵 🍉 🥐"),
            new Category("Hoạt động", "⚽ 🏀 🎮 🎧 🎵 🎬 🎁 🎉 🎈 🏆 ✈️ 🚗"),
            new Category("Biểu tượng", "❤️ 💔 💙 💚 💛 💜 💯 ✅ ❌ 💬 📌 🇻🇳"));

    private EmojiPicker() { }

    public static void show(Button anchor, Consumer<String> onSelect) {
        Bounds bounds = anchor.localToScreen(anchor.getBoundsInLocal());
        if (bounds == null) return;
        Popup popup = new Popup();
        popup.setAutoHide(true);
        popup.setHideOnEscape(true);

        TabPane tabs = new TabPane();
        tabs.setId("emojiCategoryTabs");
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.setPrefSize(530, 152);
        tabs.setStyle("-fx-background-color: white; -fx-border-color: #cbd5e1; -fx-border-radius: 6; -fx-background-radius: 6;");
        for (Category category : CATEGORIES) {
            FlowPane grid = new FlowPane(6, 6);
            grid.setPadding(new Insets(8));
            for (String emoji : category.emoji.split(" ")) {
                Button button = new Button();
                button.getStyleClass().add("emoji-option");
                button.setAccessibleText(emoji);
                button.setGraphic(EmojiImages.pickerIcon(emoji));
                button.setOnAction(event -> {
                    popup.hide();
                    onSelect.accept(emoji);
                });
                grid.getChildren().add(button);
            }
            tabs.getTabs().add(new Tab(category.name, grid));
        }
        popup.getContent().add(tabs);
        popup.show(anchor, bounds.getMinX(), bounds.getMinY() - tabs.getPrefHeight());
    }

    private record Category(String name, String emoji) { }
}
