package com.bulkEmail.config;

public final class KafkaTopics {
    public static final String EMAIL_SEND = "email-send-topic";
    public static final String EMAIL_RETRY = "email-retry-topic";
    public static final String EMAIL_DLT = "email-send-dlt";
    public static final String JOB_EVENTS = "email-job-events";

    private KafkaTopics() {
    }
}
