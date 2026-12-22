package com.bulkEmail.web.dto;

/**
 * Kafka payload. Intentionally tiny: the DB is the source of truth; consumers re-read state.
 *
 * @param attempt number of send attempts already started when enqueued - used as a fencing token.
 */
public record EmailSendEvent(String eventId, String jobId, String recipientId, int attempt) {
}
