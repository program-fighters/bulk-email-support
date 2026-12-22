package com.bulkEmail.middleWare;

import com.bulkEmail.config.AppProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/** Configurable exponential backoff (default 30s, 2m, 5m, 15m, 30m). */
@Slf4j
@Component
public class RetryPolicy {
    private final int maxAttempts;
    private final List<Duration> backoff;

    public RetryPolicy(AppProperties props) {
        this.maxAttempts = props.retry().maxAttempts();
        this.backoff = props.retry().backoff();
        log.debug("RetryPolicy configured maxAttempts={} backoff={}", maxAttempts, backoff);
    }

    /** @param attemptsUsed attempts consumed in the current budget (attempts - attemptBase) */
    public boolean canRetry(int attemptsUsed) {
        boolean can = attemptsUsed < maxAttempts;
        log.debug("Retry check attemptsUsed={} maxAttempts={} -> canRetry={}", attemptsUsed, maxAttempts, can);
        return can;
    }

    public Duration delayFor(int attemptsUsed) {
        if (backoff == null || backoff.isEmpty()) return Duration.ofSeconds(30);
        int idx = Math.max(0, Math.min(attemptsUsed - 1, backoff.size() - 1));
        log.trace("Retry delay for attemptsUsed={} -> {}", attemptsUsed, backoff.get(idx));
        return backoff.get(idx);
    }

    public int maxAttempts() {
        return maxAttempts;
    }
}
