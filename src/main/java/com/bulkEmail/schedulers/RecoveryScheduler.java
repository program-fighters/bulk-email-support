package com.bulkEmail.schedulers;

import com.bulkEmail.common.enums.ExecutionMode;
import com.bulkEmail.common.enums.JobStatus;
import com.bulkEmail.common.enums.RecipientStatus;
import com.bulkEmail.middleWare.RetryPolicy;
import com.bulkEmail.config.AppProperties;
import com.bulkEmail.config.KafkaTopics;
import com.bulkEmail.db.models.EmailJob;
import com.bulkEmail.db.models.EmailJobRecipient;
import com.bulkEmail.middleWare.DistributedLock;
import com.bulkEmail.common.id.InstanceId;
import com.bulkEmail.middleWare.OutboxDispatcher;
import com.bulkEmail.db.models.OutboxEvent;
import com.bulkEmail.service.OutboxService;
import com.bulkEmail.service.OutboxService.SendRef;
import com.bulkEmail.common.enums.OutboxStatus;
import com.bulkEmail.service.JobCounterService;
import com.bulkEmail.service.JobService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Self-healing loop (one instance at a time via DistributedLock lease). Every pass is idempotent:
 * <ul>
 * <li>Stuck outbox leases released (crashed dispatcher).</li>
 * <li>Unmaterialized jobs (crash mid-expansion) resumed from cursor; due SCHEDULED jobs started.</li>
 * <li>Stale PROCESSING (lease expired; crashed consumer) -> RETRY_PENDING (or FAILED if budget exhausted).</li>
 * <li>Due RETRY_PENDING -> outbox (email-retry-topic); exhausted -> FAILED.</li>
 * <li>Stale QUEUED (message lost / consumer down for long) -> re-published with same fence.</li>
 * <li>Counters reconciled for active jobs; jobs stuck in PROCESSING completed.</li>
 * </ul>
 */
@Slf4j
@Component
public class RecoveryScheduler {
    private static final String LOCK = "recovery-scheduler";
    private static final int BATCH = 500;
    private final MongoTemplate mongo;
    private final TransactionTemplate tx;
    private final DistributedLock lock;
    private final OutboxService outbox;
    private final OutboxDispatcher dispatcher;
    private final JobCounterService counters;
    private final JobService jobService;
    private final RetryPolicy retryPolicy;
    private final AppProperties props;

    public RecoveryScheduler(MongoTemplate mongo, TransactionTemplate tx, DistributedLock lock, OutboxService outbox,
                             @Lazy OutboxDispatcher dispatcher, JobCounterService counters, @Lazy JobService jobService,
                             RetryPolicy retryPolicy, AppProperties props) {
        this.mongo = mongo;
        this.tx = tx;
        this.lock = lock;
        this.outbox = outbox;
        this.dispatcher = dispatcher;
        this.counters = counters;
        this.jobService = jobService;
        this.retryPolicy = retryPolicy;
        this.props = props;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        log.info("Instance {} started; running startup recovery", InstanceId.VALUE);
        try {
            run();
        } catch (Exception e) {
            log.warn("Startup recovery failed (will retry on schedule): {}", e.getMessage());
        }
    }

    public void run() {
        if (!lock.tryAcquire(LOCK, InstanceId.VALUE, props.recovery().lockLease())) return;
        try {
            releaseStuckOutboxLeases();
            resumeMaterialization();
            startDueScheduledJobs();
            recoverStaleProcessing();
            enqueueDueRetries();
            requeueStaleQueued();
            reconcileActiveJobs();
            dispatcher.kick();
        } catch (Exception e) {
            log.error("Recovery pass failed", e);
        } finally {
            lock.release(LOCK, InstanceId.VALUE);
        }
    }

    void releaseStuckOutboxLeases() {
        var res = mongo.updateMulti(Query.query(Criteria.where("status").is(OutboxStatus.PENDING).and("lockedUntil").lt(Instant.now())),
                new Update().unset("lockedBy").unset("lockedUntil"), OutboxEvent.class);
        if (res.getModifiedCount() > 0) log.warn("Released {} abandoned outbox leases", res.getModifiedCount());
    }

