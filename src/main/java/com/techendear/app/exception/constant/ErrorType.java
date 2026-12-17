package com.techendear.app.exception.constant;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum ErrorType {
    VALIDATION_ERROR("E0001", HttpStatus.BAD_REQUEST),
    RESUME_JOB_NOT_FOUND("E0004", HttpStatus.NOT_FOUND),
    ACCESS_DENIED("E0005", HttpStatus.FORBIDDEN),
    CONFLICT_ERROR("E0006", HttpStatus.CONFLICT),
    INTERNAL_SERVER_ERROR("E0007", HttpStatus.INTERNAL_SERVER_ERROR),
    METHOD_NOT_SUPPORTED("E0016", HttpStatus.METHOD_NOT_ALLOWED),
    MALFORMED_REQUEST("E0037", HttpStatus.BAD_REQUEST),
    UNSUPPORTED_MEDIA_TYPE("E0038", HttpStatus.UNSUPPORTED_MEDIA_TYPE),
    MISSING_FILE_PART("E0039", HttpStatus.BAD_REQUEST),
    MISSING_USER_HEADER("E0040", HttpStatus.BAD_REQUEST),
    EMPTY_FILE("E0041", HttpStatus.BAD_REQUEST),
    FILE_TOO_LARGE("E0042", HttpStatus.CONTENT_TOO_LARGE),
    INVALID_FILE_SIGNATURE("E0043", HttpStatus.UNSUPPORTED_MEDIA_TYPE),
    UNPROCESSABLE_DOCUMENT("E0044", HttpStatus.UNPROCESSABLE_CONTENT),
    AI_PROVIDER_ERROR("E0050", HttpStatus.BAD_GATEWAY),
    MCP_COORDINATOR_ERROR("E0051", HttpStatus.BAD_GATEWAY),
    RAG_STORE_ERROR("E0052", HttpStatus.BAD_GATEWAY),
    ANNOTATION_NOT_FOUND("E0053", HttpStatus.NOT_FOUND);

    private final String code;
    private final HttpStatus httpStatus;
}
