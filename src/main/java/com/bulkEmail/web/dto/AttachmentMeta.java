package com.bulkEmail.web.dto;

/** Lightweight attachment reference embedded in templates and snapshots; content lives in GridFS. */
public record AttachmentMeta(String attachmentId, String originalFilename, String contentType, long sizeBytes, String sha256) {
}