    void resumeMaterialization() {
        Query q = Query.query(Criteria.where("materialized").is(false)
                .and("status").in(JobStatus.CREATED, JobStatus.QUEUED, JobStatus.PROCESSING, JobStatus.RESUMED)
                .and("executionMode").is(ExecutionMode.IMMEDIATE)
                .orOperator(Criteria.where("materializeLockedUntil").is(null), Criteria.where("materializeLockedUntil").lt(Instant.now())));
        q.fields().include("_id");
        for (EmailJob j : mongo.find(q.limit(20), EmailJob.class)) {
            log.warn("Resuming materialization of job {}", j.getId());
            jobService.startAsync(j.getId());
        }
        // cancelled jobs that never finished expansion: just close them
        mongo.updateMulti(Query.query(Criteria.where("materialized").is(false).and("status").is(JobStatus.CANCELLED)
                        .orOperator(Criteria.where("materializeLockedUntil").is(null), Criteria.where("materializeLockedUntil").lt(Instant.now()))),
                new Update().set("materialized", true), EmailJob.class);
    }

    void startDueScheduledJobs() {
        Query q = Query.query(Criteria.where("executionMode").is(ExecutionMode.SCHEDULED).and("status").is(JobStatus.CREATED)
                .and("materialized").is(false).and("scheduledAt").lte(Instant.now()));
        q.fields().include("_id");
        for (EmailJob j : mongo.find(q.limit(20), EmailJob.class)) {
            mongo.updateFirst(Query.query(Criteria.where("_id").is(j.getId())), new Update().set("executionMode", ExecutionMode.IMMEDIATE), EmailJob.class);
            log.info("Starting scheduled job {}", j.getId());
            jobService.startAsync(j.getId());
        }
    }

