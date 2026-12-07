package com.example.zalo.common.model;

import java.util.List;
import java.util.Locale;

public enum AttachmentKind {
    FILE(List.of()),
    IMAGE(List.of("jpg", "jpeg", "png", "gif")),
    VIDEO(List.of("mp4", "m4v")),
    SOUND(List.of("wav"));

    private final List<String> extensions;

    AttachmentKind(List<String> extensions) {
        this.extensions = extensions;
    }

    public List<String> extensions() {
        return extensions;
    }

    public boolean accepts(String name) {
        int dot = name.lastIndexOf('.');
        return this == FILE || (dot >= 0 && extensions.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT)));
    }

    public boolean hasPreview() {
        return this == IMAGE || this == VIDEO;
    }
}
