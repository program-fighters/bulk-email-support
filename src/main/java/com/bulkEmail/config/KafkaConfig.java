package com.bulkEmail.config;

import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

@Slf4j
@Configuration
public class KafkaConfig {

    @Value("${app.kafka.partitions:6}")
    private int partitions;

    @Value("${app.kafka.replication-factor:1}")
    private short replicationFactor;

    @Bean
    public NewTopic emailSendTopic() {
        return TopicBuilder.name(KafkaTopics.EMAIL_SEND).partitions(partitions).replicas(replicationFactor).build();
    }

    @Bean
    public NewTopic emailRetryTopic() {
        return TopicBuilder.name(KafkaTopics.EMAIL_RETRY).partitions(partitions).replicas(replicationFactor).build();
    }

    @Bean
    public NewTopic emailDltTopic() {
        return TopicBuilder.name(KafkaTopics.EMAIL_DLT).partitions(partitions).replicas(replicationFactor).build();
    }

    @Bean
    public NewTopic jobEventsTopic() {
        return TopicBuilder.name(KafkaTopics.JOB_EVENTS).partitions(3).replicas(replicationFactor).build();
    }

    /**
     * Picked up automatically by Spring Boot's listener container factory.
     * Bounded, exponential in-consumer retries for infrastructure errors (e.g. Mongo down) followed by DLT.
     * Business-level retries (provider failure) are handled by the DB-driven RETRY_PENDING state, not here.
     */
    @Bean
    public DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> template) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(template,
                (ConsumerRecord<?, ?> r, Exception e) -> new TopicPartition(KafkaTopics.EMAIL_DLT, -1));
        ExponentialBackOff backOff = new ExponentialBackOff(1000L, 2.0);
        backOff.setMaxElapsedTime(30_000L);
        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, backOff);
        handler.addNotRetryableExceptions(IllegalArgumentException.class,
                org.springframework.messaging.converter.MessageConversionException.class);
        return handler;
    }
}

