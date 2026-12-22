package com.bulkEmail.middleWare;

import com.bulkEmail.common.id.InstanceId;
import com.bulkEmail.common.enums.OutboxStatus;
import com.bulkEmail.config.AppProperties;
import com.bulkEmail.config.KafkaTopics;
import com.bulkEmail.db.models.EmailJob;
import com.bulkEmail.db.models.EmailJobRecipient;
import com.bulkEmail.db.models.OutboxEvent;
import com.bulkEmail.service.JobCounterService;
import com.bulkEmail.common.enums.JobStatus;
import com.bulkEmail.common.enums.RecipientStatus;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * Transactional-outbox relay.
 * <ul>
 * <li>Claims a batch of PENDING events with a short lease (lockedBy/lockedUntil) so instances don't double-publish.</li>
 * <li>Publishes to Kafka (idempotent producer, acks=all) and waits for broker acknowledgement.</li>
 * <li>Acked events -> PUBLISHED; recipients PENDING/RETRY_PENDING -> QUEUED (fenced by attempt).</li>
 * <li>Failed events get exponential nextAttemptAt; crash mid-batch = lease expiry, events re-published.
 *     Re-publication is harmless: consumers fence on (recipient status, attempt).</li>
 * </ul>
 */
@Slf4j
@Component
public class OutboxDispatcher {
    private static final Duration LEASE = Duration.ofSeconds(60);
    private final MongoTemplate mongo;
    private final KafkaTemplate<String, String> kafka;
    private final JobCounterService counters;
    private final AppProperties props;
    private final MeterRegistry metrics;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public OutboxDispatcher(MongoTemplate mongo, KafkaTemplate<String, String> kafka, JobCounterService counters,
                            AppProperties props, MeterRegistry metrics) {
        this.mongo = mongo;
        this.kafka = kafka;
        this.counters = counters;
        this.props = props;
        this.metrics = metrics;
    }

    /** Event-driven nudge after new outbox rows commit; the scheduled poll is the durable fallback. */
    @Async("appTaskExecutor")
    public void kick() {
        log.debug("Outbox dispatch kicked (event-driven)");
        dispatchAll();
    }

    @Scheduled(fixedDelayString = "${app.outbox.poll-interval-ms}", initialDelay = 5_000)
    public void poll() {
        dispatchAll();
    }

    private void dispatchAll() {
        if (!running.compareAndSet(false, true)) {
            log.trace("Outbox dispatch already running on this instance; skipping");
            return;
        }
        try {
            int n;
            int rounds = 0;
            int processed = 0;
            do {
                n = dispatchBatch();
                processed += n;
            } while (n > 0 && ++rounds < 200);
            if (processed > 0) log.debug("Outbox dispatch round finished: {} events in {} batches", processed, rounds);
        } catch (Exception e) {
            log.error("Outbox dispatch round failed", e);
        } finally {
            running.set(false);
        }
    }

    int dispatchBatch() {
        Instant now = Instant.now();
        String token = InstanceId.VALUE + ":" + UUID.randomUUID();
        Query candidates = Query.query(Criteria.where("status").is(OutboxStatus.PENDING).and("nextAttemptAt").lte(now)
                        .orOperator(Criteria.where("lockedUntil").is(null), Criteria.where("lockedUntil").lt(now)))
                .with(Sort.by("_id")).limit(props.outbox().batchSize());
        candidates.fields().include("_id");
        List<String> ids = mongo.find(candidates, OutboxEvent.class).stream().map(OutboxEvent::getId).toList();
        if (ids.isEmpty()) return 0;
        mongo.updateMulti(Query.query(Criteria.where("_id").in(ids).and("status").is(OutboxStatus.PENDING)
                        .orOperator(Criteria.where("lockedUntil").is(null), Criteria.where("lockedUntil").lt(now))),
                new Update().set("lockedBy", token).set("lockedUntil", now.plus(LEASE)), OutboxEvent.class);
        List<OutboxEvent> events = mongo.find(Query.query(Criteria.where("_id").in(ids).and("lockedBy").is(token)), OutboxEvent.class);
        log.debug("Outbox batch: candidates={} leased={} token={}", ids.size(), events.size(), token);
        if (events.isEmpty()) return 0;

        Map<String, JobStatus> jobStatus = loadJobStatuses(events);
        List<OutboxEvent> toSend = new ArrayList<>();
        List<String> discard = new ArrayList<>();
        List<String> defer = new ArrayList<>();
        for (OutboxEvent e : events) {
            JobStatus s = e.getJobId() == null ? null : jobStatus.get(e.getJobId());
            boolean sendEvent = !KafkaTopics.JOB_EVENTS.equals(e.getTopic());
            if (sendEvent && (s == null || s == JobStatus.CANCELLED)) discard.add(e.getId());
            else if (sendEvent && s == JobStatus.PAUSED) defer.add(e.getId());
            else toSend.add(e);
        }
        if (!discard.isEmpty()) {
            log.debug("Outbox discarding {} events for cancelled/missing jobs", discard.size());
            markPublished(discard, "DISCARDED_JOB_CANCELLED");
        }
        if (!defer.isEmpty()) {
            log.debug("Outbox deferring {} events for paused jobs by 30s", defer.size());
            mongo.updateMulti(Query.query(Criteria.where("_id").in(defer)),
                    new Update().set("nextAttemptAt", now.plusSeconds(30)).unset("lockedBy").unset("lockedUntil"), OutboxEvent.class);
        }

        Map<OutboxEvent, CompletableFuture<?>> futures = new LinkedHashMap<>();
        for (OutboxEvent e : toSend) {
            log.debug("Publishing outbox event={} topic={} key={} job={} recipient={} attempt={}",
                    e.getId(), e.getTopic(), e.getMessageKey(), e.getJobId(), e.getRecipientId(), e.getAttempt());
            ProducerRecord<String, String> rec = new ProducerRecord<>(e.getTopic(), e.getMessageKey(), e.getPayload());
            rec.headers().add("eventId", e.getId().getBytes());
            futures.put(e, kafka.send(rec));
        }
        List<OutboxEvent> acked = new ArrayList<>();
        for (var entry : futures.entrySet()) {
            OutboxEvent e = entry.getKey();
            try {
                entry.getValue().get(30, TimeUnit.SECONDS);
                acked.add(e);
            } catch (Exception ex) {
                onPublishFailure(e, ex);
            }
        }
        log.debug("Outbox batch publish result: toSend={} acked={} failed={}", toSend.size(), acked.size(), toSend.size() - acked.size());
        if (!acked.isEmpty()) {
            markPublished(acked.stream().map(OutboxEvent::getId).toList(), null);
            markRecipientsQueued(acked);
            metrics.counter("outbox.published").increment(acked.size());
        }
        return events.size();
    }

