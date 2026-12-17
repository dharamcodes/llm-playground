package com.techendear.app.core.fileprocessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.techendear.app.common.props.FileUploadProps;
import com.techendear.app.core.fileprocessor.model.ExtractedDocument;
import com.techendear.app.core.fileprocessor.validator.FileMagicNumberValidator;
import com.techendear.app.core.fileprocessor.validator.FileMagicNumberValidator.ValidatedFilePayload;
import com.techendear.app.exception.AppException;
import com.techendear.app.exception.constant.ErrorType;
import com.techendear.app.support.TestFileFixtures;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

class FileProcessorUnitTest {

    private FileUploadProps props;
    private FileMagicNumberValidator validator;
    private PdfFileProcessor pdfProcessor;
    private TikaFileProcessor tikaProcessor;
    private FileProcessorRegistry registry;

    @BeforeEach
    void setUp() {
        props = new FileUploadProps();
        validator = new FileMagicNumberValidator(props);
        pdfProcessor = new PdfFileProcessor(props);
        tikaProcessor = new TikaFileProcessor(props);
        registry = new FileProcessorRegistry(validator, List.of(pdfProcessor, tikaProcessor));
    }

    @Test
    void extractsValidPdfDocument() throws IOException {
        byte[] pdfBytes =
                TestFileFixtures.createPdf(
                        "Jane Doe - Senior Engineer", "Reduced latency by 65% across 12 services.");
        MockMultipartFile file =
                new MockMultipartFile(
                        "file", "../unsafe/jane resume.pdf", "application/pdf", pdfBytes);

        ExtractedDocument doc = registry.validateAndExtract(file);

        assertThat(doc.format()).isEqualTo(FileFormatType.PDF);
        assertThat(doc.sanitizedFileName()).isEqualTo("jane_resume.pdf");
        assertThat(doc.pageCount()).isEqualTo(1);
        assertThat(doc.contentSha256()).hasSize(64);
        assertThat(doc.normalizedText()).contains("Jane Doe", "Reduced latency by 65%");

        // Also accept PDFs with leading UTF-8 BOM/whitespace before %PDF- per ISO 32000-1
        byte[] bomPrefix = new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, '\n'};
        byte[] prefixedPdf = new byte[bomPrefix.length + pdfBytes.length];
        System.arraycopy(bomPrefix, 0, prefixedPdf, 0, bomPrefix.length);
        System.arraycopy(pdfBytes, 0, prefixedPdf, bomPrefix.length, pdfBytes.length);
        ExtractedDocument prefixedDoc =
                registry.validateAndExtract(
                        new MockMultipartFile(
                                "file", "bom-resume.pdf", "application/pdf", prefixedPdf));
        assertThat(prefixedDoc.format()).isEqualTo(FileFormatType.PDF);
        assertThat(prefixedDoc.normalizedText()).contains("Jane Doe");
    }

    @Test
    void extractsValidDocxDocument() throws IOException {
        byte[] docxBytes = TestFileFixtures.createDocx("Jane Doe Senior Java Engineer Kafka Redis");
        MockMultipartFile file =
                new MockMultipartFile(
                        "file", "resume.docx", FileFormatType.DOCX.getMimeType(), docxBytes);

        ExtractedDocument doc = registry.validateAndExtract(file);

        assertThat(doc.format()).isEqualTo(FileFormatType.DOCX);
        assertThat(doc.pageCount()).isGreaterThanOrEqualTo(1);
        assertThat(doc.normalizedText()).contains("Jane Doe", "Kafka");
    }

    @Test
    void extractsValidTxtDocument() {
        MockMultipartFile file =
                new MockMultipartFile(
                        "file",
                        "resume.txt",
                        "text/plain",
                        TestFileFixtures.SAMPLE_RESUME_TEXT.getBytes(StandardCharsets.UTF_8));

        ExtractedDocument doc = registry.validateAndExtract(file);

        assertThat(doc.format()).isEqualTo(FileFormatType.TXT);
        assertThat(doc.normalizedText()).contains("Acme Payments");
    }

    @Test
    void rejectsNullEmptyAndOversizedFiles() {
        assertThatThrownBy(() -> validator.validate(null))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.MISSING_FILE_PART);

        MockMultipartFile empty =
                new MockMultipartFile("file", "empty.txt", "text/plain", new byte[0]);
        assertThatThrownBy(() -> validator.validate(empty))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.EMPTY_FILE);

        props.setMaxSizeBytes(10);
        MockMultipartFile tooLarge =
                new MockMultipartFile(
                        "file",
                        "big.txt",
                        "text/plain",
                        "12345678901".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> validator.validate(tooLarge))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.FILE_TOO_LARGE);
    }

    @Test
    void rejectsSpoofedBinaryFakeZipZipBombAndDisallowedFormat() throws IOException {
        MockMultipartFile spoofedPdf =
                new MockMultipartFile(
                        "file",
                        "fake.pdf",
                        "application/pdf",
                        "not a pdf".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> validator.validate(spoofedPdf))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.INVALID_FILE_SIGNATURE);

        MockMultipartFile plainZip =
                new MockMultipartFile(
                        "file",
                        "archive.docx",
                        "application/zip",
                        TestFileFixtures.createPlainZip(3));
        assertThatThrownBy(() -> validator.validate(plainZip))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.INVALID_FILE_SIGNATURE);

        MockMultipartFile zipBomb =
                new MockMultipartFile(
                        "file",
                        "bomb.docx",
                        "application/zip",
                        TestFileFixtures.createPlainZip(255));
        assertThatThrownBy(() -> validator.validate(zipBomb))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.INVALID_FILE_SIGNATURE);

        MockMultipartFile nulTxt =
                new MockMultipartFile("file", "bad.txt", "text/plain", new byte[] {'a', 0x00, 'b'});
        assertThatThrownBy(() -> validator.validate(nulTxt))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.INVALID_FILE_SIGNATURE);

        MockMultipartFile controlTxt =
                new MockMultipartFile(
                        "file", "ctrl.txt", "text/plain", new byte[] {'a', 0x07, 'b'});
        assertThatThrownBy(() -> validator.validate(controlTxt))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.INVALID_FILE_SIGNATURE);

        MockMultipartFile invalidUtf8 =
                new MockMultipartFile(
                        "file", "badutf.txt", "text/plain", new byte[] {(byte) 0xFF, (byte) 0xFE});
        assertThatThrownBy(() -> validator.validate(invalidUtf8))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.INVALID_FILE_SIGNATURE);

        props.setAllowedFormats(List.of("PDF"));
        MockMultipartFile txtDisallowed =
                new MockMultipartFile(
                        "file", "ok.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> validator.validate(txtDisallowed))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.INVALID_FILE_SIGNATURE);
    }

    @Test
    void rejectsBlankAndCorruptDocumentsAndHandlesIoFailure() throws IOException {
        byte[] blankPdf = TestFileFixtures.createPdf();
        MockMultipartFile blankPdfFile =
                new MockMultipartFile("file", "blank.pdf", "application/pdf", blankPdf);
        assertThatThrownBy(() -> registry.validateAndExtract(blankPdfFile))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.UNPROCESSABLE_DOCUMENT);

        MockMultipartFile corruptPdf =
                new MockMultipartFile(
                        "file",
                        "corrupt.pdf",
                        "application/pdf",
                        "%PDF-1.7 broken".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> registry.validateAndExtract(corruptPdf))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.UNPROCESSABLE_DOCUMENT);

        MockMultipartFile blankTxt =
                new MockMultipartFile(
                        "file",
                        "spaces.txt",
                        "text/plain",
                        "   \n\t  ".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> registry.validateAndExtract(blankTxt))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.UNPROCESSABLE_DOCUMENT);

        MultipartFile failingFile = mock(MultipartFile.class);
        when(failingFile.getBytes()).thenThrow(new IOException("disk read error"));
        assertThatThrownBy(() -> validator.validate(failingFile))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.UNPROCESSABLE_DOCUMENT);

        FileProcessorRegistry emptyRegistry = new FileProcessorRegistry(validator, List.of());
        MockMultipartFile validTxt =
                new MockMultipartFile(
                        "file",
                        "ok.txt",
                        "text/plain",
                        "hello world".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> emptyRegistry.validateAndExtract(validTxt))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.INVALID_FILE_SIGNATURE);
    }

    @Test
    void sanitizesFilenamesAndNormalizesTextBounds() throws IOException {
        byte[] pdfBytes = TestFileFixtures.createPdf("Hello");
        assertThat(
                        validator
                                .validate(
                                        new MockMultipartFile(
                                                "file", null, "application/pdf", pdfBytes))
                                .sanitizedFileName())
                .isEqualTo("resume-upload");
        assertThat(
                        validator
                                .validate(
                                        new MockMultipartFile(
                                                "file", "   ", "application/pdf", pdfBytes))
                                .sanitizedFileName())
                .isEqualTo("resume-upload");
        assertThat(
                        validator
                                .validate(
                                        new MockMultipartFile(
                                                "file",
                                                "C:\\Users\\test\\my resume.pdf",
                                                "application/pdf",
                                                pdfBytes))
                                .sanitizedFileName())
                .isEqualTo("my_resume.pdf");
        String veryLong = "a".repeat(150) + ".pdf";
        assertThat(
                        validator
                                .validate(
                                        new MockMultipartFile(
                                                "file", veryLong, "application/pdf", pdfBytes))
                                .sanitizedFileName())
                .hasSize(120);

        assertThat(TextNormalizer.normalizeAndBound(null, 100)).isEmpty();
        assertThat(TextNormalizer.normalizeAndBound("line1\r\n\u00A0  \n\n\nline2", 100))
                .isEqualTo("line1\n\nline2");
        assertThat(TextNormalizer.normalizeAndBound("abcdefghij", 5)).isEqualTo("abcde");

        ValidatedFilePayload badDocx =
                new ValidatedFilePayload(
                        "bad.docx", FileFormatType.DOCX, new byte[] {1, 2, 3}, "abc");
        assertThatThrownBy(() -> tikaProcessor.process(badDocx))
                .isInstanceOf(AppException.class)
                .extracting(ex -> ((AppException) ex).getErrorType())
                .isEqualTo(ErrorType.UNPROCESSABLE_DOCUMENT);
    }
}
