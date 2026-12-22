package com.bulkEmail.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;
import java.util.Set;

@ConfigurationProperties(prefix = "app")
public record AppProperties(Jwt jwt, Email email, Outbox outbox, Recovery recovery, Retry retry,
                            Attachments attachments, Imports imports, Bootstrap bootstrap, RateLimit rateLimit,
                            String frontendBaseUrl) {

    public record Jwt(String secret, Duration accessTokenTtl, Duration refreshTokenTtl, String issuer) {
    }

    public record Email(String provider, String fromAddress, String fromName, int ratePerSecond,
                        int maxConcurrentSends, Duration sendTimeout) {
    }

    public record Outbox(int batchSize, long pollIntervalMs, int maxPublishAttempts) {
    }

    public record Recovery(long intervalMs, Duration staleProcessingAfter, Duration staleQueuedAfter,
                           Duration lockLease) {
    }

    public record Retry(int maxAttempts, List<Duration> backoff) {
        public Duration delayFor(int attempt) {
            if (backoff == null || backoff.isEmpty()) {
                return Duration.ofMinutes(1);
            }
            return backoff.get(Math.min(Math.max(attempt - 1, 0), backoff.size() - 1));
        }
    }

    public record Attachments(long maxSizeBytes, long maxTotalSizeBytes, Set<String> allowedExtensions) {
    }

    public record Imports(int chunkSize, long maxFileSizeBytes, int maxRows) {
    }

    public record Bootstrap(String adminEmail, String adminPassword) {
    }

    public record RateLimit(int loginPerMinute, int apiPerMinute) {
    }
}
