package com.techendear.app.core.fileprocessor;

import com.techendear.app.core.fileprocessor.model.ExtractedDocument;
import com.techendear.app.core.fileprocessor.validator.FileMagicNumberValidator;
import com.techendear.app.core.fileprocessor.validator.FileMagicNumberValidator.ValidatedFilePayload;
import com.techendear.app.exception.AppException;
import com.techendear.app.exception.constant.ErrorType;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

@Component
@RequiredArgsConstructor
public class FileProcessorRegistry {

    private final FileMagicNumberValidator validator;
    private final List<FileProcessor> processors;

    public ExtractedDocument validateAndExtract(MultipartFile file) {
        ValidatedFilePayload validated = validator.validate(file);
        return processors.stream()
                .filter(processor -> processor.supports(validated.format()))
                .findFirst()
                .orElseThrow(() -> new AppException(ErrorType.INVALID_FILE_SIGNATURE))
                .process(validated);
    }
}
