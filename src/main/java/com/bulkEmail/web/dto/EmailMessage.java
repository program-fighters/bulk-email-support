package com.bulkEmail.web.dto;

import java.util.List;

/**
 * @param idempotencyKey stable per recipient execution; passed to providers that support dedupe
 *                       (e.g. as Message-ID / custom header) so ambiguous retries can be detected.
 */
public record EmailMessage(String to, String toName, String subject, String htmlBody, String textBody,
                           List<Attachment> attachments, String idempotencyKey) {

    public record Attachment(String filename, String contentType, byte[] content) {
    }
}
