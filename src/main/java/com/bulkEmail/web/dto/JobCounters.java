package com.bulkEmail.web.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class JobCounters {
    private long total;
    private long pending;
    private long queued;
    private long processing;
    private long sent;
    private long failed;
    private long retryPending;
    private long cancelled;
}
