package com.bulkEmail.common.exceptions;

import lombok.Getter;
import org.springframework.http.HttpStatus;

public class AppException extends RuntimeException {
    private final HttpStatus status;
    @Getter
    private final String code;

    public AppException(String message) {
        this(message, null);
    }

    public AppException(String message, Throwable cause) {
        this(null, null, message, cause);
    }

    public AppException(HttpStatus status, String code, String message) {
        this(status, code, message, null);
    }

    public AppException(HttpStatus status, String code, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.code = code;
    }

    public int getStatus() {
        return status != null ? status.value() : 0;
    }

}
