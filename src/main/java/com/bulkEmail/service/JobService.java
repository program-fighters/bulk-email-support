package com.bulkEmail.service;

import com.bulkEmail.common.enums.ExecutionMode;
import com.bulkEmail.common.enums.JobStatus;
import com.bulkEmail.common.enums.RecipientStatus;
import com.bulkEmail.common.exceptions.ApiException;
import com.bulkEmail.db.models.*;
import com.bulkEmail.web.dto.*;
import com.bulkEmail.config.KafkaTopics;
import com.bulkEmail.web.dto.JobDtos.*;
import com.bulkEmail.middleWare.OutboxDispatcher;
import com.bulkEmail.service.OutboxService.SendRef;
import com.bulkEmail.security.AuthUser;
import com.bulkEmail.security.SecurityUtils;
import com.bulkEmail.db.models.EmailTemplate;
import com.bulkEmail.middleWare.PlaceholderEngine;
import com.bulkEmail.web.dto.TemplateSnapshot;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.task.TaskExecutor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

@Slf4j
@Service
public class JobService {
    private static final int BULK = 500;
    private final MongoTemplate mongo;
    private final TransactionTemplate tx;
    private final TemplateService templates;
    private final GroupService groups;
    private final PlaceholderEngine engine;
    private final JobMaterializer materializer;
    private final JobCounterService counters;
    private final JobHistoryService history;
    private final OutboxService outbox;
    private final OutboxDispatcher dispatcher;
    private final AuditService audit;
    private final TaskExecutor executor;

    public JobService(MongoTemplate mongo, TransactionTemplate tx, TemplateService templates, GroupService groups,
                      PlaceholderEngine engine, JobMaterializer materializer, JobCounterService counters,
                      JobHistoryService history, OutboxService outbox, @Lazy OutboxDispatcher dispatcher,
                      AuditService audit, @Qualifier("appTaskExecutor") TaskExecutor executor) {
        this.mongo = mongo;
        this.tx = tx;
        this.templates = templates;
        this.groups = groups;
        this.engine = engine;
        this.materializer = materializer;
        this.counters = counters;
        this.history = history;
        this.outbox = outbox;
        this.dispatcher = dispatcher;
        this.audit = audit;
        this.executor = executor;
    }

    /**
     * Persisted synchronously: the job document (CREATED, template snapshot, expected count) + history + job event
     * outbox in one transaction. Recipient records/outbox are written asynchronously in transactional batches by
     * {@link JobMaterializer}; if the server dies, the recovery scheduler resumes from the durable cursor.
     */
    public JobSummary create(CreateJobRequest req) {
        AuthUser user = SecurityUtils.currentUser();
        log.debug("Create job requested by user={} template={} groups={} mode={}", user.id(), req.templateId(), req.groupIds(), req.executionMode());
        EmailTemplate t = templates.get(req.templateId());
        templates.assertUsable(t, user);
        if (!t.isActive()) throw ApiException.badRequest("Template is not active");
        List<String> groupIds = new ArrayList<>(new LinkedHashSet<>(req.groupIds()));
        for (String gid : groupIds) {
            RecipientGroup g = groups.getOwned(gid);
            if (!g.isActive()) throw ApiException.badRequest("Group " + gid + " is not active");
        }
        long unique = uniqueRecipientCount(groupIds);
        log.debug("Job create: unique recipients across {} groups = {}", groupIds.size(), unique);
        if (unique == 0) throw ApiException.badRequest("Selected groups contain no recipients");
        TemplateSnapshot snap = templates.snapshot(t);
        Map<String, String> execData = req.executionData() == null ? Map.of() : req.executionData();
        if (!Boolean.TRUE.equals(req.allowMissingData())) {
            Set<String> missing = missingPlaceholders(snap, groupIds, execData);
            if (!missing.isEmpty()) {
                log.debug("Job create rejected: missing placeholders {}", missing);
                throw ApiException.badRequest("Placeholders not provided by executionData or recipient attributes for some recipients: " + missing
                        + ". Set allowMissingData=true to send anyway (affected recipients will fail).");
            }
        }
        ExecutionMode mode = req.executionMode() == null ? ExecutionMode.IMMEDIATE : req.executionMode();
        Instant now = Instant.now();
        EmailJob job = EmailJob.builder()
                .jobName(req.jobName() == null || req.jobName().isBlank() ? t.getTemplateName() + " " + now : req.jobName())
                .description(req.description()).ownerId(user.id()).templateId(t.getId()).templateVersion(t.getVersion())
                .templateSnapshot(snap).groupIds(groupIds).executionData(execData).executionMode(mode)
                .scheduledAt(mode == ExecutionMode.SCHEDULED ? req.scheduledAt() : null)
                .status(JobStatus.CREATED).counters(new JobCounters()).expectedRecipients(unique)
                .materialized(false).createdAt(now).updatedAt(now).build();
        EmailJob saved = tx.execute(s -> {
            EmailJob j = mongo.insert(job);
            history.record(j.getId(), "JOB_CREATED", null, JobStatus.CREATED, user.id(), Map.of("expectedRecipients", unique));
            outbox.enqueueJobEvent(j.getId(), "JOB_CREATED", Map.of("ownerId", user.id()));
            return j;
        });
        audit.log("JOB_CREATED", "JOB", saved.getId(), Map.of("templateId", t.getId(), "templateVersion", t.getVersion(),
                "groups", groupIds, "recipients", unique));
        log.debug("Job created id={} name='{}' template={} v{} expectedRecipients={} mode={}", saved.getId(), saved.getJobName(),
                t.getTemplateCode(), t.getVersion(), unique, mode);
        if (mode == ExecutionMode.IMMEDIATE) startAsync(saved.getId());
        return JobSummary.from(saved);
    }

