package com.bulkEmail.service;

import com.bulkEmail.common.enums.TemplateType;
import com.bulkEmail.common.utils.HtmlSanitizer;
import com.bulkEmail.db.models.EmailTemplate;
import com.bulkEmail.db.models.EmailTemplateVersion;
import com.bulkEmail.middleWare.PlaceholderEngine;
import com.bulkEmail.common.exceptions.ApiException;
import com.bulkEmail.db.models.TemplateAttachment;
import com.bulkEmail.web.dto.TemplateComponent;
import com.bulkEmail.middleWare.TemplateRenderer;
import com.bulkEmail.web.dto.AttachmentMeta;
import com.bulkEmail.web.dto.PageResponse;
import com.bulkEmail.web.dto.EmailMessage;
import com.bulkEmail.middleWare.utility.emailProviders.impl.ThrottledEmailSender;
import com.bulkEmail.security.AuthUser;
import com.bulkEmail.security.SecurityUtils;
import com.bulkEmail.service.ComponentService.Kind;
import com.bulkEmail.web.dto.TemplateDtos.PlaceholderValidation;
import com.bulkEmail.web.dto.TemplateDtos.RenderedPreview;
import com.bulkEmail.web.dto.TemplateDtos.TemplateRequest;
import com.bulkEmail.db.repos.EmailTemplateRepository;
import com.bulkEmail.db.repos.EmailTemplateVersionRepository;
import com.bulkEmail.web.dto.TemplateSnapshot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class TemplateService {
    private final EmailTemplateRepository repo;
    private final EmailTemplateVersionRepository versionRepo;
    private final ComponentService components;
    private final AttachmentService attachments;
    private final PlaceholderEngine engine;
    private final TemplateRenderer renderer;
    private final ThrottledEmailSender sender;
    private final AuditService audit;

    public EmailTemplate create(TemplateRequest req) {
        log.debug("Creating template code={} name={} type={}", req.templateCode(), req.templateName(), req.templateType());
        if (repo.existsByTemplateCode(req.templateCode())) {
            log.debug("Template create conflict: code={} exists", req.templateCode());
            throw ApiException.conflict("Template code already exists");
        }
        EmailTemplate t = EmailTemplate.builder().templateCode(req.templateCode()).version(0).build();
        apply(t, req);
        t.setActive(req.active() == null || req.active());
        t = repo.save(t);
        snapshotVersion(t, "CREATED");
        log.debug("Template created id={} code={} version={} placeholders={}", t.getId(), t.getTemplateCode(), t.getVersion(), t.getPlaceholders());
        audit.log("TEMPLATE_CREATED", "TEMPLATE", t.getId(), Map.of("code", t.getTemplateCode(), "version", t.getVersion()));
        return t;
    }

    public EmailTemplate update(String id, TemplateRequest req) {
        log.debug("Updating template id={} code={}", id, req.templateCode());
        EmailTemplate t = get(id);
        if (!t.getTemplateCode().equals(req.templateCode())) {
            throw ApiException.badRequest("templateCode cannot be changed");
        }
        apply(t, req);
        if (req.active() != null) t.setActive(req.active());
        t = repo.save(t);
        snapshotVersion(t, "UPDATED");
        log.debug("Template id={} updated to version={}", id, t.getVersion());
        audit.log("TEMPLATE_UPDATED", "TEMPLATE", id, Map.of("version", t.getVersion()));
        return t;
    }

    private void apply(EmailTemplate t, TemplateRequest req) {
        HtmlSanitizer.assertSafe("htmlBody", req.htmlBody());
        Set<String> malformed = engine.malformed(req.subject(), req.htmlBody(), req.plainTextBody());
        if (!malformed.isEmpty()) throw ApiException.badRequest("Malformed placeholders: " + malformed);
        String headerId = blankToNull(req.headerId());
        String footerId = blankToNull(req.footerId());
        if (req.templateType() == TemplateType.HTML) {
            if (headerId != null) components.requireActive(Kind.HEADER, headerId);
            if (footerId != null) components.requireActive(Kind.FOOTER, footerId);
        }
        t.setTemplateName(req.templateName().trim());
        t.setTemplateType(req.templateType());
        t.setSubject(req.subject());
        t.setHtmlBody(req.templateType() == TemplateType.HTML ? req.htmlBody() : null);
        t.setPlainTextBody(req.plainTextBody());
        t.setHeaderId(req.templateType() == TemplateType.HTML ? headerId : null);
        t.setFooterId(req.templateType() == TemplateType.HTML ? footerId : null);
        t.setAllowedUserIds(req.allowedUserIds());
        t.setPlaceholders(engine.extract(req.subject(), t.getHtmlBody(), t.getPlainTextBody()));
        t.setVersion(t.getVersion() + 1);
    }

    private void snapshotVersion(EmailTemplate t, String changeType) {
        log.debug("Saving template version snapshot id={} version={} change={}", t.getId(), t.getVersion(), changeType);
        versionRepo.save(EmailTemplateVersion.builder()
                .templateId(t.getId()).version(t.getVersion()).templateCode(t.getTemplateCode())
                .templateName(t.getTemplateName()).templateType(t.getTemplateType()).subject(t.getSubject())
                .htmlBody(t.getHtmlBody()).plainTextBody(t.getPlainTextBody())
                .headerId(t.getHeaderId()).footerId(t.getFooterId()).placeholders(t.getPlaceholders())
                .attachmentMetadata(List.copyOf(t.getAttachmentMetadata()))
                .changedBy(SecurityUtils.currentUserIdOrNull()).changedAt(Instant.now()).changeType(changeType)
                .build());
    }

    /** Soft delete; historical jobs keep their snapshot. */
    public void delete(String id) {
        log.debug("Soft-deleting template id={}", id);
        EmailTemplate t = get(id);
        t.setDeleted(true);
        t.setActive(false);
        t.setTemplateCode(t.getTemplateCode() + "__DELETED_" + UUID.randomUUID().toString().substring(0, 8));
        repo.save(t);
        audit.log("TEMPLATE_DELETED", "TEMPLATE", id, Map.of());
    }

    public EmailTemplate setActive(String id, boolean active) {
        log.debug("Setting template id={} active={}", id, active);
        EmailTemplate t = get(id);
        t.setActive(active);
        t = repo.save(t);
        audit.log(active ? "TEMPLATE_ACTIVATED" : "TEMPLATE_DEACTIVATED", "TEMPLATE", id, Map.of());
        return t;
    }

    public EmailTemplate get(String id) {
        return repo.findById(id).filter(t -> !t.isDeleted()).orElseThrow(() -> ApiException.notFound("Template", id));
    }

    /** Admin sees all; MAILER sees only active templates they are permitted to use. */
    public EmailTemplate getVisible(String id) {
        EmailTemplate t = get(id);
        assertUsable(t, SecurityUtils.currentUser());
        return t;
    }

    public EmailTemplate getByCode(String code) {
        EmailTemplate t = repo.findByTemplateCodeAndDeletedFalse(code).orElseThrow(() -> ApiException.notFound("Template", code));
        assertUsable(t, SecurityUtils.currentUser());
        return t;
    }

    public void assertUsable(EmailTemplate t, AuthUser user) {
        if (user.isAdmin()) return;
        boolean permitted = t.getAllowedUserIds() == null || t.getAllowedUserIds().isEmpty() || t.getAllowedUserIds().contains(user.id());
        if (!t.isActive() || !permitted) {
            log.debug("Template id={} not usable by user={} (active={}, permitted={})", t.getId(), user.id(), t.isActive(), permitted);
            throw ApiException.notFound("Template", t.getId());
        }
    }

    public PageResponse<EmailTemplate> search(String q, Pageable pageable) {
        String regex = q == null || q.isBlank() ? ".*" : Pattern.quote(q.trim());
        AuthUser u = SecurityUtils.currentUser();
        var page = u.isAdmin() ? repo.search(regex, pageable) : repo.searchForMailer(regex, u.id(), pageable);
        return PageResponse.of(page);
    }

    public List<EmailTemplateVersion> versions(String id) {
        get(id);
        return versionRepo.findByTemplateIdOrderByVersionDesc(id);
    }

    /** Freezes template + header/footer content for a job (see TemplateSnapshot). */
    public TemplateSnapshot snapshot(EmailTemplate t) {
        TemplateComponent header = t.getHeaderId() == null ? null : components.requireActive(Kind.HEADER, t.getHeaderId());
        TemplateComponent footer = t.getFooterId() == null ? null : components.requireActive(Kind.FOOTER, t.getFooterId());
        Set<String> placeholders = new java.util.LinkedHashSet<>(t.getPlaceholders());
        if (header != null) placeholders.addAll(engine.extract(header.getHtml()));
        if (footer != null) placeholders.addAll(engine.extract(footer.getHtml()));
        log.debug("Template snapshot id={} v{} header={} footer={} placeholders={} attachments={}", t.getId(), t.getVersion(),
                t.getHeaderId(), t.getFooterId(), placeholders, t.getAttachmentMetadata().size());
        return new TemplateSnapshot(t.getId(), t.getTemplateCode(), t.getVersion(), t.getTemplateType(),
                t.getSubject(), t.getHtmlBody(), t.getPlainTextBody(),
                t.getHeaderId(), header == null ? null : header.getVersion(), header == null ? null : header.getHtml(),
                t.getFooterId(), footer == null ? null : footer.getVersion(), footer == null ? null : footer.getHtml(),
                placeholders, List.copyOf(t.getAttachmentMetadata()));
    }

    public PlaceholderValidation validate(String id, Map<String, String> data) {
        EmailTemplate t = getVisible(id);
        TemplateSnapshot s = snapshot(t);
        Map<String, String> d = data == null ? Map.of() : data;
        Set<String> missing = engine.missing(s.placeholders(), d);
        Set<String> malformed = engine.malformed(t.getSubject(), t.getHtmlBody(), t.getPlainTextBody());
        return new PlaceholderValidation(s.placeholders(), missing, malformed, missing.isEmpty() && malformed.isEmpty());
    }

    public RenderedPreview preview(String id, Map<String, String> data) {
        log.debug("Preview template id={} dataKeys={}", id, data == null ? null : data.keySet());
        EmailTemplate t = getVisible(id);
        TemplateSnapshot s = snapshot(t);
        Map<String, String> d = new HashMap<>();
        s.placeholders().forEach(p -> d.put(p, "[" + p + "]"));
        if (data != null) d.putAll(data);
        return renderer.render(s, d);
    }

    public String testSend(String id, String to, Map<String, String> data) {
        log.debug("Test send template id={} to={}", id, to);
        EmailTemplate t = getVisible(id);
        TemplateSnapshot s = snapshot(t);
        Map<String, String> d = data == null ? Map.of() : data;
        Set<String> missing = engine.missing(s.placeholders(), d);
        if (!missing.isEmpty()) {
            log.debug("Test send rejected template id={}: missing placeholders {}", id, missing);
            throw ApiException.badRequest("Missing placeholder values: " + missing);
        }
        RenderedPreview r = renderer.render(s, d);
        String key = "test-" + UUID.randomUUID();
        log.debug("Test send dispatching via {} to={} subject='[TEST] {}' key={}", sender.providerName(), to, r.subject(), key);
        var res = sender.send(new EmailMessage(to, null, "[TEST] " + r.subject(), r.html(), r.text(),
                attachments.loadForSending(s.attachments()), key));
        log.debug("Test send OK template id={} to={} providerMessageId={}", id, to, res.providerMessageId());
        audit.log("TEMPLATE_TEST_SENT", "TEMPLATE", id, Map.of("to", to));
        return res.providerMessageId();
    }

    public TemplateAttachment addAttachment(String templateId, MultipartFile file) {
        log.debug("Adding attachment to template id={} file={}", templateId, file == null ? null : file.getOriginalFilename());
        EmailTemplate t = get(templateId);
        long total = t.getAttachmentMetadata().stream().mapToLong(AttachmentMeta::sizeBytes).sum();
        TemplateAttachment a = attachments.store(templateId, file, total);
        t.getAttachmentMetadata().add(new AttachmentMeta(a.getId(), a.getOriginalFilename(), a.getContentType(), a.getSizeBytes(), a.getSha256()));
        t.setVersion(t.getVersion() + 1);
        repo.save(t);
        snapshotVersion(t, "ATTACHMENT_ADDED");
        return a;
    }

    public void removeAttachment(String templateId, String attachmentId) {
        log.debug("Removing attachment={} from template id={}", attachmentId, templateId);
        EmailTemplate t = get(templateId);
        attachments.softDelete(templateId, attachmentId);
        t.getAttachmentMetadata().removeIf(m -> m.attachmentId().equals(attachmentId));
        t.setVersion(t.getVersion() + 1);
        repo.save(t);
        snapshotVersion(t, "ATTACHMENT_REMOVED");
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
