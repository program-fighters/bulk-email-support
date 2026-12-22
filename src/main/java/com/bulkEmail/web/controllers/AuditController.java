package com.bulkEmail.web.controllers;

import com.bulkEmail.db.models.AuditLog;
import com.bulkEmail.service.AuditService;
import com.bulkEmail.web.dto.ApiResponse;
import com.bulkEmail.web.dto.PageResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Audit")
@RestController
@RequestMapping("/api/v1/audit")
@PreAuthorize("hasRole('SYSTEM_ADMIN')")
@RequiredArgsConstructor
public class AuditController {
    private final AuditService auditService;

    @GetMapping
    public ApiResponse<PageResponse<AuditLog>> search(@RequestParam(required = false) String userId,
                                                      @RequestParam(required = false) String action,
                                                      @RequestParam(required = false) String entityType,
                                                      @RequestParam(required = false) String entityId,
                                                      @RequestParam(defaultValue = "0") int page,
                                                      @RequestParam(defaultValue = "50") int size) {
        return ApiResponse.ok(auditService.search(userId, action, entityType, entityId, PageRequest.of(page, Math.min(size, 200))));
    }
}
