package com.bulkEmail.service;

import com.bulkEmail.common.enums.DuplicatePolicy;
import com.bulkEmail.common.validators.EmailValidator;
import com.bulkEmail.db.models.GroupRecipient;
import com.bulkEmail.db.models.RecipientGroup;
import com.bulkEmail.common.exceptions.ApiException;
import com.bulkEmail.web.dto.PageResponse;
import com.bulkEmail.web.dto.GroupDtos.*;
import com.bulkEmail.security.AuthUser;
import com.bulkEmail.security.SecurityUtils;
import com.mongodb.MongoBulkWriteException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class GroupService {
    private final MongoTemplate mongo;
    private final AuditService audit;

    public RecipientGroup create(GroupRequest req) {
        AuthUser u = SecurityUtils.currentUser();
        log.debug("Creating group name={} owner={}", req.groupName(), u.id());
        RecipientGroup g = RecipientGroup.builder()
                .groupName(req.groupName().trim())
                .groupNameLower(req.groupName().trim().toLowerCase(Locale.ROOT))
                .description(req.description())
                .ownerId(u.id())
                .active(req.active() == null || req.active())
                .build();
        try {
            g = mongo.insert(g);
        } catch (DuplicateKeyException e) {
            log.debug("Group create conflict: name={} already exists for owner={}", req.groupName(), u.id());
            throw ApiException.conflict("You already have a group with this name");
        }
        log.debug("Group created id={}", g.getId());
        audit.log("GROUP_CREATED", "GROUP", g.getId(), Map.of("name", g.getGroupName()));
        return g;
    }

    public RecipientGroup update(String id, GroupRequest req) {
        log.debug("Updating group id={} name={} active={}", id, req.groupName(), req.active());
        RecipientGroup g = getOwned(id);
        g.setGroupName(req.groupName().trim());
        g.setGroupNameLower(req.groupName().trim().toLowerCase(Locale.ROOT));
        g.setDescription(req.description());
        if (req.active() != null) g.setActive(req.active());
        try {
            g = mongo.save(g);
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("You already have a group with this name");
        }
        audit.log("GROUP_UPDATED", "GROUP", id, Map.of());
        return g;
    }

    public RecipientGroup setActive(String id, boolean active) {
        log.debug("Setting group id={} active={}", id, active);
        RecipientGroup g = getOwned(id);
        g.setActive(active);
        g = mongo.save(g);
        audit.log(active ? "GROUP_ACTIVATED" : "GROUP_DEACTIVATED", "GROUP", id, Map.of());
        return g;
    }

    /** Soft-delete the group; recipients are removed. Existing jobs are unaffected (they own copies). */
    public void delete(String id) {
        log.debug("Deleting group id={}", id);
        RecipientGroup g = getOwned(id);
        g.setDeleted(true);
        g.setActive(false);
        g.setGroupNameLower(g.getGroupNameLower() + "#deleted#" + g.getId());
        mongo.save(g);
        long removed = mongo.remove(Query.query(Criteria.where("groupId").is(id)), GroupRecipient.class).getDeletedCount();
        log.debug("Group id={} soft-deleted; {} recipients removed", id, removed);
        audit.log("GROUP_DELETED", "GROUP", id, Map.of());
    }

    public RecipientGroup getOwned(String id) {
        RecipientGroup g = mongo.findById(id, RecipientGroup.class);
        if (g == null || g.isDeleted()) {
            log.debug("Group id={} not found or deleted", id);
            throw ApiException.notFound("Group", id);
        }
        AuthUser u = SecurityUtils.currentUser();
        if (!u.isAdmin() && !u.id().equals(g.getOwnerId())) {
            log.debug("Group id={} access denied for user={} (owner={})", id, u.id(), g.getOwnerId());
            throw ApiException.notFound("Group", id);
        }
        return g;
    }

    public PageResponse<GroupResponse> search(String q, Boolean active, Pageable pageable) {
        AuthUser u = SecurityUtils.currentUser();
        Criteria c = Criteria.where("deleted").is(false);
        if (!u.isAdmin()) c.and("ownerId").is(u.id());
        if (active != null) c.and("active").is(active);
        if (q != null && !q.isBlank()) c.and("groupName").regex(Pattern.quote(q.trim()), "i");
        Query query = Query.query(c);
        long total = mongo.count(query, RecipientGroup.class);
        log.debug("Group search q={} active={} user={} -> total={}", q, active, u.id(), total);
        List<RecipientGroup> list = mongo.find(query.with(pageable), RecipientGroup.class);
        return PageResponse.of(new PageImpl<>(list, pageable, total), GroupResponse::from);
    }

    // ---------- recipients ----------

    public PageResponse<GroupRecipient> recipients(String groupId, String q, Pageable pageable) {
        getOwned(groupId);
        Criteria c = Criteria.where("groupId").is(groupId);
        if (q != null && !q.isBlank()) {
            String rx = Pattern.quote(q.trim());
            c.orOperator(Criteria.where("email").regex(rx, "i"), Criteria.where("name").regex(rx, "i"));
        }
        Query query = Query.query(c);
        long total = mongo.count(query, GroupRecipient.class);
        List<GroupRecipient> list = mongo.find(query.with(pageable).with(Sort.by("email")), GroupRecipient.class);
        return PageResponse.of(new PageImpl<>(list, pageable, total));
    }

    public long count(String groupId) {
        getOwned(groupId);
        long actual = mongo.count(Query.query(Criteria.where("groupId").is(groupId)), GroupRecipient.class);
        log.debug("Group id={} recipient count recalculated={}", groupId, actual);
        mongo.updateFirst(Query.query(Criteria.where("_id").is(groupId)), new Update().set("totalRecipients", actual), RecipientGroup.class);
        return actual;
    }

    public GroupRecipient getRecipient(String groupId, String recipientId) {
        getOwned(groupId);
        GroupRecipient r = mongo.findOne(Query.query(Criteria.where("_id").is(recipientId).and("groupId").is(groupId)), GroupRecipient.class);
        if (r == null) throw ApiException.notFound("Recipient", recipientId);
        return r;
    }

    public boolean exists(String groupId, String email) {
        getOwned(groupId);
        return mongo.exists(Query.query(Criteria.where("groupId").is(groupId).and("email").is(EmailValidator.normalize(email))), GroupRecipient.class);
    }

    public GroupRecipient addRecipient(String groupId, RecipientInput in) {
        log.debug("Adding recipient email={} to group={}", in.email(), groupId);
        BulkResult r = bulkAdd(groupId, List.of(in), DuplicatePolicy.REJECT);
        if (r.added() == 0) {
            throw r.duplicates() > 0 ? ApiException.conflict("Recipient already exists in group")
                    : ApiException.badRequest(r.errors().isEmpty() ? "Invalid recipient" : r.errors().get(0).reason());
        }
        return mongo.findOne(Query.query(Criteria.where("groupId").is(groupId).and("email").is(EmailValidator.normalize(in.email()))), GroupRecipient.class);
    }

    public GroupRecipient updateRecipient(String groupId, String recipientId, RecipientInput in) {
        log.debug("Updating recipient={} in group={} email={}", recipientId, groupId, in.email());
        GroupRecipient r = getRecipient(groupId, recipientId);
        String email = EmailValidator.normalize(in.email());
        if (!EmailValidator.isValid(email)) throw ApiException.badRequest("Invalid email");
        r.setEmail(email);
        r.setName(in.name());
        r.setAttributes(in.attributes());
        r.setUpdatedAt(Instant.now());
        try {
            return mongo.save(r);
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("Another recipient in this group already uses this email");
        }
    }

    public void removeRecipient(String groupId, String recipientId) {
        bulkRemove(groupId, List.of(recipientId));
    }

    public long bulkRemove(String groupId, List<String> ids) {
        getOwned(groupId);
        long removed = mongo.remove(Query.query(Criteria.where("groupId").is(groupId).and("_id").in(ids)), GroupRecipient.class).getDeletedCount();
        log.debug("Bulk remove group={} requested={} removed={}", groupId, ids.size(), removed);
        if (removed > 0) incTotal(groupId, -removed);
        audit.log("GROUP_RECIPIENTS_REMOVED", "GROUP", groupId, Map.of("count", removed));
        return removed;
    }

    public BulkResult bulkAddApi(String groupId, BulkRecipientsRequest req) {
        BulkResult r = bulkAdd(groupId, req.recipients(), req.duplicatePolicy() == null ? DuplicatePolicy.SKIP : req.duplicatePolicy());
        audit.log("GROUP_RECIPIENTS_ADDED", "GROUP", groupId, Map.of("added", r.added(), "updated", r.updated(), "duplicates", r.duplicates(), "invalid", r.invalid()));
        return r;
    }

    public BulkResult bulkAdd(String groupId, List<RecipientInput> inputs, DuplicatePolicy policy) {
        getOwned(groupId);
        List<ImportRow> rows = new ArrayList<>();
        long i = 1;
        for (RecipientInput in : inputs) rows.add(new ImportRow(i++, in.email(), in.name(), in.attributes()));
        return addChunk(groupId, rows, policy, new HashSet<>());
    }

    public record ImportRow(long rowNumber, String email, String name, Map<String, String> attributes) {
    }

    /**
     * Inserts one chunk. seenInFile tracks addresses already processed in this import for in-file duplicate detection.
     * Safe against concurrent imports: the unique (groupId,email) index is the final arbiter.
     */
    public BulkResult addChunk(String groupId, List<ImportRow> rows, DuplicatePolicy policy, Set<String> seenInFile) {
        log.debug("Adding chunk to group={} rows={} policy={}", groupId, rows.size(), policy);
        List<RowError> errors = new ArrayList<>();
        Map<String, ImportRow> candidates = new LinkedHashMap<>();
        int invalid = 0, duplicates = 0;
        for (ImportRow r : rows) {
            String email = EmailValidator.normalize(r.email());
            if (!EmailValidator.isValid(email)) {
                invalid++;
                errors.add(new RowError(r.rowNumber(), r.email(), "Invalid email address"));
                continue;
            }
            if (!seenInFile.add(email) || candidates.containsKey(email)) {
                duplicates++;
                errors.add(new RowError(r.rowNumber(), email, "Duplicate within upload"));
                continue;
            }
            candidates.put(email, r);
        }
        if (candidates.isEmpty()) {
            log.debug("Chunk for group={} has no valid new candidates (invalid={}, duplicates={})", groupId, invalid, duplicates);
            return new BulkResult(0, 0, duplicates, invalid, errors);
        }

        Set<String> existing = new HashSet<>();
        Query q = Query.query(Criteria.where("groupId").is(groupId).and("email").in(candidates.keySet()));
        q.fields().include("email");
        mongo.find(q, GroupRecipient.class).forEach(r -> existing.add(r.getEmail()));

        Instant now = Instant.now();
        List<GroupRecipient> toInsert = new ArrayList<>();
        BulkOperations updates = mongo.bulkOps(BulkOperations.BulkMode.UNORDERED, GroupRecipient.class);
        int updated = 0;
        for (var e : candidates.entrySet()) {
            ImportRow r = e.getValue();
            if (existing.contains(e.getKey())) {
                switch (policy) {
                    case SKIP -> {
                        duplicates++;
                        errors.add(new RowError(r.rowNumber(), e.getKey(), "Already in group (skipped)"));
                    }
                    case REJECT -> {
                        duplicates++;
                        errors.add(new RowError(r.rowNumber(), e.getKey(), "Already in group (rejected)"));
                    }
                    case UPDATE -> {
                        updates.updateOne(Query.query(Criteria.where("groupId").is(groupId).and("email").is(e.getKey())),
                                new Update().set("name", r.name()).set("attributes", r.attributes()).set("updatedAt", now));
                        updated++;
                    }
                }
            } else {
                toInsert.add(GroupRecipient.builder().groupId(groupId).email(e.getKey()).name(trim(r.name()))
                        .attributes(r.attributes()).createdAt(now).updatedAt(now).build());
            }
        }
        if (updated > 0) updates.execute();
        int inserted = toInsert.size();
        if (!toInsert.isEmpty()) {
            try {
                mongo.bulkOps(BulkOperations.BulkMode.UNORDERED, GroupRecipient.class).insert(toInsert).execute();
            } catch (org.springframework.data.mongodb.BulkOperationException ex) {
                int dupErrors = (int) ex.getErrors().stream().filter(err -> err.getCode() == 11000).count();
                log.debug("Bulk insert partial failure group={} errors={} duplicateKeyErrors={}", groupId, ex.getErrors().size(), dupErrors);
                inserted -= ex.getErrors().size();
                duplicates += dupErrors;
            } catch (DuplicateKeyException ex) {
                if (ex.getCause() instanceof MongoBulkWriteException mbe) {
                    log.debug("Bulk insert duplicate keys group={} count={}", groupId, mbe.getWriteErrors().size());
                    inserted -= mbe.getWriteErrors().size();
                    duplicates += mbe.getWriteErrors().size();
                } else throw ex;
            }
        }
        if (inserted > 0) incTotal(groupId, inserted);
        log.debug("Chunk result group={} inserted={} updated={} duplicates={} invalid={}", groupId, inserted, updated, duplicates, invalid);
        return new BulkResult(inserted, updated, duplicates, invalid, errors);
    }

    public ValidateListResult validateList(String groupId, List<String> emails) {
        log.debug("Validating {} emails against group={}", emails.size(), groupId);
        getOwned(groupId);
        List<String> valid = new ArrayList<>(), invalid = new ArrayList<>(), dups = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String raw : emails) {
            String e = EmailValidator.normalize(raw);
            if (!EmailValidator.isValid(e)) invalid.add(raw);
            else if (!seen.add(e)) dups.add(e);
            else valid.add(e);
        }
        Query q = Query.query(Criteria.where("groupId").is(groupId).and("email").in(valid));
        q.fields().include("email");
        List<String> already = mongo.find(q, GroupRecipient.class).stream().map(GroupRecipient::getEmail).toList();
        return new ValidateListResult(valid, invalid, dups, already);
    }

    private void incTotal(String groupId, long delta) {
        mongo.updateFirst(Query.query(Criteria.where("_id").is(groupId)), new Update().inc("totalRecipients", delta), RecipientGroup.class);
    }

    private static String trim(String s) {
        return s == null ? null : s.trim();
    }
}
