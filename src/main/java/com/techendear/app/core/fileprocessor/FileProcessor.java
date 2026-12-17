package com.techendear.app.core.fileprocessor;

import com.techendear.app.core.fileprocessor.model.ExtractedDocument;
import com.techendear.app.core.fileprocessor.validator.FileMagicNumberValidator.ValidatedFilePayload;

public interface FileProcessor {

    boolean supports(FileFormatType format);

    ExtractedDocument process(ValidatedFilePayload payload);
}
