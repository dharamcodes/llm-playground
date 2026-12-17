package com.techendear.app.core.fileprocessor;

import com.techendear.app.common.props.FileUploadProps;
import com.techendear.app.core.fileprocessor.model.ExtractedDocument;
import com.techendear.app.core.fileprocessor.validator.FileMagicNumberValidator.ValidatedFilePayload;
import com.techendear.app.exception.AppException;
import com.techendear.app.exception.constant.ErrorType;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Component;

/**
 * Extracts text from PDF resumes using PDFBox's reading-order {@link PDFTextStripper} (avoiding
 * fixed-grid character interleaving on modern/LaTeX PDFs) with an Apache Tika fallback.
 */
@Component
@RequiredArgsConstructor
public class PdfFileProcessor implements FileProcessor {

    private final FileUploadProps fileUploadProps;

    @Override
    public boolean supports(FileFormatType format) {
        return format == FileFormatType.PDF;
    }

    @Override
    public ExtractedDocument process(ValidatedFilePayload payload) {
        PdfExtraction extraction = extractWithPdfBox(payload.bytes());
        if (extraction == null) {
            NamedByteArrayResource resource =
                    new NamedByteArrayResource(payload.bytes(), payload.sanitizedFileName());
            extraction = extractWithTikaFallback(resource);
        }
        if (extraction == null || extraction.normalizedText().isBlank()) {
            throw new AppException(ErrorType.UNPROCESSABLE_DOCUMENT);
        }

        return new ExtractedDocument(
                payload.sanitizedFileName(),
                payload.format(),
                payload.bytes().length,
                extraction.pageCount(),
                payload.contentSha256(),
                extraction.normalizedText());
    }

    private PdfExtraction extractWithPdfBox(byte[] pdfBytes) {
        try (PDDocument document = Loader.loadPDF(pdfBytes)) {
            int totalPages = document.getNumberOfPages();
            if (totalPages == 0) {
                return null;
            }
            int boundedPages = Math.min(totalPages, fileUploadProps.getMaxPages());
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            stripper.setStartPage(1);
            stripper.setEndPage(boundedPages);
            String normalized =
                    TextNormalizer.normalizeAndBound(
                            stripper.getText(document), fileUploadProps.getMaxExtractedChars());
            return normalized.isBlank() ? null : new PdfExtraction(totalPages, normalized);
        } catch (IOException | RuntimeException _) {
            return null;
        }
    }

    private PdfExtraction extractWithTikaFallback(NamedByteArrayResource resource) {
        try {
            List<Document> docs = new TikaDocumentReader(resource).get();
            if (docs == null || docs.isEmpty()) {
                return null;
            }
            String combined =
                    docs.stream()
                            .map(Document::getText)
                            .filter(Objects::nonNull)
                            .collect(Collectors.joining("\n"));
            String normalized =
                    TextNormalizer.normalizeAndBound(
                            combined, fileUploadProps.getMaxExtractedChars());
            return normalized.isBlank() ? null : new PdfExtraction(1, normalized);
        } catch (RuntimeException ex) {
            throw new AppException(ErrorType.UNPROCESSABLE_DOCUMENT, ex);
        }
    }

    private record PdfExtraction(int pageCount, String normalizedText) {}

    static final class NamedByteArrayResource extends ByteArrayResource {

        private final String filename;

        NamedByteArrayResource(byte[] byteArray, String filename) {
            super(byteArray);
            this.filename = filename;
        }

        @Override
        public String getFilename() {
            return filename;
        }
    }
}
