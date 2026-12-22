package com.bulkEmail.db.models;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document("audit_logs")
@CompoundIndexes({
        @CompoundIndex(name = "user_ts", def = "{'userId': 1, 'timestamp': -1}"),
        @CompoundIndex(name = "entity_ts", def = "{'entityType': 1, 'entityId': 1, 'timestamp': -1}")
})
public class AuditLog {
    @Id
    private String id;
    private String userId;
    @Indexed
    private String action;
    private String entityType;
    private String entityId;
    @Indexed(expireAfter = "400d")
    private Instant timestamp;
    private Map<String, Object> metadata;
    private String correlationId;
}