    public void startAsync(String jobId) {
        log.debug("Scheduling async materialization job={}", jobId);
        executor.execute(() -> {
            try {
                materializer.materialize(jobId);
            } catch (Exception e) {
                log.error("Async materialization failed for {} (recovery will resume)", jobId, e);
            }
        });
    }

    private long uniqueRecipientCount(List<String> groupIds) {
        var agg = Aggregation.newAggregation(
                Aggregation.match(Criteria.where("groupId").in(groupIds)),
                Aggregation.group("email"),
                Aggregation.count().as("n"));
        Document d = mongo.aggregate(agg.withOptions(Aggregation.newAggregationOptions().allowDiskUse(true).build()),
                GroupRecipient.class, Document.class).getUniqueMappedResult();
        return d == null ? 0 : ((Number) d.get("n")).longValue();
    }

    /** A placeholder is OK if provided by executionData, or every recipient in the groups has the attribute. */
    private Set<String> missingPlaceholders(TemplateSnapshot snap, List<String> groupIds, Map<String, String> execData) {
        Set<String> missing = new TreeSet<>();
        for (String p : snap.placeholders()) {
            if (execData.containsKey(p) || p.equals("email")) continue;
            if (p.equals("name")) {
                if (mongo.exists(Query.query(Criteria.where("groupId").in(groupIds)
                        .orOperator(Criteria.where("name").exists(false), Criteria.where("name").is(null), Criteria.where("name").is(""))), GroupRecipient.class))
                    missing.add(p);
                continue;
            }
            String f = "attributes." + p;
            if (mongo.exists(Query.query(Criteria.where("groupId").in(groupIds)
                    .orOperator(Criteria.where(f).exists(false), Criteria.where(f).is(null))), GroupRecipient.class)) {
                missing.add(p);
            }
        }
        log.debug("Placeholder coverage check placeholders={} execDataKeys={} missing={}", snap.placeholders(), execData.keySet(), missing);
        return missing;
    }

    // ---------------- queries ----------------

    public EmailJob getOwned(String jobId) {
        EmailJob j = mongo.findById(jobId, EmailJob.class);
        if (j == null) {
            log.debug("Job id={} not found", jobId);
            throw ApiException.notFound("Job", jobId);
        }
        AuthUser u = SecurityUtils.currentUser();
        if (!u.isAdmin() && !u.id().equals(j.getOwnerId())) {
            log.debug("Job id={} access denied for user={} (owner={})", jobId, u.id(), j.getOwnerId());
            throw ApiException.notFound("Job", jobId);
        }
        return j;
    }

