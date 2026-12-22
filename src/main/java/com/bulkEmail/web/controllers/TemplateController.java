package com.bulkEmail.web.controllers;

import com.bulkEmail.db.models.EmailTemplate;
import com.bulkEmail.db.models.EmailTemplateVersion;
import com.bulkEmail.service.AttachmentService;
import com.bulkEmail.db.models.TemplateAttachment;
import com.bulkEmail.service.TemplateService;
import com.bulkEmail.web.dto.ApiResponse;
import com.bulkEmail.web.dto.PageResponse;
import com.bulkEmail.web.dto.TemplateDtos.*;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@Tag(name = "Templates")
@RestController
@RequestMapping("/api/v1/templates")
@RequiredArgsConstructor
public class TemplateController {
    private final TemplateService service;
    private final AttachmentService attachmentService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('SYSTEM_ADMIN')")
    public ApiResponse<EmailTemplate> create(@Valid @RequestBody TemplateRequest req) {
        return ApiResponse.ok("Template created", service.create(req));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('SYSTEM_ADMIN')")
    public ApiResponse<EmailTemplate> update(@PathVariable String id, @Valid @RequestBody TemplateRequest req) {
        return ApiResponse.ok("Template updated", service.update(id, req));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('SYSTEM_ADMIN')")
    public ApiResponse<Void> delete(@PathVariable String id) {
        service.delete(id);
        return ApiResponse.ok("Template deleted", null);
    }

    @PostMapping("/{id}/activate")
    @PreAuthorize("hasRole('SYSTEM_ADMIN')")
    public ApiResponse<EmailTemplate> activate(@PathVariable String id) {
        return ApiResponse.ok(service.setActive(id, true));
    }

    @PostMapping("/{id}/deactivate")
    @PreAuthorize("hasRole('SYSTEM_ADMIN')")
    public ApiResponse<EmailTemplate> deactivate(@PathVariable String id) {
        return ApiResponse.ok(service.setActive(id, false));
    }

    @GetMapping
    public ApiResponse<PageResponse<EmailTemplate>> list(@RequestParam(required = false) String q,
                                                         @RequestParam(defaultValue = "0") int page,
                                                         @RequestParam(defaultValue = "20") int size,
                                                         @RequestParam(defaultValue = "updatedAt") String sort,
                                                         @RequestParam(defaultValue = "DESC") Sort.Direction dir) {
        return ApiResponse.ok(service.search(q, PageRequest.of(page, Math.min(size, 200), Sort.by(dir, safeSort(sort)))));
    }

    @GetMapping("/{id}")
    public ApiResponse<EmailTemplate> get(@PathVariable String id) {
        return ApiResponse.ok(service.getVisible(id));
    }

    @GetMapping("/code/{code}")
    public ApiResponse<EmailTemplate> byCode(@PathVariable String code) {
        return ApiResponse.ok(service.getByCode(code));
    }

    @GetMapping("/{id}/versions")
    @PreAuthorize("hasRole('SYSTEM_ADMIN')")
    public ApiResponse<List<EmailTemplateVersion>> versions(@PathVariable String id) {
        return ApiResponse.ok(service.versions(id));
    }

    @PostMapping("/{id}/preview")
    public ApiResponse<RenderedPreview> preview(@PathVariable String id, @RequestBody(required = false) PreviewRequest req) {
        return ApiResponse.ok(service.preview(id, req == null ? null : req.data()));
    }

    @PostMapping("/{id}/validate-placeholders")
    public ApiResponse<PlaceholderValidation> validate(@PathVariable String id, @RequestBody(required = false) ValidatePlaceholdersRequest req) {
        return ApiResponse.ok(service.validate(id, req == null ? null : req.data()));
    }

    @PostMapping("/{id}/test-send")
    @PreAuthorize("hasRole('SYSTEM_ADMIN')")
    public ApiResponse<Map<String, String>> testSend(@PathVariable String id, @Valid @RequestBody TestSendRequest req) {
        return ApiResponse.ok("Test email sent", Map.of("providerMessageId", String.valueOf(service.testSend(id, req.toEmail(), req.data()))));
    }

    @PostMapping(value = "/{id}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('SYSTEM_ADMIN')")
    public ApiResponse<TemplateAttachment> upload(@PathVariable String id, @RequestPart("file") MultipartFile file) {
        return ApiResponse.ok("Attachment uploaded", service.addAttachment(id, file));
    }

    @GetMapping("/{id}/attachments")
    public ApiResponse<List<TemplateAttachment>> listAttachments(@PathVariable String id) {
        service.getVisible(id);
        return ApiResponse.ok(attachmentService.list(id));
    }

    @GetMapping("/{id}/attachments/{attachmentId}")
    public ResponseEntity<InputStreamResource> download(@PathVariable String id, @PathVariable String attachmentId) {
        service.getVisible(id);
        TemplateAttachment a = attachmentService.get(id, attachmentId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(a.getOriginalFilename(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(a.getSizeBytes())
                .body(new InputStreamResource(attachmentService.openStream(a)));
    }

    @DeleteMapping("/{id}/attachments/{attachmentId}")
    @PreAuthorize("hasRole('SYSTEM_ADMIN')")
    public ApiResponse<Void> deleteAttachment(@PathVariable String id, @PathVariable String attachmentId) {
        service.removeAttachment(id, attachmentId);
        return ApiResponse.ok("Attachment deleted", null);
    }

    private static String safeSort(String s) {
        return List.of("templateName", "templateCode", "createdAt", "updatedAt").contains(s) ? s : "updatedAt";
    }
}
