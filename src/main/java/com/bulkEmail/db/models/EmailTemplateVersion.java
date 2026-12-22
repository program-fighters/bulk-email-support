package com.bulkEmail.db.models;

import com.bulkEmail.web.dto.AttachmentMeta;
import com.bulkEmail.common.enums.TemplateType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/** Immutable snapshot of each template version, used for history and job content reproducibility. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document("email_template_versions")
@CompoundIndex(name = "tpl_ver_uq", def = "{'templateId': 1, 'version': 1}", unique = true)
public class EmailTemplateVersion {
    @Id
    private String id;
    private String templateId;
    private int version;
    private String templateCode;
    private String templateName;
    private TemplateType templateType;
    private String subject;
    private String htmlBody;
    private String plainTextBody;
    private String headerId;
    private String footerId;
    private Set<String> placeholders;
    private List<AttachmentMeta> attachmentMetadata;
    private String changedBy;
    private Instant changedAt;
    private String changeType;
}
