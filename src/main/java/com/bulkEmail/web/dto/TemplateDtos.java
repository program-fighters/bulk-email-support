package com.bulkEmail.web.dto;

import com.bulkEmail.common.enums.TemplateType;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;
import java.util.Set;

public final class TemplateDtos {
    private TemplateDtos() {
    }

    public record TemplateRequest(
            @NotBlank @Size(max = 150) String templateName,
            @NotBlank @Pattern(regexp = "^[A-Z0-9_]{3,50}$", message = "templateCode must be 3-50 chars of A-Z, 0-9, _") String templateCode,
            @NotNull TemplateType templateType,
            @NotBlank @Size(max = 300) String subject,
            @Size(max = 500_000) String htmlBody,
            @Size(max = 200_000) String plainTextBody,
            String headerId,
            String footerId,
            Set<String> allowedUserIds,
            Boolean active) {

        @AssertTrue(message = "HTML templates require htmlBody; PLAIN_TEXT templates require plainTextBody and must not set header/footer")
        public boolean isContentValid() {
            if (templateType == null) return true;
            return switch (templateType) {
                case HTML -> htmlBody != null && !htmlBody.isBlank();
                case PLAIN_TEXT -> plainTextBody != null && !plainTextBody.isBlank()
                        && (headerId == null || headerId.isBlank()) && (footerId == null || footerId.isBlank());
            };
        }
    }

    public record PreviewRequest(Map<String, String> data) {
    }

    public record TestSendRequest(@NotBlank @Email String toEmail, Map<String, String> data) {
    }

    public record ValidatePlaceholdersRequest(Map<String, String> data) {
    }

    public record PlaceholderValidation(Set<String> placeholders, Set<String> missing, Set<String> malformed, boolean valid) {
    }

    public record RenderedPreview(String subject, String html, String text, List<AttachmentMeta> attachments) {
    }

    public record ComponentRequest(@NotBlank @Size(max = 150) String name, @NotBlank @Size(max = 200_000) String html, Boolean active) {
    }
}
