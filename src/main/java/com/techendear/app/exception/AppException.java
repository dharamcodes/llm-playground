package com.techendear.app.exception;

import com.techendear.app.exception.constant.ErrorType;
import lombok.Getter;

@Getter
public class AppException extends RuntimeException {

    private final ErrorType errorType;

    public AppException(ErrorType errorType) {
        super(errorType.getCode());
        this.errorType = errorType;
    }

    public AppException(ErrorType errorType, String detail) {
        super(errorType.getCode() + ": " + detail);
        this.errorType = errorType;
    }

    public AppException(ErrorType errorType, Throwable cause) {
        super(errorType.getCode(), cause);
        this.errorType = errorType;
    }
}
