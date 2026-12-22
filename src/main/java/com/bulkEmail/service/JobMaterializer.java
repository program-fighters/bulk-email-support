package com.bulkEmail.service;

import com.bulkEmail.common.enums.JobStatus;
import com.bulkEmail.common.enums.RecipientStatus;
import com.bulkEmail.config.KafkaTopics;
import com.bulkEmail.db.models.EmailJob;
import com.bulkEmail.db.models.EmailJobRecipient;
import com.bulkEmail.db.models.GroupRecipient;
import com.bulkEmail.common.id.InstanceId;
import com.bulkEmail.middleWare.OutboxDispatcher;
import com.bulkEmail.service.OutboxService.SendRef;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.types.ObjectId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Expands a job's groups into email_job_recipients + email_outbox in batches.
 * <p>
 * Persisted per batch, in ONE Mongo transaction: N recipient execution records (PENDING), N outbox events,
 * and the job's cursor + counters. A crash between batches loses nothing: the job keeps materialized=false
 * with a durable cursor; the lease expires and the recovery scheduler (any instance) continues from the cursor.
 * Duplicates across groups are prevented by an in-transaction lookup plus the unique (jobId,email) index.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JobMaterializer {
    private static final Duration LEASE = Duration.ofMinutes(2);
    private final MongoTemplate mongo;
    private final TransactionTemplate tx;
    private final OutboxService outbox;
    private final JobHistoryService history;
    @Lazy
    private final OutboxDispatcher dispatcher;
    @Value("${app.jobs.materialize-batch-size:500}")
    private int batchSize;

    public void materialize(String jobId) {
        Instant now = Instant.now();
        EmailJob job = mongo.findAndModify(
                Query.query(Criteria.where("_id").is(jobId).and("materialized").is(false)
                        .and("status").nin(JobStatus.CANCELLED, JobStatus.FAILED)
                        .orOperator(Criteria.where("materializeLockedUntil").is(null), Criteria.where("materializeLockedUntil").lt(now),
                                Criteria.where("materializeLockedBy").is(InstanceId.VALUE))),
                new Update().set("materializeLockedBy", InstanceId.VALUE).set("materializeLockedUntil", now.plus(LEASE)),
                FindAndModifyOptions.options().returnNew(true), EmailJob.class);
        if (job == null) {
            log.debug("Materialize skipped job={}: already materialized, cancelled/failed, or leased by another instance", jobId);
            return;
        }
        log.debug("Materialize lease acquired job={} status={} groups={} instance={}", jobId, job.getStatus(), job.getGroupIds(), InstanceId.VALUE);
        if (job.getStatus() == JobStatus.CREATED) {
            mongo.updateFirst(Query.query(Criteria.where("_id").is(jobId).and("status").is(JobStatus.CREATED)),
                    new Update().set("status", JobStatus.QUEUED).set("updatedAt", Instant.now()), EmailJob.class);
            history.record(jobId, "JOB_QUEUED", JobStatus.CREATED, JobStatus.QUEUED, "SYSTEM", Map.of());
        }
        log.info("Materializing job {} from cursor {}", jobId, job.getMaterializeCursor());
        try {
            int batches = 0;
            while (true) {
                Boolean more = tx.execute(s -> batch(jobId));
                batches++;
                dispatcher.kick();
                if (!Boolean.TRUE.equals(more)) break;
            }
            log.debug("Materialization loop finished job={} batches={}", jobId, batches);
        } catch (Exception e) {
            log.error("Materialization of job {} interrupted; will resume from cursor", jobId, e);
        }
    }

    /** @return true if more batches remain. Runs inside a transaction. */
    private boolean batch(String jobId) {
        EmailJob job = mongo.findById(jobId, EmailJob.class);
        if (job == null || !InstanceId.VALUE.equals(job.getMaterializeLockedBy())) {
            log.debug("Materialize batch aborted job={}: lease lost or job missing", jobId);
            return false;
        }
        if (job.getStatus() == JobStatus.CANCELLED) {
            log.debug("Materialize batch job={}: job cancelled, finishing", jobId);
            finish(job);
            return false;
        }
        Cursor cur = Cursor.parse(job.getMaterializeCursor());
        List<String> groups = job.getGroupIds();
        if (cur.groupIndex >= groups.size()) {
            finish(job);
            return false;
        }
        String groupId = groups.get(cur.groupIndex);
        Criteria c = Criteria.where("groupId").is(groupId);
        if (cur.lastId != null) c.and("_id").gt(new ObjectId(cur.lastId));
        List<GroupRecipient> page = mongo.find(Query.query(c).with(Sort.by("_id")).limit(batchSize), GroupRecipient.class);

        Cursor next = page.size() < batchSize ? new Cursor(cur.groupIndex + 1, null)
                : new Cursor(cur.groupIndex, page.get(page.size() - 1).getId());

        Map<String, GroupRecipient> unique = new LinkedHashMap<>();
        page.forEach(r -> unique.putIfAbsent(r.getEmail(), r));
        if (!unique.isEmpty()) {
            Query existing = Query.query(Criteria.where("jobId").is(jobId).and("email").in(unique.keySet()));
            existing.fields().include("email");
            mongo.find(existing, EmailJobRecipient.class).forEach(e -> unique.remove(e.getEmail()));
        }
        Instant now = Instant.now();
        List<EmailJobRecipient> recs = new ArrayList<>();
        for (GroupRecipient g : unique.values()) {
            Map<String, String> attrs = new HashMap<>();
            if (job.getExecutionData() != null) attrs.putAll(job.getExecutionData());
            if (g.getAttributes() != null) attrs.putAll(g.getAttributes());
            attrs.putIfAbsent("email", g.getEmail());
            if (g.getName() != null) attrs.putIfAbsent("name", g.getName());
            String id = new ObjectId().toHexString();
            recs.add(EmailJobRecipient.builder().id(id).jobId(jobId).email(g.getEmail()).name(g.getName())
                    .attributes(attrs).sourceGroupId(groupId).status(RecipientStatus.PENDING).attempts(0)
                    .outboxPending(true).idempotencyKey(jobId + "-" + id).createdAt(now).updatedAt(now).build());
        }
        if (!recs.isEmpty()) {
            mongo.insert(recs, EmailJobRecipient.class);
            outbox.enqueueSends(KafkaTopics.EMAIL_SEND, jobId, recs.stream().map(r -> new SendRef(r.getId(), 0)).toList());
        }
        log.debug("Materialize batch job={} group={} ({}/{}) page={} uniqueNew={} cursor {} -> {}", jobId, groupId,
                cur.groupIndex + 1, groups.size(), page.size(), recs.size(), cur, next);
        mongo.updateFirst(Query.query(Criteria.where("_id").is(jobId)),
                new Update().set("materializeCursor", next.toString())
                        .inc("counters.total", recs.size()).inc("counters.pending", recs.size())
                        .set("materializeLockedUntil", Instant.now().plus(LEASE)).set("updatedAt", now),
                EmailJob.class);
        if (next.groupIndex >= groups.size()) {
            job.setMaterializeCursor(next.toString());
            finish(job);
            return false;
        }
        return true;
    }

    private void finish(EmailJob job) {
        log.debug("Materialization complete job={} cursor={}", job.getId(), job.getMaterializeCursor());
        mongo.updateFirst(Query.query(Criteria.where("_id").is(job.getId())),
                new Update().set("materialized", true).unset("materializeLockedBy").unset("materializeLockedUntil")
                        .set("updatedAt", Instant.now()), EmailJob.class);
        history.record(job.getId(), "MATERIALIZED", null, null, "SYSTEM", Map.of());
    }

    record Cursor(int groupIndex, String lastId) {
        static Cursor parse(String s) {
            if (s == null || s.isBlank()) return new Cursor(0, null);
            String[] p = s.split(":", 2);
            return new Cursor(Integer.parseInt(p[0]), p.length > 1 && !p[1].isEmpty() ? p[1] : null);
        }

        @Override
        public String toString() {
            return groupIndex + ":" + (lastId == null ? "" : lastId);
        }
    }
}
