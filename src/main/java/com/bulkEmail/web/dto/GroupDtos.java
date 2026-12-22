package com.bulkEmail.web.dto;

import com.bulkEmail.common.enums.DuplicatePolicy;
import com.bulkEmail.db.models.RecipientGroup;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class GroupDtos {
    private GroupDtos() {
    }

    public record GroupRequest(@NotBlank @Size(max = 150) String groupName, @Size(max = 1000) String description, Boolean active) {
    }

    public record RecipientInput(@NotBlank @Email @Size(max = 254) String email, @Size(max = 200) String name,
                                 @Size(max = 50) Map<String, @Size(max = 2000) String> attributes) {
    }

    public record BulkRecipientsRequest(@NotEmpty @Size(max = 5000) List<@Valid RecipientInput> recipients,
                                        DuplicatePolicy duplicatePolicy) {
    }

    public record BulkRemoveRequest(@NotEmpty @Size(max = 5000) List<String> recipientIds) {
    }

    public record ValidateListRequest(@NotEmpty @Size(max = 5000) List<String> emails) {
    }

    public record BulkResult(int added, int updated, int duplicates, int invalid, List<RowError> errors) {
    }

    public record RowError(long row, String email, String reason) {
    }

    public record ValidateListResult(List<String> valid, List<String> invalid, List<String> duplicates, List<String> alreadyInGroup) {
    }

    public record GroupResponse(String groupId, String groupName, String description, String ownerId, String createdBy,
                                long totalRecipients, boolean active, Instant createdAt, Instant updatedAt) {
        public static GroupResponse from(RecipientGroup g) {
            return new GroupResponse(g.getId(), g.getGroupName(), g.getDescription(), g.getOwnerId(), g.getCreatedBy(),
                    g.getTotalRecipients(), g.isActive(), g.getCreatedAt(), g.getUpdatedAt());
        }
    }
}
