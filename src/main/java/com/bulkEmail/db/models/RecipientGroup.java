package com.bulkEmail.db.models;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document("recipient_groups")
@CompoundIndex(name = "owner_name_uq", def = "{'ownerId': 1, 'groupNameLower': 1}", unique = true,
        partialFilter = "{ 'deleted': false }")
public class RecipientGroup {
    @Id
    private String id;
    private String groupName;
    private String groupNameLower;
    private String description;
    @CreatedBy
    private String createdBy;
    private String ownerId;
    /** Maintained with atomic $inc on add/remove; reconcilable via count endpoint. */
    private long totalRecipients;
    private boolean active;
    private boolean deleted;
    @CreatedDate
    private Instant createdAt;
    @LastModifiedDate
    private Instant updatedAt;
}
