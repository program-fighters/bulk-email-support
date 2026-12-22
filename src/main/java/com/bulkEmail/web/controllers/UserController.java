package com.bulkEmail.web.controllers;

import com.bulkEmail.common.enums.Role;
import com.bulkEmail.db.models.AuditLog;
import com.bulkEmail.service.AuditService;
import com.bulkEmail.service.UserService;
import com.bulkEmail.web.dto.ApiResponse;
import com.bulkEmail.web.dto.PageResponse;
import com.bulkEmail.web.dto.UserDtos.AdminResetPasswordRequest;
import com.bulkEmail.web.dto.UserDtos.CreateUserRequest;
import com.bulkEmail.web.dto.UserDtos.UpdateUserRequest;
import com.bulkEmail.web.dto.UserDtos.UserResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@Tag(name = "User Management")
@RestController
@RequestMapping("/api/v1/users")
@PreAuthorize("hasRole('SYSTEM_ADMIN')")
@RequiredArgsConstructor
public class UserController {
    private final UserService userService;
    private final AuditService auditService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<UserResponse> create(@Valid @RequestBody CreateUserRequest req) {
        return ApiResponse.ok("User created", userService.create(req));
    }

    @GetMapping
    public ApiResponse<PageResponse<UserResponse>> list(@RequestParam(required = false) String q,
                                                        @RequestParam(required = false) Role role,
                                                        @RequestParam(defaultValue = "0") int page,
                                                        @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(userService.list(q, role, PageRequest.of(page, Math.min(size, 200), Sort.by(Sort.Direction.DESC, "createdAt"))));
    }

    @GetMapping("/{userId}")
    public ApiResponse<UserResponse> get(@PathVariable String userId) {
        return ApiResponse.ok(userService.getById(userId));
    }

    @PutMapping("/{userId}")
    public ApiResponse<UserResponse> update(@PathVariable String userId, @Valid @RequestBody UpdateUserRequest req) {
        return ApiResponse.ok("User updated", userService.update(userId, req));
    }

    @DeleteMapping("/{userId}")
    public ApiResponse<Void> delete(@PathVariable String userId) {
        userService.delete(userId);
        return ApiResponse.ok("User deleted", null);
    }

    @PostMapping("/{userId}/activate")
    public ApiResponse<UserResponse> activate(@PathVariable String userId) {
        return ApiResponse.ok(userService.setActive(userId, true));
    }

    @PostMapping("/{userId}/deactivate")
    public ApiResponse<UserResponse> deactivate(@PathVariable String userId) {
        return ApiResponse.ok(userService.setActive(userId, false));
    }

    @PostMapping("/{userId}/reset-password")
    public ApiResponse<Void> resetPassword(@PathVariable String userId, @Valid @RequestBody AdminResetPasswordRequest req) {
        userService.adminResetPassword(userId, req.newPassword());
        return ApiResponse.ok("Password reset", null);
    }

    @GetMapping("/{userId}/audit")
    public ApiResponse<PageResponse<AuditLog>> audit(@PathVariable String userId,
                                                     @RequestParam(defaultValue = "0") int page,
                                                     @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(auditService.byUser(userId, PageRequest.of(page, Math.min(size, 200))));
    }
}
