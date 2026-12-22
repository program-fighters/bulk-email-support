package com.bulkEmail.web.controllers;

import com.bulkEmail.common.enums.DuplicatePolicy;
import com.bulkEmail.service.GroupService;
import com.bulkEmail.service.RecipientImportService;
import com.bulkEmail.web.dto.ApiResponse;
import com.bulkEmail.web.dto.GroupDtos.*;
import com.bulkEmail.db.models.GroupRecipient;
import com.bulkEmail.web.dto.PageResponse;
import com.bulkEmail.db.models.RecipientImportJob;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Tag(name = "Recipient Groups")
@RestController
@RequestMapping("/api/v1/groups")
@RequiredArgsConstructor
public class GroupController {
    private final GroupService service;
    private final RecipientImportService importService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<GroupResponse> create(@Valid @RequestBody GroupRequest req) {
        return ApiResponse.ok("Group created", GroupResponse.from(service.create(req)));
    }

    @GetMapping
    public ApiResponse<PageResponse<GroupResponse>> list(@RequestParam(required = false) String q,
                                                         @RequestParam(required = false) Boolean active,
                                                         @RequestParam(defaultValue = "0") int page,
                                                         @RequestParam(defaultValue = "20") int size,
                                                         @RequestParam(defaultValue = "createdAt") String sort,
                                                         @RequestParam(defaultValue = "DESC") Sort.Direction dir) {
        String s = List.of("groupName", "createdAt", "updatedAt", "totalRecipients").contains(sort) ? sort : "createdAt";
        return ApiResponse.ok(service.search(q, active, PageRequest.of(page, Math.min(size, 200), Sort.by(dir, s))));
    }

    @GetMapping("/{groupId}")
    public ApiResponse<GroupResponse> get(@PathVariable String groupId) {
        return ApiResponse.ok(GroupResponse.from(service.getOwned(groupId)));
    }

    @PutMapping("/{groupId}")
    public ApiResponse<GroupResponse> update(@PathVariable String groupId, @Valid @RequestBody GroupRequest req) {
        return ApiResponse.ok("Group updated", GroupResponse.from(service.update(groupId, req)));
    }

    @DeleteMapping("/{groupId}")
    public ApiResponse<Void> delete(@PathVariable String groupId) {
        service.delete(groupId);
        return ApiResponse.ok("Group deleted", null);
    }

    @PostMapping("/{groupId}/activate")
    public ApiResponse<GroupResponse> activate(@PathVariable String groupId) {
        return ApiResponse.ok(GroupResponse.from(service.setActive(groupId, true)));
    }

    @PostMapping("/{groupId}/deactivate")
    public ApiResponse<GroupResponse> deactivate(@PathVariable String groupId) {
        return ApiResponse.ok(GroupResponse.from(service.setActive(groupId, false)));
    }

    @GetMapping("/{groupId}/recipients")
    public ApiResponse<PageResponse<GroupRecipient>> recipients(@PathVariable String groupId,
                                                                @RequestParam(required = false) String q,
                                                                @RequestParam(defaultValue = "0") int page,
                                                                @RequestParam(defaultValue = "50") int size) {
        return ApiResponse.ok(service.recipients(groupId, q, PageRequest.of(page, Math.min(size, 500))));
    }

    @GetMapping("/{groupId}/recipients/count")
    public ApiResponse<Map<String, Long>> count(@PathVariable String groupId) {
        return ApiResponse.ok(Map.of("count", service.count(groupId)));
    }

    @GetMapping("/{groupId}/recipients/exists")
    public ApiResponse<Map<String, Boolean>> exists(@PathVariable String groupId, @RequestParam String email) {
        return ApiResponse.ok(Map.of("exists", service.exists(groupId, email)));
    }

    @PostMapping("/{groupId}/recipients")
    public ApiResponse<BulkResult> bulkAdd(@PathVariable String groupId, @Valid @RequestBody BulkRecipientsRequest req) {
        return ApiResponse.ok(service.bulkAddApi(groupId, req));
    }

    @PostMapping("/{groupId}/recipients/single")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<GroupRecipient> add(@PathVariable String groupId, @Valid @RequestBody RecipientInput req) {
        return ApiResponse.ok(service.addRecipient(groupId, req));
    }

    @PostMapping("/{groupId}/recipients/bulk-remove")
    public ApiResponse<Map<String, Long>> bulkRemove(@PathVariable String groupId, @Valid @RequestBody BulkRemoveRequest req) {
        return ApiResponse.ok(Map.of("removed", service.bulkRemove(groupId, req.recipientIds())));
    }

    @PostMapping("/{groupId}/recipients/validate")
    public ApiResponse<ValidateListResult> validate(@PathVariable String groupId, @Valid @RequestBody ValidateListRequest req) {
        return ApiResponse.ok(service.validateList(groupId, req.emails()));
    }

    @GetMapping("/{groupId}/recipients/{recipientId}")
    public ApiResponse<GroupRecipient> getRecipient(@PathVariable String groupId, @PathVariable String recipientId) {
        return ApiResponse.ok(service.getRecipient(groupId, recipientId));
    }

    @PutMapping("/{groupId}/recipients/{recipientId}")
    public ApiResponse<GroupRecipient> updateRecipient(@PathVariable String groupId, @PathVariable String recipientId,
                                                       @Valid @RequestBody RecipientInput req) {
        return ApiResponse.ok(service.updateRecipient(groupId, recipientId, req));
    }

    @DeleteMapping("/{groupId}/recipients/{recipientId}")
    public ApiResponse<Void> removeRecipient(@PathVariable String groupId, @PathVariable String recipientId) {
        service.removeRecipient(groupId, recipientId);
        return ApiResponse.ok("Recipient removed", null);
    }

    @PostMapping(value = "/{groupId}/recipients/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<RecipientImportJob> importFile(@PathVariable String groupId,
                                                      @RequestPart("file") MultipartFile file,
                                                      @RequestParam(required = false) String emailColumn,
                                                      @RequestParam(required = false) String nameColumn,
                                                      @RequestParam(defaultValue = "SKIP") DuplicatePolicy duplicatePolicy) {
        Map<String, String> mapping = new HashMap<>();
        if (emailColumn != null && !emailColumn.isBlank()) mapping.put("email", emailColumn);
        if (nameColumn != null && !nameColumn.isBlank()) mapping.put("name", nameColumn);
        return ApiResponse.ok("Import accepted", importService.upload(groupId, file, mapping, duplicatePolicy));
    }

    @GetMapping("/{groupId}/recipients/imports")
    public ApiResponse<List<RecipientImportJob>> imports(@PathVariable String groupId) {
        return ApiResponse.ok(importService.list(groupId));
    }

    @GetMapping("/{groupId}/recipients/imports/{importId}")
    public ApiResponse<RecipientImportJob> importStatus(@PathVariable String groupId, @PathVariable String importId) {
        return ApiResponse.ok(importService.get(groupId, importId));
    }

    @GetMapping("/{groupId}/recipients/imports/{importId}/error-report")
    public ResponseEntity<InputStreamResource> errorReport(@PathVariable String groupId, @PathVariable String importId) throws IOException {
        RecipientImportJob job = importService.get(groupId, importId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"import-errors-" + importId + ".csv\"")
                .contentType(MediaType.parseMediaType("text/csv"))
                .body(new InputStreamResource(importService.errorReport(job)));
    }
}
