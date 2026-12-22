package com.bulkEmail.db.models;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document("email_delivery_attempts")
@CompoundIndex(name = "job_recipient", def = "{'jobId': 1, 'jobRecipientId': 1, 'attempt': 1}")
public class DeliveryAttempt {
    @Id
    private String id;
    private String jobId;
    private String jobRecipientId;
    private int attempt;
    private String executionId;
    private String instanceId;
    private String provider;
    private String outcome;
    private String errorCode;
    private String error;
    private String providerMessageId;
    private long durationMs;
    @Indexed(expireAfter = "180d")
    private Instant attemptedAt;
}
