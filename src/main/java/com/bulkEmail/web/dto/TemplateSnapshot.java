package com.bulkEmail.web.dto;

import com.bulkEmail.common.enums.TemplateType;

import java.util.List;
import java.util.Set;

/**
 * Frozen content captured when a job is created. Header/footer HTML is copied, so later edits
 * to common components or the template never alter what an existing job sends.
 */
public record TemplateSnapshot(String templateId, String templateCode, int templateVersion, TemplateType type,
                               String subject, String htmlBody, String plainTextBody,
                               String headerId, Integer headerVersion, String headerHtml,
                               String footerId, Integer footerVersion, String footerHtml,
                               Set<String> placeholders, List<AttachmentMeta> attachments) {
}
