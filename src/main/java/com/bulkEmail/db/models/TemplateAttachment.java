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
@Document("email_template_attachments")
public class TemplateAttachment {
    @Id
    private String id;
    @Indexed
    private String templateId;
    private String originalFilename;
    @Indexed(unique = true)
    private String storedFilename;
    private String storageId;
    private String contentType;
    private long sizeBytes;
    private String sha256;
    private String scanStatus;
    /** Soft-deleted attachments stay in storage so historical job snapshots can still send them. */
    private boolean deleted;
    private String uploadedBy;
    private Instant uploadedAt;
}
