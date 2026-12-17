package com.techendear.app.core.fileprocessor;

import com.techendear.app.common.props.FileUploadProps;
import com.techendear.app.core.fileprocessor.model.ExtractedDocument;
import com.techendear.app.core.fileprocessor.validator.FileMagicNumberValidator.ValidatedFilePayload;
import com.techendear.app.exception.AppException;
import com.techendear.app.exception.constant.ErrorType;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class TikaFileProcessor implements FileProcessor {

    private static final double WORDS_PER_PAGE = 450.0;

    private final FileUploadProps fileUploadProps;

    @Override
    public boolean supports(FileFormatType format) {
        return format == FileFormatType.DOCX || format == FileFormatType.TXT;
    }

    @Override
    public ExtractedDocument process(ValidatedFilePayload payload) {
        List<Document> documents;
        try {
            TikaDocumentReader reader =
                    new TikaDocumentReader(
                            new PdfFileProcessor.NamedByteArrayResource(
                                    payload.bytes(), payload.sanitizedFileName()));
            documents = reader.get();
        } catch (RuntimeException ex) {
            throw new AppException(ErrorType.UNPROCESSABLE_DOCUMENT, ex);
        }

        if (documents == null || documents.isEmpty()) {
            throw new AppException(ErrorType.UNPROCESSABLE_DOCUMENT);
        }

        String combined =
                documents.stream()
                        .map(Document::getText)
                        .filter(Objects::nonNull)
                        .collect(Collectors.joining("\n"));

        String normalized =
                TextNormalizer.normalizeAndBound(combined, fileUploadProps.getMaxExtractedChars());
        if (normalized.isBlank()) {
            throw new AppException(ErrorType.UNPROCESSABLE_DOCUMENT);
        }

        int wordCount = normalized.split("\\s+").length;
        int estimatedPages = Math.max(1, (int) Math.ceil(wordCount / WORDS_PER_PAGE));

        return new ExtractedDocument(
                payload.sanitizedFileName(),
                payload.format(),
                payload.bytes().length,
                estimatedPages,
                payload.contentSha256(),
                normalized);
    }
}
