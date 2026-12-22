package com.bulkEmail.service;

import com.bulkEmail.db.models.AuditLog;
import com.bulkEmail.common.filters.CorrelationIdFilter;
import com.bulkEmail.web.dto.PageResponse;
import com.bulkEmail.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Audit writes are best-effort and never fail the business operation. Callers must not pass
 * secrets (passwords, tokens, email bodies) in metadata.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditService {
    private final MongoTemplate mongo;

    public void log(String action, String entityType, String entityId, Map<String, ?> metadata) {
        logAs(SecurityUtils.currentUserIdOrNull(), action, entityType, entityId, metadata);
    }

    public void logAs(String userId, String action, String entityType, String entityId, Map<String, ?> metadata) {
        log.debug("Audit action={} entity={}/{} user={}", action, entityType, entityId, userId == null ? "SYSTEM" : userId);
        try {
            mongo.insert(AuditLog.builder()
                    .userId(userId == null ? "SYSTEM" : userId)
                    .action(action)
                    .entityType(entityType)
                    .entityId(entityId)
                    .timestamp(Instant.now())
                    .metadata(metadata == null ? Map.of() : Map.copyOf(metadata))
                    .correlationId(MDC.get(CorrelationIdFilter.MDC_KEY))
                    .build());
        } catch (Exception e) {
            log.warn("Audit write failed action={} entity={}/{}: {}", action, entityType, entityId, e.getMessage());
        }
    }

    public PageResponse<AuditLog> byUser(String userId, Pageable pageable) {
        return search(userId, null, null, null, pageable);
    }

    public PageResponse<AuditLog> search(String userId, String action, String entityType, String entityId, Pageable pageable) {
        Criteria c = new Criteria();
        if (userId != null && !userId.isBlank()) c.and("userId").is(userId);
        if (action != null && !action.isBlank()) c.and("action").regex(Pattern.quote(action), "i");
        if (entityType != null && !entityType.isBlank()) c.and("entityType").is(entityType);
        if (entityId != null && !entityId.isBlank()) c.and("entityId").is(entityId);
        Query q = Query.query(c);
        long total = mongo.count(q, AuditLog.class);
        log.debug("Audit search user={} action={} entity={}/{} page={} -> total={}", userId, action, entityType, entityId,
                pageable.getPageNumber(), total);
        q.with(pageable).with(Sort.by(Sort.Direction.DESC, "timestamp"));
        var list = mongo.find(q, AuditLog.class);
        int pages = pageable.getPageSize() == 0 ? 1 : (int) Math.ceil((double) total / pageable.getPageSize());
        return new PageResponse<>(list, pageable.getPageNumber(), pageable.getPageSize(), total, pages);
    }
}
