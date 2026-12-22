package com.bulkEmail.common.exceptions;

import lombok.Getter;

/**
 * permanent=true means retrying will not help (invalid address, hard bounce, rejected content).
 */
@Getter
public class EmailSendException extends AppException {
    private final boolean permanent;
    private final String errorCode;

    public EmailSendException(String message, boolean permanent, String errorCode, Throwable cause) {
        super(null, null, message, cause);
        this.permanent = permanent;
        this.errorCode = errorCode;
    }
}