    private Map<String, JobStatus> loadJobStatuses(List<OutboxEvent> events) {
        Set<String> jobIds = events.stream().map(OutboxEvent::getJobId).filter(Objects::nonNull).collect(Collectors.toSet());
        Query q = Query.query(Criteria.where("_id").in(jobIds));
        q.fields().include("_id").include("status");
        return mongo.find(q, EmailJob.class).stream().collect(Collectors.toMap(EmailJob::getId, EmailJob::getStatus));
    }

    private void markPublished(List<String> ids, String note) {
        Update u = new Update().set("status", OutboxStatus.PUBLISHED).set("publishedAt", Instant.now())
                .unset("lockedBy").unset("lockedUntil");
        if (note != null) u.set("lastError", note);
        var res = mongo.updateMulti(Query.query(Criteria.where("_id").in(ids)), u, OutboxEvent.class);
        log.debug("Marked {} outbox events PUBLISHED{}", res.getModifiedCount(), note == null ? "" : " (" + note + ")");
    }

    private void onPublishFailure(OutboxEvent e, Exception ex) {
        int attempts = e.getPublishAttempts() + 1;
        long delay = Math.min(300, (long) Math.pow(2, Math.min(attempts, 8)));
        log.warn("Kafka publish failed event={} topic={} attempt={}: {}", e.getId(), e.getTopic(), attempts, ex.getMessage());
        log.debug("Outbox event={} rescheduled in {}s", e.getId(), delay);
        metrics.counter("outbox.publish.failed").increment();
        // Never give up permanently: the DB state must eventually reach Kafka. Alert on outbox.publish.failed.
        mongo.updateFirst(Query.query(Criteria.where("_id").is(e.getId())),
                new Update().set("publishAttempts", attempts).set("lastError", String.valueOf(ex.getMessage()))
                        .set("nextAttemptAt", Instant.now().plusSeconds(delay)).unset("lockedBy").unset("lockedUntil"),
                OutboxEvent.class);
    }

    private void markRecipientsQueued(List<OutboxEvent> acked) {
        Instant now = Instant.now();
        Map<String, Map<RecipientStatus, Long>> perJob = new HashMap<>();
        for (OutboxEvent e : acked) {
            if (e.getRecipientId() == null || e.getAttempt() == null) continue;
            // Per-recipient fenced CAS. Consumers may already have claimed it (then nothing matches - correct).
            for (RecipientStatus from : List.of(RecipientStatus.PENDING, RecipientStatus.RETRY_PENDING, RecipientStatus.QUEUED)) {
                var res = mongo.updateFirst(Query.query(Criteria.where("_id").is(e.getRecipientId())
                                .and("status").is(from).and("attempts").is(e.getAttempt())),
                        new Update().set("status", RecipientStatus.QUEUED).set("outboxPending", false)
                                .set("queuedAt", now).set("updatedAt", now),
                        EmailJobRecipient.class);
                if (res.getModifiedCount() > 0) {
                    log.debug("Recipient={} moved {} -> QUEUED (job={}, attempt={})", e.getRecipientId(), from, e.getJobId(), e.getAttempt());
                    if (from != RecipientStatus.QUEUED) perJob.computeIfAbsent(e.getJobId(), k -> new EnumMap<>(RecipientStatus.class)).merge(from, 1L, Long::sum);
                    break;
                }
            }
        }
        perJob.forEach((jobId, m) -> m.forEach((from, n) -> {
            log.debug("Job={} counter transition {} -> QUEUED x{}", jobId, from, n);
            counters.transition(jobId, from, RecipientStatus.QUEUED, n);
        }));
    }
}
