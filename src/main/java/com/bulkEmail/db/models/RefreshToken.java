package com.bulkEmail.db.models;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** Only the SHA-256 hash of the refresh token is stored. Rotated on each use; family-based reuse detection. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document("refresh_tokens")
public class RefreshToken {
    @Id
    private String id;
    @Indexed(unique = true)
    private String tokenHash;
    @Indexed
    private String userId;
    private String familyId;
    private boolean revoked;
    private String replacedBy;
    private Instant createdAt;
    @Indexed(expireAfter = "0s")
    private Instant expiresAt;
}
