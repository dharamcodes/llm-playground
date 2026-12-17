package com.techendear.app.core.rag.sanitizer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Redacts PII (emails, phone numbers, profile URLs, candidate name tokens) before any resume
 * snippet is stored in global RAG collections, and computes deterministic SHA-256 fingerprints.
 */
@Component
public class AnnotationPiiRedactor {

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}");
    private static final Pattern URL_PATTERN =
            Pattern.compile("(?i)(https?://\\S+|(?:www\\.)?(?:linkedin\\.com|github\\.com)/\\S+)");
    private static final Pattern PHONE_PATTERN =
            Pattern.compile(
                    "(?<!\\w)(?:\\+?\\d{1,3}[\\s.-]?)?(?:\\(?\\d{3}\\)?[\\s.-]?)\\d{3}[\\s.-]?\\d{4}(?!\\w)");

    public String redact(String rawText, String candidateName) {
        if (rawText == null || rawText.isBlank()) {
            return "";
        }
        String clean = EMAIL_PATTERN.matcher(rawText).replaceAll("[REDACTED_EMAIL]");
        clean = URL_PATTERN.matcher(clean).replaceAll("[REDACTED_URL]");
        clean = PHONE_PATTERN.matcher(clean).replaceAll("[REDACTED_PHONE]");
        if (candidateName != null && candidateName.trim().length() >= 3) {
            String trimmedName = candidateName.trim();
            clean =
                    Pattern.compile("(?i)" + Pattern.quote(trimmedName))
                            .matcher(clean)
                            .replaceAll("[REDACTED_CANDIDATE]");
        }
        return clean.replaceAll("\\s+", " ").trim();
    }

    public String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of()
                    .formatHex(
                            digest.digest(
                                    (text == null ? "" : text).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
