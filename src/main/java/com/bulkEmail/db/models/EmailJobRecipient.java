package com.bulkEmail.db.models;

import com.bulkEmail.common.enums.RecipientStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.Map;

/**
 * Per-recipient execution record (source of truth). attempts doubles as the execution fence: a Kafka message
 * carries the attempt number it was published for and can only claim the record if it still matches.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document("email_job_recipients")
@CompoundIndexes({
        @CompoundIndex(name = "job_email_uq", def = "{'jobId': 1, 'email': 1}", unique = true),
        @CompoundIndex(name = "job_status", def = "{'jobId': 1, 'status': 1}"),
        @CompoundIndex(name = "retry_due", def = "{'status': 1, 'outboxPending': 1, 'nextAttemptAt': 1}"),
        @CompoundIndex(name = "lease", def = "{'status': 1, 'leaseUntil': 1}"),
        @CompoundIndex(name = "queued_at", def = "{'status': 1, 'queuedAt': 1}")
})
public class EmailJobRecipient {
    @Id
    private String id;
    private String jobId;
    private String email;
    private String name;
    private Map<String, String> attributes;
    private String sourceGroupId;
    private RecipientStatus status;
    private int attempts;
    /** attempts value at the last manual "retry failed" - retry budget is attempts - attemptBase. */
    private int attemptBase;
    private boolean permanentFailure;
    private boolean outboxPending;
    private String executionId;
    private String lockedBy;
    private Instant leaseUntil;
    private Instant nextAttemptAt;
    private Instant queuedAt;
    private String lastError;
    private String errorCode;
    private String providerMessageId;
    private String idempotencyKey;
    private Instant sentAt;
    private Instant createdAt;
    private Instant updatedAt;
}

