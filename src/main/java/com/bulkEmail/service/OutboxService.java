package com.bulkEmail.service;

import com.bulkEmail.common.enums.OutboxStatus;
import com.bulkEmail.config.KafkaTopics;
import com.bulkEmail.db.models.OutboxEvent;
import com.bulkEmail.web.dto.EmailSendEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.types.ObjectId;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Writes outbox events. Callers invoke these inside the same Mongo transaction as their state change. */
@Slf4j
@Service
@RequiredArgsConstructor
public class OutboxService {
    private final MongoTemplate mongo;
    private final ObjectMapper mapper;

    public record SendRef(String recipientId, int attempt) {
    }

    public OutboxEvent sendEvent(String topic, String jobId, String recipientId, int attempt) {
        String id = new ObjectId().toHexString();
        return OutboxEvent.builder()
                .id(id).topic(topic).messageKey(recipientId).jobId(jobId).recipientId(recipientId).attempt(attempt)
                .payload(json(new EmailSendEvent(id, jobId, recipientId, attempt)))
                .status(OutboxStatus.PENDING).nextAttemptAt(Instant.now()).createdAt(Instant.now())
                .build();
    }

    public void enqueueSends(String topic, String jobId, List<SendRef> refs) {
        if (refs.isEmpty()) return;
        log.debug("Enqueuing {} send events topic={} job={}", refs.size(), topic, jobId);
        mongo.insert(refs.stream().map(r -> sendEvent(topic, jobId, r.recipientId(), r.attempt())).toList(), OutboxEvent.class);
    }

    public void enqueueJobEvent(String jobId, String event, Map<String, Object> data) {
        log.debug("Enqueuing job event job={} event={}", jobId, event);
        Map<String, Object> payload = new java.util.HashMap<>(data);
        payload.put("jobId", jobId);
        payload.put("event", event);
        payload.put("timestamp", Instant.now().toString());
        mongo.insert(OutboxEvent.builder()
                .id(new ObjectId().toHexString()).topic(KafkaTopics.JOB_EVENTS).messageKey(jobId).jobId(jobId)
                .payload(json(payload)).status(OutboxStatus.PENDING).nextAttemptAt(Instant.now()).createdAt(Instant.now())
                .build());
    }

    private String json(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
