package com.bulkEmail.db.models;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** Denylist for logged-out access tokens (keyed by jti). TTL removes entries after natural expiry. */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Document("revoked_access_tokens")
public class RevokedAccessToken {
    @Id
    private String jti;
    @Indexed(expireAfter = "0s")
    private Instant expiresAt;
}
