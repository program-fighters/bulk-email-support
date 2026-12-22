package com.bulkEmail.middleWare;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/** Lease-based lock in Mongo (collection scheduler_locks). Used so only one instance runs a given scheduler pass. */
@Slf4j
@Component
@RequiredArgsConstructor
public class DistributedLock {
    private static final String COLLECTION = "scheduler_locks";
    private final MongoTemplate mongo;

    public boolean tryAcquire(String name, String owner, Duration lease) {
        Instant now = Instant.now();
        try {
            var res = mongo.upsert(
                    Query.query(Criteria.where("_id").is(name).orOperator(
                            Criteria.where("lockedUntil").lt(now), Criteria.where("owner").is(owner))),
                    new Update().set("owner", owner).set("lockedUntil", now.plus(lease)),
                    COLLECTION);
            boolean acquired = res.getModifiedCount() > 0 || res.getUpsertedId() != null;
            log.debug("Lock '{}' acquire by {} lease={} -> {}", name, owner, lease, acquired);
            return acquired;
        } catch (DuplicateKeyException e) {
            log.debug("Lock '{}' held by another owner; {} could not acquire", name, owner);
            return false; // another owner holds an unexpired lease
        }
    }

    public void release(String name, String owner) {
        var res = mongo.updateFirst(Query.query(Criteria.where("_id").is(name).and("owner").is(owner)),
                new Update().set("lockedUntil", Instant.EPOCH), COLLECTION);
        log.debug("Lock '{}' released by {} (matched={})", name, owner, res.getMatchedCount());
    }
}
