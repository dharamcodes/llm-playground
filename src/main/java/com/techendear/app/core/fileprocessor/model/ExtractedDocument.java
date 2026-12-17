package com.techendear.app.core.fileprocessor.model;

import com.techendear.app.core.fileprocessor.FileFormatType;

public record ExtractedDocument(
        String sanitizedFileName,
        FileFormatType format,
        long sizeBytes,
        int pageCount,
        String contentSha256,
        String normalizedText) {}