    void recoverStaleProcessing() {
        Instant now = Instant.now();
        Query q = Query.query(Criteria.where("status").is(RecipientStatus.PROCESSING).and("leaseUntil").lt(now)).limit(BATCH);
        for (EmailJobRecipient r : mongo.find(q, EmailJobRecipient.class)) {
            EmailJob job = mongo.findById(r.getJobId(), EmailJob.class);
            if (job != null && job.getStatus() == JobStatus.CANCELLED) {
                var res = mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getId()).and("status").is(RecipientStatus.PROCESSING)
                                .and("executionId").is(r.getExecutionId())),
                        new Update().set("status", RecipientStatus.CANCELLED).unset("leaseUntil").unset("lockedBy")
                                .set("updatedAt", now).set("lastError", "Job cancelled while recipient processing lease expired"),
                        EmailJobRecipient.class);
                if (res.getModifiedCount() > 0) counters.transition(r.getJobId(), RecipientStatus.PROCESSING, RecipientStatus.CANCELLED, 1);
                continue;
            }
            int used = r.getAttempts() - r.getAttemptBase();
            boolean retry = retryPolicy.canRetry(used);
            RecipientStatus to = retry ? RecipientStatus.RETRY_PENDING : RecipientStatus.FAILED;
            Update u = new Update().set("status", to).unset("leaseUntil").unset("lockedBy").set("updatedAt", now)
                    .set("lastError", "Processing lease expired (consumer crash or timeout); outcome unknown")
                    .set("errorCode", "LEASE_EXPIRED");
            if (retry) u.set("nextAttemptAt", now.plus(retryPolicy.delayFor(used))).set("outboxPending", false);
            var res = mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getId()).and("status").is(RecipientStatus.PROCESSING)
                    .and("executionId").is(r.getExecutionId())), u, EmailJobRecipient.class);
            if (res.getModifiedCount() > 0) {
                counters.transition(r.getJobId(), RecipientStatus.PROCESSING, to, 1);
                log.warn("Recovered stale PROCESSING recipient {} of job {} -> {}", r.getId(), r.getJobId(), to);
            }
        }
    }

    /** Due retries for runnable jobs: RETRY_PENDING(outboxPending=false, due) -> outboxPending=true + outbox, atomically. */
    void enqueueDueRetries() {
        Instant now = Instant.now();
        List<String> runnable = activeJobIds();
        if (runnable.isEmpty()) return;
        Query q = Query.query(Criteria.where("jobId").in(runnable).and("status").is(RecipientStatus.RETRY_PENDING)
                .and("outboxPending").is(false).and("nextAttemptAt").lte(now)).limit(BATCH);
        List<EmailJobRecipient> due = mongo.find(q, EmailJobRecipient.class);
        for (EmailJobRecipient r : due) {
            if (!retryPolicy.canRetry(r.getAttempts() - r.getAttemptBase())) {
                var res = mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getId()).and("status").is(RecipientStatus.RETRY_PENDING)),
                        new Update().set("status", RecipientStatus.FAILED).set("errorCode", "RETRIES_EXHAUSTED").set("updatedAt", now), EmailJobRecipient.class);
                if (res.getModifiedCount() > 0) counters.transition(r.getJobId(), RecipientStatus.RETRY_PENDING, RecipientStatus.FAILED, 1);
                continue;
            }
            tx.executeWithoutResult(s -> {
                var res = mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getId()).and("status").is(RecipientStatus.RETRY_PENDING)
                                .and("outboxPending").is(false).and("attempts").is(r.getAttempts())),
                        new Update().set("outboxPending", true).set("updatedAt", now), EmailJobRecipient.class);
                if (res.getModifiedCount() > 0) {
                    outbox.enqueueSends(KafkaTopics.EMAIL_RETRY, r.getJobId(), List.of(new SendRef(r.getId(), r.getAttempts())));
                }
            });
        }
    }

    /** QUEUED for too long means the Kafka message was lost/dead-lettered or consumers were down: re-publish. */
    void requeueStaleQueued() {
        Instant cutoff = Instant.now().minus(props.recovery().staleQueuedAfter());
        List<String> runnable = activeJobIds();
        if (runnable.isEmpty()) return;
        Query q = Query.query(Criteria.where("jobId").in(runnable).and("status").is(RecipientStatus.QUEUED)
                .and("queuedAt").lt(cutoff)).with(Sort.by("queuedAt")).limit(BATCH);
        q.fields().include("_id").include("jobId").include("attempts");
        List<EmailJobRecipient> stale = mongo.find(q, EmailJobRecipient.class);
        if (stale.isEmpty()) return;
        List<String> ids = new ArrayList<>();
        stale.forEach(r -> {
            outbox.enqueueSends(KafkaTopics.EMAIL_RETRY, r.getJobId(), List.of(new SendRef(r.getId(), r.getAttempts())));
            ids.add(r.getId());
        });
        mongo.updateMulti(Query.query(Criteria.where("_id").in(ids)), new Update().set("queuedAt", Instant.now()), EmailJobRecipient.class);
        log.warn("Re-published {} stale QUEUED recipients", stale.size());
    }

    void reconcileActiveJobs() {
        Instant staleProc = Instant.now().minus(props.recovery().staleProcessingAfter());
        Query q = Query.query(Criteria.where("status").in(JobStatus.RUNNABLE).and("materialized").is(true)
                .orOperator(Criteria.where("lastProcessedAt").lt(staleProc), Criteria.where("lastProcessedAt").is(null)));
        q.fields().include("_id");
        for (EmailJob j : mongo.find(q.limit(50), EmailJob.class)) {
            EmailJob after = counters.reconcile(j.getId());
            if (after != null) log.debug("Reconciled counters for job {} status={}", j.getId(), after.getStatus());
        }
    }

    private List<String> activeJobIds() {
        Query q = Query.query(Criteria.where("status").in(JobStatus.RUNNABLE));
        q.fields().include("_id");
        return mongo.find(q, EmailJob.class).stream().map(EmailJob::getId).toList();
    }

    public Map<String, Object> status() {
        return Map.of("instance", InstanceId.VALUE);
    }
}
