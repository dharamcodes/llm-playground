package com.techendear.app.exception;

import com.techendear.app.exception.constant.ErrorType;
import lombok.Getter;

@Getter
public class ServerException extends RuntimeException {

    private final ErrorType errorType;

    public ServerException(ErrorType errorType) {
        super(errorType.getCode());
        this.errorType = errorType;
    }

    public ServerException(ErrorType errorType, Throwable cause) {
        super(errorType.getCode(), cause);
        this.errorType = errorType;
    }
}
