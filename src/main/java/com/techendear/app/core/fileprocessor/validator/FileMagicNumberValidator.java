package com.techendear.app.core.fileprocessor.validator;

import com.techendear.app.common.props.FileUploadProps;
import com.techendear.app.core.fileprocessor.FileFormatType;
import com.techendear.app.exception.AppException;
import com.techendear.app.exception.constant.ErrorType;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

@Component
@RequiredArgsConstructor
public class FileMagicNumberValidator {

    private static final byte[] PDF_MAGIC = {'%', 'P', 'D', 'F', '-'};
    private static final int PDF_HEADER_SCAN_BYTES = 1024;
    private static final byte[] ZIP_MAGIC = {'P', 'K', 0x03, 0x04};
    private static final int MAX_ZIP_ENTRIES = 250;
    private static final long MAX_UNCOMPRESSED_DOCX_BYTES = 25L * 1024L * 1024L;
    private static final int MAX_FILENAME_LENGTH = 120;

    private final FileUploadProps fileUploadProps;

    public record ValidatedFilePayload(
            String sanitizedFileName, FileFormatType format, byte[] bytes, String contentSha256) {}

    public ValidatedFilePayload validate(MultipartFile file) {
        if (file == null) {
            throw new AppException(ErrorType.MISSING_FILE_PART);
        }
        byte[] bytes = readBytes(file);
        if (bytes.length == 0) {
            throw new AppException(ErrorType.EMPTY_FILE);
        }
        if (bytes.length > fileUploadProps.getMaxSizeBytes()) {
            throw new AppException(ErrorType.FILE_TOO_LARGE);
        }

        String sanitizedName = sanitizeFileName(file.getOriginalFilename());
        FileFormatType detectedFormat = detectAndVerifySignature(bytes, sanitizedName);
        if (!fileUploadProps.getAllowedFormats().contains(detectedFormat.name())) {
            throw new AppException(ErrorType.INVALID_FILE_SIGNATURE);
        }

        return new ValidatedFilePayload(sanitizedName, detectedFormat, bytes, sha256Hex(bytes));
    }

    private byte[] readBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException ex) {
            throw new AppException(ErrorType.UNPROCESSABLE_DOCUMENT, ex);
        }
    }

    private FileFormatType detectAndVerifySignature(byte[] bytes, String sanitizedName) {
        if (containsWithinHeader(bytes, PDF_MAGIC, PDF_HEADER_SCAN_BYTES)) {
            return FileFormatType.PDF;
        }
        if (startsWith(bytes, ZIP_MAGIC)) {
            verifyDocxArchive(bytes);
            return FileFormatType.DOCX;
        }
        if (isTxtCandidate(sanitizedName) && isValidUtf8Text(bytes)) {
            return FileFormatType.TXT;
        }
        throw new AppException(ErrorType.INVALID_FILE_SIGNATURE);
    }

    private boolean containsWithinHeader(byte[] source, byte[] signature, int maxOffset) {
        int limit = Math.min(source.length, maxOffset) - signature.length;
        for (int offset = 0; offset <= limit; offset++) {
            if (matchesAt(source, offset, signature)) {
                return true;
            }
        }
        return false;
    }

    private boolean startsWith(byte[] source, byte[] prefix) {
        return source.length >= prefix.length && matchesAt(source, 0, prefix);
    }

    private boolean matchesAt(byte[] source, int offset, byte[] target) {
        for (int i = 0; i < target.length; i++) {
            if (source[offset + i] != target[i]) {
                return false;
            }
        }
        return true;
    }

    private void verifyDocxArchive(byte[] bytes) {
        boolean hasContentTypes = false;
        boolean hasWordDocument = false;
        int entryCount = 0;
        long totalUncompressed = 0L;
        byte[] buffer = new byte[4096];

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entryCount++;
                if (entryCount > MAX_ZIP_ENTRIES) {
                    throw new AppException(ErrorType.INVALID_FILE_SIGNATURE);
                }
                String entryName = entry.getName();
                if ("[Content_Types].xml".equals(entryName)) {
                    hasContentTypes = true;
                } else if ("word/document.xml".equals(entryName)) {
                    hasWordDocument = true;
                }
                int read;
                while ((read = zis.read(buffer)) != -1) {
                    totalUncompressed += read;
                    if (totalUncompressed > MAX_UNCOMPRESSED_DOCX_BYTES) {
                        throw new AppException(ErrorType.INVALID_FILE_SIGNATURE);
                    }
                }
            }
        } catch (IOException ex) {
            throw new AppException(ErrorType.INVALID_FILE_SIGNATURE, ex);
        }

        if (!hasContentTypes || !hasWordDocument) {
            throw new AppException(ErrorType.INVALID_FILE_SIGNATURE);
        }
    }

    private boolean isTxtCandidate(String sanitizedName) {
        return sanitizedName.toLowerCase(Locale.ROOT).endsWith(".txt");
    }

    private boolean isValidUtf8Text(byte[] bytes) {
        for (byte b : bytes) {
            if (b == 0) {
                return false;
            }
        }
        try {
            String decoded =
                    StandardCharsets.UTF_8
                            .newDecoder()
                            .onMalformedInput(CodingErrorAction.REPORT)
                            .onUnmappableCharacter(CodingErrorAction.REPORT)
                            .decode(ByteBuffer.wrap(bytes))
                            .toString();
            int suspiciousControlChars = 0;
            for (int i = 0; i < decoded.length(); i++) {
                char c = decoded.charAt(i);
                if (Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t') {
                    suspiciousControlChars++;
                }
            }
            return suspiciousControlChars == 0;
        } catch (CharacterCodingException _) {
            return false;
        }
    }

    static String sanitizeFileName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return "resume-upload";
        }
        String normalizedSlashes = rawName.replace('\\', '/');
        String baseName = Paths.get(normalizedSlashes).getFileName().toString();
        String cleaned = baseName.replaceAll("[^a-zA-Z0-9._-]", "_").trim();
        if (cleaned.isBlank()) {
            return "resume-upload";
        }
        if (cleaned.length() <= MAX_FILENAME_LENGTH) {
            return cleaned;
        }
        return cleaned.substring(cleaned.length() - MAX_FILENAME_LENGTH);
    }

    static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
