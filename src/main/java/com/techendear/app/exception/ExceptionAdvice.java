package com.techendear.app.exception;

import com.techendear.app.common.util.LogSanitizerUtils;
import com.techendear.app.exception.config.MessageConfig;
import com.techendear.app.exception.constant.ErrorType;
import com.techendear.app.exception.model.AppErrorModel;
import com.techendear.app.exception.model.ServerErrorModel;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

@Slf4j
@RestControllerAdvice
@RequiredArgsConstructor
public class ExceptionAdvice {

    private final MessageConfig messageConfig;

    @ExceptionHandler(AppException.class)
    public ResponseEntity<AppErrorModel> handleAppException(AppException ex) {
        return buildAppError(ex.getErrorType());
    }

    @ExceptionHandler(ServerException.class)
    public ResponseEntity<ServerErrorModel> handleServerException(
            ServerException ex, HttpServletRequest request) {
        ErrorType errorType = ex.getErrorType();
        log.error(
                "Server exception code={} uri={}",
                errorType.getCode(),
                LogSanitizerUtils.sanitizeForLog(request.getRequestURI()),
                ex);
        return buildServerError(errorType, request);
    }

    @ExceptionHandler({
        MethodArgumentNotValidException.class,
        ConstraintViolationException.class,
        HandlerMethodValidationException.class,
        MissingServletRequestParameterException.class
    })
    public ResponseEntity<AppErrorModel> handleValidationException(Exception ex) {
        log.warn("Validation failure: {}", LogSanitizerUtils.sanitizeForLog(ex.getMessage()));
        return buildAppError(ErrorType.VALIDATION_ERROR);
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<AppErrorModel> handleMissingHeader(MissingRequestHeaderException ex) {
        if ("X-User-Id".equalsIgnoreCase(ex.getHeaderName())) {
            return buildAppError(ErrorType.MISSING_USER_HEADER);
        }
        return buildAppError(ErrorType.VALIDATION_ERROR);
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<AppErrorModel> handleMissingPart(MissingServletRequestPartException ex) {
        log.warn(
                "Missing multipart part: {}",
                LogSanitizerUtils.sanitizeForLog(ex.getRequestPartName()));
        return buildAppError(ErrorType.MISSING_FILE_PART);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<AppErrorModel> handleMaxUploadSize(MaxUploadSizeExceededException ex) {
        log.warn(
                "Upload exceeded max limit: {}", LogSanitizerUtils.sanitizeForLog(ex.getMessage()));
        return buildAppError(ErrorType.FILE_TOO_LARGE);
    }

    @ExceptionHandler({HttpMediaTypeNotSupportedException.class, MultipartException.class})
    public ResponseEntity<AppErrorModel> handleUnsupportedMediaType(Exception ex) {
        log.warn("Unsupported media type: {}", LogSanitizerUtils.sanitizeForLog(ex.getMessage()));
        return buildAppError(ErrorType.UNSUPPORTED_MEDIA_TYPE);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<AppErrorModel> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException ex) {
        log.warn("Method not supported: {}", LogSanitizerUtils.sanitizeForLog(ex.getMethod()));
        return buildAppError(ErrorType.METHOD_NOT_SUPPORTED);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<AppErrorModel> handleMessageNotReadable(
            HttpMessageNotReadableException ex) {
        log.warn("Malformed payload: {}", LogSanitizerUtils.sanitizeForLog(ex.getMessage()));
        return buildAppError(ErrorType.MALFORMED_REQUEST);
    }

    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<AppErrorModel> handleDuplicateKey(DuplicateKeyException ex) {
        log.warn("Duplicate key conflict: {}", LogSanitizerUtils.sanitizeForLog(ex.getMessage()));
        return buildAppError(ErrorType.CONFLICT_ERROR);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ServerErrorModel> handleUnexpectedException(
            Exception ex, HttpServletRequest request) {
        log.error(
                "Unhandled exception uri={}",
                LogSanitizerUtils.sanitizeForLog(request.getRequestURI()),
                ex);
        return buildServerError(ErrorType.INTERNAL_SERVER_ERROR, request);
    }

    private ResponseEntity<AppErrorModel> buildAppError(ErrorType errorType) {
        AppErrorModel body =
                new AppErrorModel(
                        errorType.getCode(), messageConfig.getMessage(errorType), Instant.now());
        return ResponseEntity.status(errorType.getHttpStatus()).body(body);
    }

    private ResponseEntity<ServerErrorModel> buildServerError(
            ErrorType errorType, HttpServletRequest request) {
        ServerErrorModel body =
                new ServerErrorModel(
                        errorType.getCode(),
                        messageConfig.getMessage(errorType),
                        Instant.now(),
                        request.getRequestURI());
        return ResponseEntity.status(errorType.getHttpStatus()).body(body);
    }
}
