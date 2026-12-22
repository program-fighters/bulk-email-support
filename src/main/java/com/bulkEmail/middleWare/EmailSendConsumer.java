package com.bulkEmail.middleWare;

import com.bulkEmail.config.KafkaTopics;
import com.bulkEmail.web.dto.EmailSendEvent;
import com.bulkEmail.service.EmailDeliveryService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * Offsets are committed manually (ack-mode MANUAL_IMMEDIATE) only after the outcome is durably written to Mongo.
 * If the consumer crashes before ack, the message is redelivered and the attempt fence makes it a no-op or a
 * legitimate re-claim. Infrastructure exceptions (e.g. Mongo down) propagate to DefaultErrorHandler (bounded
 * backoff, then email-send-dlt); recovery scheduler re-enqueues from DB state anyway.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EmailSendConsumer {
    public static final String MDC_JOB = "jobId";
    public static final String MDC_RECIPIENT = "recipientId";
    public static final String MDC_ATTEMPT = "attempt";
    public static final String MDC_EVENT = "eventId";
    private final EmailDeliveryService delivery;
    private final ObjectMapper mapper;

    @KafkaListener(topics = {KafkaTopics.EMAIL_SEND, KafkaTopics.EMAIL_RETRY}, groupId = "${spring.kafka.consumer.group-id}",
            concurrency = "${app.kafka.consumer-concurrency:3}")
    public void onMessage(ConsumerRecord<String, String> record, Acknowledgment ack) throws Exception {
        log.debug("Kafka message received topic={} partition={} offset={} key={}",
                record.topic(), record.partition(), record.offset(), record.key());
        EmailSendEvent ev = mapper.readValue(record.value(), EmailSendEvent.class);
        MDC.put(MDC_JOB, ev.jobId());
        MDC.put(MDC_RECIPIENT, ev.recipientId());
        MDC.put(MDC_ATTEMPT, String.valueOf(ev.attempt()));
        MDC.put(MDC_EVENT, ev.eventId());
        long start = System.nanoTime();
        try {
            log.debug("Processing email send event topic={} offset={}", record.topic(), record.offset());
            delivery.process(ev);
            ack.acknowledge();
            log.debug("Email send event acknowledged offset={} in {} ms", record.offset(), (System.nanoTime() - start) / 1_000_000);
        } catch (Exception e) {
            log.debug("Email send event processing threw {} (not acked, will be retried by error handler): {}",
                    e.getClass().getSimpleName(), e.getMessage());
            throw e;
        } finally {
            MDC.remove(MDC_JOB);
            MDC.remove(MDC_RECIPIENT);
            MDC.remove(MDC_ATTEMPT);
            MDC.remove(MDC_EVENT);
        }
    }

    @KafkaListener(topics = KafkaTopics.EMAIL_DLT, groupId = "${spring.kafka.consumer.group-id}-dlt")
    public void onDeadLetter(ConsumerRecord<String, String> record, Acknowledgment ack) {
        // DB remains the source of truth: the recovery scheduler re-enqueues stale QUEUED/PROCESSING records.
        log.error("Dead-lettered email event key={} value={}", record.key(), record.value());
        ack.acknowledge();
        log.debug("Dead-letter record acknowledged partition={} offset={}", record.partition(), record.offset());
    }
}
