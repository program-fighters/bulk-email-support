package com.bulkEmail.service;

import com.bulkEmail.db.models.RefreshToken;
import com.bulkEmail.db.models.RevokedAccessToken;
import com.bulkEmail.common.exceptions.ApiException;
import com.bulkEmail.config.AppProperties;
import com.bulkEmail.db.models.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
@RequiredArgsConstructor
public class TokenService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final MongoTemplate mongo;
    private final AppProperties props;
    /** Small per-instance cache of "tokens issued before X are invalid" per user (from revokeAll). */
    private final ConcurrentHashMap<String, Instant> userRevokedBefore = new ConcurrentHashMap<>();

    public record RotatedRefresh(String rawToken, String userId) {
    }

    public String newOpaqueToken() {
        byte[] b = new byte[48];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    public static String sha256(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public String issueRefreshToken(User user, String familyId) {
        String raw = newOpaqueToken();
        mongo.insert(RefreshToken.builder()
                .tokenHash(sha256(raw))
                .userId(user.getId())
                .familyId(familyId == null ? UUID.randomUUID().toString() : familyId)
                .createdAt(Instant.now())
                .expiresAt(Instant.now().plus(props.jwt().refreshTokenTtl()))
                .build());
        log.debug("Refresh token issued user={} newFamily={}", user.getId(), familyId == null);
        return raw;
    }

    /**
     * Atomically consumes the presented refresh token. If an already-revoked token is replayed the
     * whole token family is revoked (refresh-token reuse detection).
     */
    public RefreshToken consumeRefreshToken(String raw) {
        String hash = sha256(raw);
        RefreshToken token = mongo.findAndModify(
                Query.query(Criteria.where("tokenHash").is(hash).and("revoked").is(false).and("expiresAt").gt(Instant.now())),
                new Update().set("revoked", true),
                FindAndModifyOptions.options().returnNew(false),
                RefreshToken.class);
        if (token == null) {
            RefreshToken reused = mongo.findOne(Query.query(Criteria.where("tokenHash").is(hash)), RefreshToken.class);
            if (reused != null) {
                log.debug("Refresh token reuse detected user={} family={}; revoking family", reused.getUserId(), reused.getFamilyId());
                mongo.updateMulti(Query.query(Criteria.where("familyId").is(reused.getFamilyId())),
                        new Update().set("revoked", true), RefreshToken.class);
            } else {
                log.debug("Refresh token unknown or expired");
            }
            throw ApiException.unauthorized("Invalid or expired refresh token");
        }
        log.debug("Refresh token consumed user={} family={}", token.getUserId(), token.getFamilyId());
        return token;
    }

    public void revokeRefreshToken(String raw) {
        var res = mongo.updateFirst(Query.query(Criteria.where("tokenHash").is(sha256(raw))),
                new Update().set("revoked", true), RefreshToken.class);
        log.debug("Refresh token revoke matched={}", res.getMatchedCount());
    }

    public void revokeAccessToken(String jti, Instant expiresAt) {
        log.debug("Revoking access token jti={} until={}", jti, expiresAt);
        mongo.save(new RevokedAccessToken(jti, expiresAt));
    }

    public void revokeAllForUser(String userId) {
        var res = mongo.updateMulti(Query.query(Criteria.where("userId").is(userId).and("revoked").is(false)),
                new Update().set("revoked", true), RefreshToken.class);
        log.debug("Revoking all tokens for user={} (refresh tokens revoked={})", userId, res.getModifiedCount());
        Instant now = Instant.now();
        mongo.upsert(Query.query(Criteria.where("_id").is(userId)),
                new Update().set("revokedBefore", now).set("expiresAt", now.plus(props.jwt().accessTokenTtl())),
                "user_token_revocations");
        userRevokedBefore.put(userId, now);
    }

    public boolean isAccessTokenRevoked(String jti, String userId, Instant issuedAt) {
        Instant before = userRevokedBefore.get(userId);
        if (before == null) {
            var doc = mongo.findById(userId, org.bson.Document.class, "user_token_revocations");
            if (doc != null && doc.get("revokedBefore") instanceof java.util.Date d) {
                before = d.toInstant();
                userRevokedBefore.put(userId, before);
            }
        }
        if (before != null && issuedAt != null && !issuedAt.isAfter(before)) {
            log.debug("Access token rejected user={} jti={}: issued {} before revocation {}", userId, jti, issuedAt, before);
            return true;
        }
        boolean revoked = jti != null && mongo.exists(Query.query(Criteria.where("_id").is(jti)), RevokedAccessToken.class);
        if (revoked) log.debug("Access token jti={} is revoked", jti);
        return revoked;
    }
}