    public PageResponse<JobSummary> search(String q, JobStatus status, String ownerId, Instant from, Instant to, Pageable pageable) {
        AuthUser u = SecurityUtils.currentUser();
        Criteria c = new Criteria();
        if (!u.isAdmin()) c.and("ownerId").is(u.id());
        else if (ownerId != null && !ownerId.isBlank()) c.and("ownerId").is(ownerId);
        if (status != null) c.and("status").is(status);
        if (q != null && !q.isBlank()) c.and("jobName").regex(Pattern.quote(q.trim()), "i");
        if (from != null || to != null) {
            Criteria cr = c.and("createdAt");
            if (from != null) cr.gte(from);
            if (to != null) cr.lte(to);
        }
        Query query = Query.query(c);
        query.fields().exclude("templateSnapshot").exclude("executionData");
        long total = mongo.count(Query.query(c), EmailJob.class);
        log.debug("Job search q={} status={} owner={} from={} to={} -> total={}", q, status, ownerId, from, to, total);
        if (pageable.getSort().isUnsorted()) query.with(Sort.by(Sort.Direction.DESC, "createdAt"));
        List<EmailJob> list = mongo.find(query.with(pageable), EmailJob.class);
        return PageResponse.of(new PageImpl<>(list, pageable, total), JobSummary::from);
    }

    public JobProgress progress(String jobId) {
        return JobProgress.from(getOwned(jobId));
    }

    public PageResponse<EmailJobRecipient> recipients(String jobId, RecipientStatus status, String q, Pageable pageable) {
        getOwned(jobId);
        Criteria c = Criteria.where("jobId").is(jobId);
        if (status != null) c.and("status").is(status);
        if (q != null && !q.isBlank()) c.and("email").regex(Pattern.quote(q.trim().toLowerCase()), "i");
        Query query = Query.query(c);
        query.fields().exclude("attributes");
        long total = mongo.count(Query.query(c), EmailJobRecipient.class);
        List<EmailJobRecipient> list = mongo.find(query.with(pageable).with(Sort.by("_id")), EmailJobRecipient.class);
        return PageResponse.of(new PageImpl<>(list, pageable, total));
    }

    public EmailJobRecipient recipient(String jobId, String recipientId) {
        getOwned(jobId);
        EmailJobRecipient r = mongo.findOne(Query.query(Criteria.where("_id").is(recipientId).and("jobId").is(jobId)), EmailJobRecipient.class);
        if (r == null) throw ApiException.notFound("Recipient", recipientId);
        return r;
    }

    public List<DeliveryAttempt> attempts(String jobId, String recipientId) {
        getOwned(jobId);
        return mongo.find(Query.query(Criteria.where("jobId").is(jobId).and("jobRecipientId").is(recipientId))
                .with(Sort.by("attemptedAt")), DeliveryAttempt.class);
    }

    public List<JobHistory> history(String jobId) {
        getOwned(jobId);
        return history.forJob(jobId);
    }

    public JobStatistics statistics(String jobId) {
        EmailJob j = getOwned(jobId);
        Map<String, Long> byCode = new LinkedHashMap<>();
        var agg = Aggregation.newAggregation(
                Aggregation.match(Criteria.where("jobId").is(jobId).and("status").is(RecipientStatus.FAILED)),
                Aggregation.group("errorCode").count().as("n"),
                Aggregation.sort(Sort.Direction.DESC, "n"));
        for (Document d : mongo.aggregate(agg, EmailJobRecipient.class, Document.class).getMappedResults()) {
            byCode.put(String.valueOf(d.get("_id")), ((Number) d.get("n")).longValue());
        }
        var agg2 = Aggregation.newAggregation(
                Aggregation.match(Criteria.where("jobId").is(jobId)),
                Aggregation.group().count().as("n").avg("durationMs").as("avg"));
        Document a = mongo.aggregate(agg2, DeliveryAttempt.class, Document.class).getUniqueMappedResult();
        long attempts = a == null ? 0 : ((Number) a.get("n")).longValue();
        Double avg = a == null || a.get("avg") == null ? null : ((Number) a.get("avg")).doubleValue();
        Double duration = null, throughput = null;
        if (j.getStartedAt() != null) {
            Instant end = j.getCompletedAt() != null ? j.getCompletedAt() : (j.getLastProcessedAt() != null ? j.getLastProcessedAt() : Instant.now());
            duration = Math.max(1, Duration.between(j.getStartedAt(), end).toMillis()) / 1000.0;
            throughput = j.getCounters().getSent() / (duration / 60.0);
        }
        return new JobStatistics(jobId, JobProgress.from(j), byCode, attempts, avg, duration, throughput);
    }

    // ---------------- lifecycle ----------------

