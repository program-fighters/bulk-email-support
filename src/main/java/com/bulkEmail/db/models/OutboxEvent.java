package com.bulkEmail.db.models;

import com.bulkEmail.common.enums.OutboxStatus;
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

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document("email_outbox")
@CompoundIndexes({
        @CompoundIndex(name = "dispatch", def = "{'status': 1, 'nextAttemptAt': 1, 'lockedUntil': 1}")
})
public class OutboxEvent {
    @Id
    private String id;
    private String topic;
    private String messageKey;
    private String payload;
    private String jobId;
    /** Set for email send events so the dispatcher can move the recipient to QUEUED after broker ack. */
    private String recipientId;
    private Integer attempt;
    private OutboxStatus status;
    private int publishAttempts;
    private String lastError;
    private Instant nextAttemptAt;
    private String lockedBy;
    private Instant lockedUntil;
    private Instant createdAt;
    /** Published events are kept 7 days for diagnostics. */
    @Indexed(expireAfter = "7d")
    private Instant publishedAt;
}
