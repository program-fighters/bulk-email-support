package com.bulkEmail.service;

import com.bulkEmail.common.id.InstanceId;
import com.bulkEmail.common.enums.JobStatus;
import com.bulkEmail.common.enums.RecipientStatus;
import com.bulkEmail.web.dto.EmailSendEvent;
import com.bulkEmail.middleWare.RetryPolicy;
import com.bulkEmail.web.dto.EmailMessage;
import com.bulkEmail.common.exceptions.EmailSendException;
import com.bulkEmail.web.dto.SendResult;
import com.bulkEmail.middleWare.utility.emailProviders.impl.ThrottledEmailSender;
import com.bulkEmail.middleWare.PlaceholderEngine;
import com.bulkEmail.web.dto.TemplateDtos.RenderedPreview;
import com.bulkEmail.middleWare.TemplateRenderer;
import com.bulkEmail.db.models.DeliveryAttempt;
import com.bulkEmail.db.models.EmailJob;
import com.bulkEmail.db.models.EmailJobRecipient;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.ratelimiter.RequestNotPermitted;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Processes one email send event. Persisted state drives everything:
 * <ol>
 * <li>Job must be runnable (PAUSED -> leave QUEUED for resume; CANCELLED -> mark recipient CANCELLED).</li>
 * <li>Atomic claim: findAndModify status=QUEUED AND attempts=event.attempt -> PROCESSING, attempts+1,
 *     new executionId, lease. Only one consumer (on any instance) can win; stale/duplicate messages no-op.</li>
 * <li>Render from the frozen job snapshot, send through the throttled provider with idempotencyKey.</li>
 * <li>Fenced result write (executionId match) -> SENT / RETRY_PENDING(nextAttemptAt) / FAILED, then $inc counters.</li>
 * </ol>
 * Crash after the provider accepted but before SENT is persisted: lease expires, recovery moves it to
 * RETRY_PENDING and it may be re-sent (at-least-once). Same idempotencyKey/Message-ID is sent so providers or
 * downstream systems that dedupe can drop it; we do not claim exactly-once.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailDeliveryService {
    private static final Duration LEASE = Duration.ofMinutes(5);
    private final MongoTemplate mongo;
    private final JobCounterService counters;
    private final TemplateRenderer renderer;
    private final AttachmentService attachments;
    private final ThrottledEmailSender sender;
    private final RetryPolicy retryPolicy;
    private final AuditService audit;
    private final MeterRegistry metrics;

    public void process(EmailSendEvent ev) {
        log.debug("Delivery start event={} job={} recipient={} attempt={}", ev.eventId(), ev.jobId(), ev.recipientId(), ev.attempt());
        EmailJob job = mongo.findById(ev.jobId(), EmailJob.class);
        if (job == null) {
            log.warn("Dropping event {} for unknown job {}", ev.eventId(), ev.jobId());
            return;
        }
        log.debug("Loaded job={} status={} provider={}", job.getId(), job.getStatus(), sender.providerName());
        if (job.getStatus() == JobStatus.CANCELLED) {
            log.debug("Job {} is CANCELLED; cancelling recipient {} if still open", job.getId(), ev.recipientId());
            cancelIfOpen(ev.recipientId(), job.getId());
            return;
        }
        if (job.getStatus() == JobStatus.PAUSED || !JobStatus.RUNNABLE.contains(job.getStatus())) {
            // Leave record QUEUED; resume re-enqueues via outbox.
            log.debug("Job {} not runnable (status={}); leaving recipient {} untouched", job.getId(), job.getStatus(), ev.recipientId());
            return;
        }

        Instant now = Instant.now();
        String executionId = UUID.randomUUID().toString();
        EmailJobRecipient r = mongo.findAndModify(
                Query.query(Criteria.where("_id").is(ev.recipientId()).and("jobId").is(ev.jobId())
                        .and("status").is(RecipientStatus.QUEUED).and("attempts").is(ev.attempt())),
                new Update().set("status", RecipientStatus.PROCESSING).inc("attempts", 1)
                        .set("executionId", executionId).set("lockedBy", InstanceId.VALUE)
                        .set("leaseUntil", now.plus(LEASE)).set("updatedAt", now),
                FindAndModifyOptions.options().returnNew(true), EmailJobRecipient.class);
        if (r == null) {
            log.debug("QUEUED claim missed for recipient={} attempt={}; trying PENDING/RETRY_PENDING claim", ev.recipientId(), ev.attempt());
            // Already processed, superseded, or not yet marked QUEUED. Try PENDING/RETRY_PENDING (ack race with dispatcher).
            r = mongo.findAndModify(
                    Query.query(Criteria.where("_id").is(ev.recipientId()).and("jobId").is(ev.jobId())
                            .and("status").in(RecipientStatus.PENDING, RecipientStatus.RETRY_PENDING).and("attempts").is(ev.attempt())
                            .and("outboxPending").is(true)),
                    new Update().set("status", RecipientStatus.PROCESSING).inc("attempts", 1).set("outboxPending", false)
                            .set("executionId", executionId).set("lockedBy", InstanceId.VALUE)
                            .set("leaseUntil", now.plus(LEASE)).set("updatedAt", now),
                    FindAndModifyOptions.options().returnNew(false), EmailJobRecipient.class);
            if (r == null) {
                log.debug("Duplicate or stale event {} for recipient={} attempt={}; skipping", ev.eventId(), ev.recipientId(), ev.attempt());
                metrics.counter("email.duplicate_or_stale_event").increment();
                return;
            }
            log.debug("Claimed recipient={} from status={} executionId={}", r.getId(), r.getStatus(), executionId);
            counters.transition(job.getId(), r.getStatus(), RecipientStatus.PROCESSING, 1);
            r.setAttempts(r.getAttempts() + 1);
            r.setExecutionId(executionId);
        } else {
            log.debug("Claimed recipient={} from status=QUEUED executionId={} attempts={}", r.getId(), executionId, r.getAttempts());
            counters.transition(job.getId(), RecipientStatus.QUEUED, RecipientStatus.PROCESSING, 1);
        }
        counters.markProcessingStarted(job.getId());

        long start = System.nanoTime();
        try {
            log.debug("Rendering template {} v{} for recipient={} to={}", job.getTemplateSnapshot().templateCode(),
                    job.getTemplateSnapshot().templateVersion(), r.getId(), r.getEmail());
            RenderedPreview content = renderer.render(job.getTemplateSnapshot(), r.getAttributes() == null ? Map.of() : r.getAttributes());
            var files = attachments.loadForSending(job.getTemplateSnapshot().attachments());
            EmailMessage msg = new EmailMessage(r.getEmail(), r.getName(), content.subject(), content.html(), content.text(),
                    files, r.getIdempotencyKey());
            log.debug("Sending email via {} to={} subject='{}' attachments={} idempotencyKey={}", sender.providerName(),
                    r.getEmail(), content.subject(), files.size(), r.getIdempotencyKey());
            SendResult res = sender.send(msg);
            log.debug("Provider accepted email to={} providerMessageId={} in {} ms", r.getEmail(), res.providerMessageId(), elapsed(start));
            onSent(job, r, res, elapsed(start));
        } catch (PlaceholderEngine.UnresolvedPlaceholderException e) {
            log.debug("Render failed for recipient={}: {}", r.getId(), e.getMessage());
            onFailure(job, r, true, "UNRESOLVED_PLACEHOLDER", e.getMessage(), elapsed(start));
        } catch (EmailSendException e) {
            log.debug("Provider send failed for recipient={} code={} permanent={}: {}", r.getId(), e.getErrorCode(), e.isPermanent(), e.getMessage());
            onFailure(job, r, e.isPermanent(), e.getErrorCode(), e.getMessage(), elapsed(start));
        } catch (RequestNotPermitted | BulkheadFullException | CallNotPermittedException e) {
            log.debug("Send throttled for recipient={}: {}", r.getId(), e.getClass().getSimpleName());
            onFailure(job, r, false, "THROTTLED", e.getClass().getSimpleName(), elapsed(start));
        } catch (RuntimeException e) {
            log.debug("Unexpected error sending to recipient={}", r.getId(), e);
            onFailure(job, r, false, "UNEXPECTED", e.getMessage(), elapsed(start));
        }
    }

    private long elapsed(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }

    private void onSent(EmailJob job, EmailJobRecipient r, SendResult res, long ms) {
        Instant now = Instant.now();
        var upd = mongo.updateFirst(fenced(r),
                new Update().set("status", RecipientStatus.SENT).set("sentAt", now).set("providerMessageId", res.providerMessageId())
                        .unset("leaseUntil").unset("lockedBy").unset("lastError").unset("errorCode").set("updatedAt", now),
                EmailJobRecipient.class);
        recordAttempt(job, r, "SENT", null, null, res.providerMessageId(), ms);
        if (upd.getModifiedCount() > 0) {
            counters.transition(job.getId(), RecipientStatus.PROCESSING, RecipientStatus.SENT, 1);
            metrics.counter("email.sent").increment();
            log.debug("Recipient={} marked SENT (job={}, attempt={}, {} ms)", r.getId(), job.getId(), r.getAttempts(), ms);
        } else {
            log.debug("SENT write fenced out for recipient={} executionId={} (superseded by recovery)", r.getId(), r.getExecutionId());
        }
    }

    private void onFailure(EmailJob job, EmailJobRecipient r, boolean permanent, String code, String error, long ms) {
        Instant now = Instant.now();
        int used = r.getAttempts() - r.getAttemptBase();
        boolean retry = !permanent && retryPolicy.canRetry(used);
        RecipientStatus to = retry ? RecipientStatus.RETRY_PENDING : RecipientStatus.FAILED;
        Update u = new Update().set("status", to).set("lastError", truncate(error)).set("errorCode", code)
                .set("permanentFailure", permanent).unset("leaseUntil").unset("lockedBy").set("updatedAt", now);
        if (retry) u.set("nextAttemptAt", now.plus(retryPolicy.delayFor(used))).set("outboxPending", false);
        log.debug("Failure handling recipient={} code={} permanent={} attemptsUsed={} -> {}{}", r.getId(), code, permanent, used, to,
                retry ? " (next attempt in " + retryPolicy.delayFor(used) + ")" : "");
        var upd = mongo.updateFirst(fenced(r), u, EmailJobRecipient.class);
        recordAttempt(job, r, retry ? "RETRY_SCHEDULED" : "FAILED", code, error, null, ms);
        if (upd.getModifiedCount() > 0) {
            counters.transition(job.getId(), RecipientStatus.PROCESSING, to, 1);
            metrics.counter(retry ? "email.retry_scheduled" : "email.failed", "code", String.valueOf(code)).increment();
            if (!retry) {
                audit.logAs("SYSTEM", "EMAIL_FAILED", "JOB_RECIPIENT", r.getId(),
                        Map.of("jobId", job.getId(), "errorCode", String.valueOf(code), "attempts", r.getAttempts()));
            }
        }
        log.info("Send failed job={} recipient={} attempt={} code={} retry={}", job.getId(), r.getId(), r.getAttempts(), code, retry);
    }

    private Query fenced(EmailJobRecipient r) {
        return Query.query(Criteria.where("_id").is(r.getId()).and("status").is(RecipientStatus.PROCESSING)
                .and("executionId").is(r.getExecutionId()));
    }

    private void recordAttempt(EmailJob job, EmailJobRecipient r, String outcome, String code, String error, String msgId, long ms) {
        mongo.insert(DeliveryAttempt.builder().jobId(job.getId()).jobRecipientId(r.getId()).attempt(r.getAttempts())
                .executionId(r.getExecutionId()).instanceId(InstanceId.VALUE).provider(sender.providerName())
                .outcome(outcome).errorCode(code).error(truncate(error)).providerMessageId(msgId).durationMs(ms)
                .attemptedAt(Instant.now()).build());
    }

    private void cancelIfOpen(String recipientId, String jobId) {
        for (RecipientStatus from : new RecipientStatus[]{RecipientStatus.QUEUED, RecipientStatus.PENDING, RecipientStatus.RETRY_PENDING}) {
            var res = mongo.updateFirst(Query.query(Criteria.where("_id").is(recipientId).and("status").is(from)),
                    new Update().set("status", RecipientStatus.CANCELLED).set("updatedAt", Instant.now()), EmailJobRecipient.class);
            if (res.getModifiedCount() > 0) {
                log.debug("Recipient={} cancelled from status={} (job={})", recipientId, from, jobId);
                counters.transition(jobId, from, RecipientStatus.CANCELLED, 1);
                return;
            }
        }
        log.debug("Recipient={} already terminal/processing; nothing to cancel", recipientId);
    }

    private static String truncate(String s) {
        return s == null ? null : (s.length() > 500 ? s.substring(0, 500) : s);
    }
}