    /**
     * Pause: CAS job status -> PAUSED. Consumers check status before claiming, so QUEUED messages become no-ops
     * and records stay QUEUED/PENDING. In-flight PROCESSING sends finish normally (cannot be recalled).
     */
    public JobSummary pause(String jobId) {
        log.debug("Pause requested job={}", jobId);
        EmailJob j = getOwned(jobId);
        if (!transitionJob(jobId, EnumSet.of(JobStatus.CREATED, JobStatus.QUEUED, JobStatus.PROCESSING, JobStatus.RESUMED), JobStatus.PAUSED, "JOB_PAUSED", j.getStatus())) {
            throw ApiException.conflict("Job cannot be paused in status " + j.getStatus());
        }
        audit.log("JOB_PAUSED", "JOB", jobId, Map.of());
        return JobSummary.from(getOwned(jobId));
    }

    /**
     * Resume: CAS PAUSED -> RESUMED, then re-enqueue every QUEUED/PENDING recipient (outbox, batched) because
     * the Kafka messages consumed while paused were dropped. Duplicate messages are harmless (attempt fence).
     */
    public JobSummary resume(String jobId) {
        log.debug("Resume requested job={}", jobId);
        EmailJob j = getOwned(jobId);
        if (!transitionJob(jobId, EnumSet.of(JobStatus.PAUSED), JobStatus.RESUMED, "JOB_RESUMED", j.getStatus())) {
            throw ApiException.conflict("Job cannot be resumed in status " + j.getStatus());
        }
        int requeued = requeueOpenRecipients(jobId, KafkaTopics.EMAIL_SEND);
        log.debug("Resume job={}: requeued {} open recipients, materialized={}", jobId, requeued, j.isMaterialized());
        if (!j.isMaterialized()) startAsync(jobId);
        counters.reconcile(jobId);
        dispatcher.kick();
        audit.log("JOB_RESUMED", "JOB", jobId, Map.of());
        return JobSummary.from(getOwned(jobId));
    }

    /** Re-enqueues QUEUED/PENDING records without outbox events (used by resume and recovery). */
    public int requeueOpenRecipients(String jobId, String topic) {
        int total = 0;
        String lastId = null;
        while (true) {
            Criteria c = Criteria.where("jobId").is(jobId).and("status").in(RecipientStatus.QUEUED, RecipientStatus.PENDING);
            if (lastId != null) c.and("_id").gt(new org.bson.types.ObjectId(lastId));
            Query q = Query.query(c).with(Sort.by("_id")).limit(BULK);
            q.fields().include("_id").include("attempts");
            List<EmailJobRecipient> page = mongo.find(q, EmailJobRecipient.class);
            if (page.isEmpty()) break;
            outbox.enqueueSends(topic, jobId, page.stream().map(r -> new SendRef(r.getId(), r.getAttempts())).toList());
            mongo.updateMulti(Query.query(Criteria.where("_id").in(page.stream().map(EmailJobRecipient::getId).toList())),
                    new Update().set("queuedAt", Instant.now()), EmailJobRecipient.class);
            total += page.size();
            lastId = page.get(page.size() - 1).getId();
            log.debug("Requeued page of {} recipients job={} topic={} (total so far {})", page.size(), jobId, topic, total);
        }
        return total;
    }

    /**
     * Cancel: CAS -> CANCELLED, then bulk-mark all non-terminal, non-PROCESSING recipients CANCELLED and reconcile
     * counters. PROCESSING recipients complete their in-flight send. Pending outbox events are discarded by the
     * dispatcher; consumed messages are no-ops.
     */
    public JobSummary cancel(String jobId) {
        log.debug("Cancel requested job={}", jobId);
        EmailJob j = getOwned(jobId);
        if (!transitionJob(jobId, EnumSet.of(JobStatus.CREATED, JobStatus.QUEUED, JobStatus.PROCESSING, JobStatus.PAUSED, JobStatus.RESUMED),
                JobStatus.CANCELLED, "JOB_CANCELLED", j.getStatus())) {
            throw ApiException.conflict("Job cannot be cancelled in status " + j.getStatus());
        }
        var cancelled = mongo.updateMulti(Query.query(Criteria.where("jobId").is(jobId)
                        .and("status").in(RecipientStatus.PENDING, RecipientStatus.QUEUED, RecipientStatus.RETRY_PENDING)),
                new Update().set("status", RecipientStatus.CANCELLED).set("updatedAt", Instant.now()), EmailJobRecipient.class);
        log.debug("Cancel job={}: {} open recipients marked CANCELLED", jobId, cancelled.getModifiedCount());
        mongo.updateFirst(Query.query(Criteria.where("_id").is(jobId)), new Update().set("completedAt", Instant.now()), EmailJob.class);
        counters.reconcile(jobId);
        audit.log("JOB_CANCELLED", "JOB", jobId, Map.of());
        return JobSummary.from(getOwned(jobId));
    }

