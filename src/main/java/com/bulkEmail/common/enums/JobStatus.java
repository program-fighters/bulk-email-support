package com.bulkEmail.common.enums;

import java.util.EnumSet;
import java.util.Set;

public enum JobStatus {
    CREATED, QUEUED, PROCESSING, PAUSED, RESUMED, COMPLETED, COMPLETED_WITH_ERRORS, FAILED, CANCELLED;

    public static final Set<JobStatus> RUNNABLE = EnumSet.of(QUEUED, PROCESSING, RESUMED);
    public static final Set<JobStatus> TERMINAL = EnumSet.of(COMPLETED, COMPLETED_WITH_ERRORS, FAILED, CANCELLED);
}
