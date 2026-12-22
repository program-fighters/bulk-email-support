package com.bulkEmail.middleWare.utility.emailProviders.impl;

import com.bulkEmail.common.exceptions.EmailSendException;
import com.bulkEmail.config.AppProperties;
import com.bulkEmail.middleWare.utility.emailProviders.EmailProvider;
import com.bulkEmail.web.dto.EmailMessage;
import com.bulkEmail.web.dto.SendResult;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import io.github.resilience4j.ratelimiter.RequestNotPermitted;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Wraps the active provider with: rate limiter (sends/second per instance), bulkhead (max concurrent sends),
 * and circuit breaker (stops hammering a provider that is down; failures become transient retries).
 */
@Slf4j
@Component
public class ThrottledEmailSender {
    private final EmailProvider provider;
    private final RateLimiter rateLimiter;
    private final Bulkhead bulkhead;
    private final CircuitBreaker circuitBreaker;
    private final Timer timer;

    public ThrottledEmailSender(EmailProvider provider, AppProperties props, MeterRegistry registry) {
        this.provider = provider;
        var cfg = props.email();
        this.rateLimiter = RateLimiter.of("email-provider", RateLimiterConfig.custom()
                .limitForPeriod(cfg.ratePerSecond()).limitRefreshPeriod(Duration.ofSeconds(1))
                .timeoutDuration(Duration.ofSeconds(30)).build());
        this.bulkhead = Bulkhead.of("email-provider", BulkheadConfig.custom()
                .maxConcurrentCalls(cfg.maxConcurrentSends()).maxWaitDuration(Duration.ofSeconds(30)).build());
        this.circuitBreaker = CircuitBreaker.of("email-provider", CircuitBreakerConfig.custom()
                .failureRateThreshold(50).slidingWindowSize(50).minimumNumberOfCalls(20)
                .waitDurationInOpenState(Duration.ofSeconds(60))
                .ignoreException(e -> e instanceof EmailSendException ese && ese.isPermanent())
                .build());
        this.timer = registry.timer("email.provider.send", "provider", provider.name());
        this.circuitBreaker.getEventPublisher().onStateTransition(e ->
                log.warn("Email provider circuit breaker transition: {}", e.getStateTransition()));
        log.debug("ThrottledEmailSender initialised provider={} ratePerSecond={} maxConcurrentSends={}",
                provider.name(), cfg.ratePerSecond(), cfg.maxConcurrentSends());
    }

    public String providerName() {
        return provider.name();
    }

    public SendResult send(EmailMessage message) {
        log.debug("Throttled send provider={} to={} rateLimiterAvailable={} bulkheadAvailable={} circuit={}",
                provider.name(), message.to(), rateLimiter.getMetrics().getAvailablePermissions(),
                bulkhead.getMetrics().getAvailableConcurrentCalls(), circuitBreaker.getState());
        try {
            SendResult res = timer.record(() -> Bulkhead.decorateSupplier(bulkhead,
                    CircuitBreaker.decorateSupplier(circuitBreaker,
                            RateLimiter.decorateSupplier(rateLimiter, () -> provider.send(message)))).get());
            log.debug("Throttled send completed provider={} to={} messageId={}", provider.name(), message.to(),
                    res == null ? null : res.providerMessageId());
            return res;
        } catch (CallNotPermittedException e) {
            log.debug("Circuit breaker OPEN for provider={}; rejecting send to={}", provider.name(), message.to());
            throw new EmailSendException("Provider circuit open", false, "CIRCUIT_OPEN", e);
        } catch (RequestNotPermitted e) {
            log.debug("Rate limiter wait exceeded for provider={} to={}", provider.name(), message.to());
            throw new EmailSendException("Rate limit wait exceeded", false, "RATE_LIMITED", e);
        } catch (io.github.resilience4j.bulkhead.BulkheadFullException e) {
            log.debug("Bulkhead full for provider={} to={}", provider.name(), message.to());
            throw new EmailSendException("Too many concurrent sends", false, "BULKHEAD_FULL", e);
        }
    }
}