    /**
     * Retry failed: non-permanent FAILED recipients -> RETRY_PENDING with fresh retry budget (attemptBase=attempts)
     * and outbox events, in batched transactions. Job re-opens (-> RESUMED) if it was finished.
     */
    public Map<String, Object> retryFailed(String jobId, boolean includePermanent) {
        log.debug("Retry-failed requested job={} includePermanent={}", jobId, includePermanent);
        EmailJob j = getOwned(jobId);
        if (j.getStatus() == JobStatus.CANCELLED) throw ApiException.conflict("Cancelled jobs cannot be retried");
        if (j.getStatus() == JobStatus.PAUSED) throw ApiException.conflict("Resume the job before retrying");
        Criteria base = Criteria.where("jobId").is(jobId).and("status").is(RecipientStatus.FAILED);
        if (!includePermanent) base.and("permanentFailure").ne(true);
        if (!mongo.exists(Query.query(base), EmailJobRecipient.class)) {
            log.debug("Retry-failed job={}: no eligible FAILED recipients", jobId);
            return Map.of("retried", 0);
        }
        if (JobStatus.TERMINAL.contains(j.getStatus())) {
            log.debug("Retry-failed job={}: reopening from {} to RESUMED", jobId, j.getStatus());
            mongo.updateFirst(Query.query(Criteria.where("_id").is(jobId).and("status").in(JobStatus.TERMINAL)),
                    new Update().set("status", JobStatus.RESUMED).unset("completedAt").set("updatedAt", Instant.now()), EmailJob.class);
            history.record(jobId, "JOB_REOPENED_FOR_RETRY", j.getStatus(), JobStatus.RESUMED, SecurityUtils.currentUserIdOrNull(), Map.of());
        }
        long retried = 0;
        while (true) {
            Query q = Query.query(Criteria.where("jobId").is(jobId).and("status").is(RecipientStatus.FAILED)
                    .and("permanentFailure").in(includePermanent ? List.of(true, false) : List.of(false))).limit(BULK);
            List<EmailJobRecipient> page = mongo.find(q, EmailJobRecipient.class);
            if (page.isEmpty()) break;
            Long n = tx.execute(s -> {
                long cnt = 0;
                List<SendRef> refs = new ArrayList<>();
                for (EmailJobRecipient r : page) {
                    var res = mongo.updateFirst(Query.query(Criteria.where("_id").is(r.getId()).and("status").is(RecipientStatus.FAILED)),
                            new Update().set("status", RecipientStatus.RETRY_PENDING).set("attemptBase", r.getAttempts())
                                    .set("permanentFailure", false).set("outboxPending", true).set("nextAttemptAt", Instant.now())
                                    .set("updatedAt", Instant.now()), EmailJobRecipient.class);
                    if (res.getModifiedCount() > 0) {
                        refs.add(new SendRef(r.getId(), r.getAttempts()));
                        cnt++;
                    }
                }
                outbox.enqueueSends(KafkaTopics.EMAIL_RETRY, jobId, refs);
                return cnt;
            });
            if (n == null || n == 0) break;
            counters.transition(jobId, RecipientStatus.FAILED, RecipientStatus.RETRY_PENDING, n);
            retried += n;
            log.debug("Retry-failed job={}: batch of {} moved to RETRY_PENDING (total {})", jobId, n, retried);
        }
        dispatcher.kick();
        audit.log("JOB_RETRY_FAILED", "JOB", jobId, Map.of("retried", retried));
        return Map.of("retried", retried);
    }

    private boolean transitionJob(String jobId, Set<JobStatus> from, JobStatus to, String event, JobStatus prev) {
        var res = mongo.updateFirst(Query.query(Criteria.where("_id").is(jobId).and("status").in(from)),
                new Update().set("status", to).set("updatedAt", Instant.now()), EmailJob.class);
        if (res.getModifiedCount() == 0) {
            log.debug("Job transition rejected job={} {} -> {} (allowed from {})", jobId, prev, to, from);
            return false;
        }
        log.debug("Job transition job={} {} -> {} event={}", jobId, prev, to, event);
        history.record(jobId, event, prev, to, SecurityUtils.currentUserIdOrNull(), Map.of());
        outbox.enqueueJobEvent(jobId, event, Map.of());
        return true;
    }
}
