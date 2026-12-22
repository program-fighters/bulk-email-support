package com.bulkEmail.web.dto;

import com.bulkEmail.common.enums.Role;
import com.bulkEmail.db.models.User;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;

public final class UserDtos {
    public static final String PASSWORD_REGEX = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9]).{10,128}$";
    public static final String PASSWORD_MSG = "Password must be 10-128 chars with upper, lower, digit and special character";

    private UserDtos() {
    }

    public record CreateUserRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(max = 120) String fullName,
            @Size(max = 30) String phone,
            @Size(max = 120) String department,
            @NotNull Role role,
            @NotBlank @Pattern(regexp = PASSWORD_REGEX, message = PASSWORD_MSG) String password) {
    }

    public record UpdateUserRequest(
            @Size(max = 120) String fullName,
            @Size(max = 30) String phone,
            @Size(max = 120) String department,
            Role role) {
    }

    public record UpdateProfileRequest(
            @Size(max = 120) String fullName,
            @Size(max = 30) String phone,
            @Size(max = 120) String department) {
    }

    public record AdminResetPasswordRequest(
            @NotBlank @Pattern(regexp = PASSWORD_REGEX, message = PASSWORD_MSG) String newPassword) {
    }

    public record UserResponse(String id, String email, String fullName, String phone, String department,
                               Role role, boolean active, Instant lastLoginAt, Instant createdAt, Instant updatedAt) {
        public static UserResponse from(User u) {
            return new UserResponse(u.getId(), u.getEmail(), u.getFullName(), u.getPhone(), u.getDepartment(),
                    u.getRole(), u.isActive(), u.getLastLoginAt(), u.getCreatedAt(), u.getUpdatedAt());
        }
    }
}
