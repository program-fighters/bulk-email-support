package com.bulkEmail.db.models;

import com.bulkEmail.web.dto.AttachmentMeta;
import com.bulkEmail.common.enums.TemplateType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.index.TextIndexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
@Document("email_templates")
public class EmailTemplate {
    @Id
    private String id;
    @TextIndexed
    private String templateName;
    @Indexed(unique = true)
    private String templateCode;
    private TemplateType templateType;
    private String subject;
    private String htmlBody;
    private String plainTextBody;
    private String headerId;
    private String footerId;
    private Set<String> placeholders;
    @Builder.Default
    private List<AttachmentMeta> attachmentMetadata = new ArrayList<>();
    /** Empty = all MAILERs may use. Otherwise list of MAILER user IDs permitted to execute. */
    private Set<String> allowedUserIds;
    @Indexed
    private boolean active;
    private boolean deleted;
    /** Business version incremented on every content change (also used for optimistic locking semantics). */
    private int version;
    @CreatedBy
    private String createdBy;
    @LastModifiedBy
    private String updatedBy;
    @CreatedDate
    private Instant createdAt;
    @LastModifiedDate
    private Instant updatedAt;
}
