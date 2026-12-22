package com.bulkEmail.web.controllers;

import com.bulkEmail.web.dto.AuthDtos.*;
import com.bulkEmail.service.AuthService;
import com.bulkEmail.web.dto.ApiResponse;
import com.bulkEmail.security.SecurityUtils;
import com.bulkEmail.web.dto.UserDtos.UpdateProfileRequest;
import com.bulkEmail.web.dto.UserDtos.UserResponse;
import com.bulkEmail.service.UserService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

@Tag(name = "Authentication")
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {
    private final AuthService authService;
    private final UserService userService;

    @PostMapping("/login")
    public ApiResponse<TokenResponse> login(@Valid @RequestBody LoginRequest req) {
        return ApiResponse.ok(authService.login(req.email(), req.password()));
    }

    @PostMapping("/refresh")
    public ApiResponse<TokenResponse> refresh(@Valid @RequestBody RefreshRequest req) {
        return ApiResponse.ok(authService.refresh(req.refreshToken()));
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout(@RequestBody(required = false) LogoutRequest req) {
        String jti = (String) SecurityContextHolder.getContext().getAuthentication().getCredentials();
        authService.logout(SecurityUtils.currentUser().id(), jti, req == null ? null : req.refreshToken());
        return ApiResponse.ok("Logged out", null);
    }

    @PostMapping("/change-password")
    public ApiResponse<Void> changePassword(@Valid @RequestBody ChangePasswordRequest req) {
        authService.changePassword(SecurityUtils.currentUser().id(), req.currentPassword(), req.newPassword());
        return ApiResponse.ok("Password changed. Please login again.", null);
    }

    @PostMapping("/forgot-password")
    public ApiResponse<Void> forgot(@Valid @RequestBody ForgotPasswordRequest req) {
        authService.forgotPassword(req.email());
        return ApiResponse.ok("If the account exists, a reset link has been sent", null);
    }

    @PostMapping("/reset-password")
    public ApiResponse<Void> reset(@Valid @RequestBody ResetPasswordRequest req) {
        authService.resetPassword(req.token(), req.newPassword());
        return ApiResponse.ok("Password reset successful", null);
    }

    @GetMapping("/me")
    public ApiResponse<UserResponse> me() {
        return ApiResponse.ok(userService.getById(SecurityUtils.currentUser().id()));
    }

    @PutMapping("/me")
    public ApiResponse<UserResponse> updateMe(@Valid @RequestBody UpdateProfileRequest req) {
        return ApiResponse.ok(userService.updateProfile(SecurityUtils.currentUser().id(), req));
    }
}
