package com.bulkEmail.service;

import com.bulkEmail.common.enums.JobStatus;
import com.bulkEmail.common.enums.RecipientStatus;
import com.bulkEmail.db.models.EmailJob;
import com.bulkEmail.db.models.EmailJobRecipient;
import com.bulkEmail.web.dto.JobCounters;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;

/**
 * Job counters are updated with a single atomic $inc per recipient transition (one small document update,
 * no read-modify-write). Counters can drift only if a process dies between the recipient update and the
 * counter update; {@link #reconcile} rebuilds them from email_job_recipients and is run by the recovery scheduler.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JobCounterService {
    private final MongoTemplate mongo;
    private final JobHistoryService history;
    private final OutboxService outbox;

    public EmailJob transition(String jobId, RecipientStatus from, RecipientStatus to, long n) {
        if (n == 0 || from == to) return null;
        log.debug("Counter transition job={} {} -> {} x{}", jobId, from, to, n);
        Update u = new Update().inc(from.counterField(), -n).inc(to.counterField(), n).set("lastProcessedAt", Instant.now());
        EmailJob job = mongo.findAndModify(Query.query(Criteria.where("_id").is(jobId)), u,
                FindAndModifyOptions.options().returnNew(true), EmailJob.class);
        if (job != null && RecipientStatus.TERMINAL.contains(to)) {
            checkCompletion(job);
        }
        return job;
    }

    public void markProcessingStarted(String jobId) {
        var res = mongo.updateFirst(Query.query(Criteria.where("_id").is(jobId).and("status").in(JobStatus.QUEUED, JobStatus.RESUMED)),
                new Update().set("status", JobStatus.PROCESSING).set("updatedAt", Instant.now()).min("startedAt", Instant.now()), EmailJob.class);
        if (res.getModifiedCount() > 0) {
            log.debug("Job {} moved to PROCESSING (first send started)", jobId);
            history.record(jobId, "PROCESSING_STARTED", null, JobStatus.PROCESSING, "SYSTEM", Map.of());
        }
    }

    /** CAS from a runnable status to the terminal one once every recipient is terminal. */
    public void checkCompletion(EmailJob job) {
        if (!job.isMaterialized() || !JobStatus.RUNNABLE.contains(job.getStatus())) return;
        JobCounters c = job.getCounters();
        log.debug("Completion check job={} total={} sent={} failed={} cancelled={}", job.getId(), c.getTotal(), c.getSent(),
                c.getFailed(), c.getCancelled());
        if (c.getSent() + c.getFailed() + c.getCancelled() < c.getTotal()) return;
        JobStatus target = c.getFailed() > 0 ? (c.getSent() == 0 ? JobStatus.FAILED : JobStatus.COMPLETED_WITH_ERRORS) : JobStatus.COMPLETED;
        var res = mongo.updateFirst(Query.query(Criteria.where("_id").is(job.getId()).and("status").in(JobStatus.RUNNABLE)),
                new Update().set("status", target).set("completedAt", Instant.now()).set("updatedAt", Instant.now()), EmailJob.class);
        if (res.getModifiedCount() > 0) {
            log.info("Job {} finished status={} sent={} failed={}", job.getId(), target, c.getSent(), c.getFailed());
            history.record(job.getId(), "JOB_FINISHED", job.getStatus(), target, "SYSTEM",
                    Map.of("sent", c.getSent(), "failed", c.getFailed(), "cancelled", c.getCancelled()));
            outbox.enqueueJobEvent(job.getId(), "JOB_" + target.name(), Map.of("sent", c.getSent(), "failed", c.getFailed()));
        }
    }

    /** Recalculates counters from recipient records. O(recipients) via indexed aggregation; used only for recovery/bulk ops. */
    public EmailJob reconcile(String jobId) {
        var agg = Aggregation.newAggregation(
                Aggregation.match(Criteria.where("jobId").is(jobId)),
                Aggregation.group("status").count().as("n"));
        Map<RecipientStatus, Long> counts = new EnumMap<>(RecipientStatus.class);
        for (Document d : mongo.aggregate(agg, EmailJobRecipient.class, Document.class).getMappedResults()) {
            counts.put(RecipientStatus.valueOf(d.getString("_id")), ((Number) d.get("n")).longValue());
        }
        long total = counts.values().stream().mapToLong(Long::longValue).sum();
        log.debug("Reconciling counters job={} total={} byStatus={}", jobId, total, counts);
        JobCounters c = new JobCounters(total,
                counts.getOrDefault(RecipientStatus.PENDING, 0L), counts.getOrDefault(RecipientStatus.QUEUED, 0L),
                counts.getOrDefault(RecipientStatus.PROCESSING, 0L), counts.getOrDefault(RecipientStatus.SENT, 0L),
                counts.getOrDefault(RecipientStatus.FAILED, 0L), counts.getOrDefault(RecipientStatus.RETRY_PENDING, 0L),
                counts.getOrDefault(RecipientStatus.CANCELLED, 0L));
        EmailJob job = mongo.findAndModify(Query.query(Criteria.where("_id").is(jobId)),
                new Update().set("counters", c).set("updatedAt", Instant.now()),
                FindAndModifyOptions.options().returnNew(true), EmailJob.class);
        if (job != null) checkCompletion(job);
        return job;
    }
}
