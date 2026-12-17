package com.techendear.app.common.util;

import java.util.regex.Pattern;

public final class LogSanitizerUtils {

    private static final int MAX_LOG_LENGTH = 240;
    private static final Pattern CONTROL_AND_ANSI_PATTERN =
            Pattern.compile("\\u001B\\[[;\\d]*[ -/]*[@-~]|[\\r\\n\\t\\p{Cntrl}]");

    private LogSanitizerUtils() {}

    public static String sanitizeForLog(Object input) {
        if (input == null) {
            return "null";
        }
        String sanitized =
                CONTROL_AND_ANSI_PATTERN.matcher(String.valueOf(input)).replaceAll("_").trim();
        if (sanitized.length() <= MAX_LOG_LENGTH) {
            return sanitized;
        }
        return sanitized.substring(0, MAX_LOG_LENGTH) + "...";
    }
}
