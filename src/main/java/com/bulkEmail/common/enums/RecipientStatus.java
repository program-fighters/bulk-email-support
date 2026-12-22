package com.bulkEmail.common.enums;

import java.util.EnumSet;
import java.util.Set;

/** PENDING -> QUEUED -> PROCESSING -> SENT; PROCESSING -> RETRY_PENDING -> QUEUED ...; RETRY_PENDING -> FAILED. */
public enum RecipientStatus {
    PENDING, QUEUED, PROCESSING, SENT, RETRY_PENDING, FAILED, CANCELLED;

    public static final Set<RecipientStatus> TERMINAL = EnumSet.of(SENT, FAILED, CANCELLED);

    /** Field name in JobCounters that tracks this status. */
    public String counterField() {
        return "counters." + switch (this) {
            case PENDING -> "pending";
            case QUEUED -> "queued";
            case PROCESSING -> "processing";
            case SENT -> "sent";
            case RETRY_PENDING -> "retryPending";
            case FAILED -> "failed";
            case CANCELLED -> "cancelled";
        };
    }
}
