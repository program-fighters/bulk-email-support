package com.bulkEmail.db.models;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document("group_recipients")
@CompoundIndexes({
        @CompoundIndex(name = "group_email_uq", def = "{'groupId': 1, 'email': 1}", unique = true),
        @CompoundIndex(name = "group_id_sort", def = "{'groupId': 1, '_id': 1}")
})
public class GroupRecipient {
    @Id
    private String id;
    private String groupId;
    /** Normalised (trimmed, lower-cased) address. */
    private String email;
    private String name;
    private Map<String, String> attributes;
    private Instant createdAt;
    private Instant updatedAt;
}
