package com.bulkEmail.service;

import com.bulkEmail.common.exceptions.ApiException;
import com.bulkEmail.config.AppProperties;
import com.bulkEmail.web.dto.AttachmentMeta;
import com.bulkEmail.middleWare.FileScanner;
import com.bulkEmail.db.models.TemplateAttachment;
import com.bulkEmail.web.dto.EmailMessage;
import com.bulkEmail.security.SecurityUtils;
import com.bulkEmail.db.repos.TemplateAttachmentRepository;
import com.mongodb.client.gridfs.model.GridFSFile;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.gridfs.GridFsTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
@RequiredArgsConstructor
public class AttachmentService {
    private static final Map<String, String> CONTENT_TYPES = Map.ofEntries(
            Map.entry("pdf", "application/pdf"),
            Map.entry("doc", "application/msword"),
            Map.entry("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry("xls", "application/vnd.ms-excel"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("csv", "text/csv"),
            Map.entry("txt", "text/plain"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"));

    private final GridFsTemplate gridFs;
    private final TemplateAttachmentRepository repo;
    private final AppProperties props;
    private final FileScanner scanner;
    private final AuditService audit;
    /** Bounded per-instance cache so a 10k job doesn't re-read the same attachment from GridFS 10k times. */
    private final Map<String, byte[]> cache = new ConcurrentHashMap<>();
    private static final long CACHE_MAX_BYTES = 64L * 1024 * 1024;

    public TemplateAttachment store(String templateId, MultipartFile file, long existingTotal) {
        log.debug("Storing attachment for template={} file={} size={} existingTotal={}", templateId,
                file == null ? null : file.getOriginalFilename(), file == null ? 0 : file.getSize(), existingTotal);
        if (file == null || file.isEmpty()) throw ApiException.badRequest("File is required");
        String original = sanitizeFilename(file.getOriginalFilename());
        String ext = extension(original);
        if (!props.attachments().allowedExtensions().contains(ext) || !CONTENT_TYPES.containsKey(ext)) {
            throw ApiException.badRequest("File type ." + ext + " is not allowed");
        }
        if (file.getSize() > props.attachments().maxSizeBytes()) {
            throw ApiException.badRequest("File exceeds maximum size of " + props.attachments().maxSizeBytes() + " bytes");
        }
        if (existingTotal + file.getSize() > props.attachments().maxTotalSizeBytes()) {
            throw ApiException.badRequest("Total attachment size per template exceeded");
        }
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw ApiException.badRequest("Could not read upload");
        }
        String scan = scanner.scan(ext, content);
        String stored = UUID.randomUUID() + "." + ext;
        String contentType = CONTENT_TYPES.get(ext);
        ObjectId fileId = gridFs.store(new ByteArrayInputStream(content), stored, contentType,
                new Document("templateId", templateId));
        log.debug("Attachment content stored in GridFS id={} stored={} contentType={}", fileId, stored, contentType);
        TemplateAttachment a = TemplateAttachment.builder()
                .templateId(templateId)
                .originalFilename(original)
                .storedFilename(stored)
                .storageId(fileId.toHexString())
                .contentType(contentType)
                .sizeBytes(content.length)
                .sha256(sha256(content))
                .scanStatus(scan)
                .uploadedBy(SecurityUtils.currentUserIdOrNull())
                .uploadedAt(Instant.now())
                .build();
        a = repo.save(a);
        log.debug("Attachment saved id={} template={} filename={} size={}", a.getId(), templateId, original, content.length);
        audit.log("TEMPLATE_ATTACHMENT_UPLOADED", "TEMPLATE", templateId, Map.of("attachmentId", a.getId(), "filename", original, "size", content.length));
        return a;
    }

    public List<TemplateAttachment> list(String templateId) {
        return repo.findByTemplateIdAndDeletedFalse(templateId);
    }

    public TemplateAttachment get(String templateId, String attachmentId) {
        return repo.findByIdAndTemplateId(attachmentId, templateId).filter(a -> !a.isDeleted())
                .orElseThrow(() -> ApiException.notFound("Attachment", attachmentId));
    }

    public void softDelete(String templateId, String attachmentId) {
        log.debug("Soft-deleting attachment={} template={}", attachmentId, templateId);
        TemplateAttachment a = get(templateId, attachmentId);
        a.setDeleted(true);
        repo.save(a);
        audit.log("TEMPLATE_ATTACHMENT_DELETED", "TEMPLATE", templateId, Map.of("attachmentId", attachmentId));
    }

    public InputStream openStream(TemplateAttachment a) {
        log.debug("Opening GridFS stream attachment={} storageId={}", a.getId(), a.getStorageId());
        GridFSFile f = gridFs.findOne(Query.query(Criteria.where("_id").is(new ObjectId(a.getStorageId()))));
        if (f == null) throw ApiException.notFound("Attachment content", a.getId());
        try {
            return gridFs.getResource(f).getInputStream();
        } catch (IOException e) {
            throw new IllegalStateException("Attachment read failed", e);
        }
    }

    /** Loads attachment bytes for sending (soft-deleted ones included: snapshots must remain sendable). */
    public List<EmailMessage.Attachment> loadForSending(List<AttachmentMeta> metas) {
        List<EmailMessage.Attachment> out = new ArrayList<>();
        if (metas == null) return out;
        for (AttachmentMeta m : metas) {
            byte[] bytes = cache.get(m.attachmentId());
            if (bytes == null) {
                log.debug("Attachment cache miss id={}; loading from GridFS", m.attachmentId());
                TemplateAttachment a = repo.findById(m.attachmentId())
                        .orElseThrow(() -> new IllegalStateException("Attachment missing: " + m.attachmentId()));
                try (InputStream in = openStream(a)) {
                    bytes = in.readAllBytes();
                } catch (IOException e) {
                    throw new IllegalStateException("Attachment read failed", e);
                }
                long cached = cache.values().stream().mapToLong(b -> b.length).sum();
                if (cached + bytes.length > CACHE_MAX_BYTES) {
                    log.debug("Attachment cache full ({} bytes); clearing", cached);
                    cache.clear();
                }
                cache.put(m.attachmentId(), bytes);
            } else {
                log.trace("Attachment cache hit id={}", m.attachmentId());
            }
            out.add(new EmailMessage.Attachment(m.originalFilename(), m.contentType(), bytes));
        }
        log.debug("Loaded {} attachments for sending", out.size());
        return out;
    }

    static String sanitizeFilename(String name) {
        if (name == null || name.isBlank()) throw ApiException.badRequest("Filename is required");
        String base = name.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1);
        base = base.replaceAll("[^A-Za-z0-9._ -]", "_").trim();
        if (base.isEmpty() || base.startsWith(".")) throw ApiException.badRequest("Invalid filename");
        return base.length() > 150 ? base.substring(base.length() - 150) : base;
    }

    static String extension(String name) {
        int i = name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase(Locale.ROOT);
    }

    private static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}

