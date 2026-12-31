package com.project.common.utils;

import java.util.Locale;
import java.util.Set;

public final class FileTypeUtils {
    private static final Set<String> ALLOWED = Set.of("pdf", "png", "jpg", "jpeg", "doc", "docx", "txt");

    private FileTypeUtils() {}

    public static String extension(String filename) {
        if (filename == null || !filename.contains(".")) return "";
        return filename.substring(filename.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    }

    public static boolean isAllowed(String filename) {
        return ALLOWED.contains(extension(filename));
    }
}
