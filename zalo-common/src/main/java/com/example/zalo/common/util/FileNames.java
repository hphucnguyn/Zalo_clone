package com.example.zalo.common.util;

import java.util.regex.Pattern;

public final class FileNames {
    private static final Pattern INVALID = Pattern.compile("[\\p{Cntrl}<>:\"/\\\\|?*]");
    private static final Pattern RESERVED = Pattern.compile("(?i)^(CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³])(?:\\.|$)");

    private FileNames() { }

    public static String safeName(String input) {
        String path = input.replace('\\', '/');
        String name = INVALID.matcher(path.substring(path.lastIndexOf('/') + 1)).replaceAll("_")
                .strip().replaceAll("[. ]+$", "");
        if (name.isBlank()) return "tep-dinh-kem";
        if (RESERVED.matcher(name).find()) name = "_" + name;
        int length = name.codePointCount(0, name.length());
        if (length <= 60) return name;
        int dot = name.lastIndexOf('.');
        String extension = dot > 0 && name.length() - dot <= 16 ? name.substring(dot) : "";
        return name.substring(0, name.offsetByCodePoints(0, 60 - extension.length())) + extension;
    }
}
