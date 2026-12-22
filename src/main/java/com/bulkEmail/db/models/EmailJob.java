package com.bulkEmail.db.models;

import com.bulkEmail.common.enums.ExecutionMode;
import com.bulkEmail.common.enums.JobStatus;
import com.bulkEmail.web.dto.TemplateSnapshot;
import com.bulkEmail.web.dto.JobCounters;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Recipients are NOT embedded; they live in email_job_recipients. Counters are maintained with atomic $inc. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document("email_jobs")
@CompoundIndexes({
        @CompoundIndex(name = "owner_created", def = "{'ownerId': 1, 'createdAt': -1}"),
        @CompoundIndex(name = "status_updated", def = "{'status': 1, 'lastProcessedAt': 1}")
})
public class EmailJob {
    @Id
    private String id;
    private String jobName;
    private String description;
    @Indexed
    private String ownerId;
    private String templateId;
    private int templateVersion;
    private TemplateSnapshot templateSnapshot;
    private List<String> groupIds;
    private Map<String, String> executionData;
    private ExecutionMode executionMode;
    private Instant scheduledAt;
    private JobStatus status;
    private JobCounters counters;
    /** Unique recipients across groups computed at creation. */
    private long expectedRecipients;
    /** True once all recipient execution records + outbox events exist. */
    private boolean materialized;
    private String materializeCursor;
    private String materializeLockedBy;
    private Instant materializeLockedUntil;
    private String failureReason;
    private Instant createdAt;
    private Instant updatedAt;
    private Instant startedAt;
    private Instant completedAt;
    private Instant lastProcessedAt;
}
