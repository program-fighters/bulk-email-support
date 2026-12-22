package com.bulkEmail.db.models;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document("password_reset_tokens")
public class PasswordResetToken {
    @Id
    private String id;
    @Indexed(unique = true)
    private String tokenHash;
    private String userId;
    private boolean used;
    @Indexed(expireAfter = "0s")
    private Instant expiresAt;
}
