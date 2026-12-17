package com.techendear.app.core.fileprocessor;

final class TextNormalizer {

    private TextNormalizer() {}

    static String normalizeAndBound(String rawText, int maxChars) {
        if (rawText == null) {
            return "";
        }
        String normalized =
                rawText.replace("\r\n", "\n")
                        .replace('\r', '\n')
                        .replace('\u00A0', ' ')
                        .replaceAll("[\\t\\x0B\\f ]+", " ")
                        .replaceAll(" *\n *", "\n")
                        .replaceAll("\n{3,}", "\n\n")
                        .trim();
        if (normalized.length() <= maxChars) {
            return normalized;
        }
        return normalized.substring(0, maxChars).trim();
    }
}
