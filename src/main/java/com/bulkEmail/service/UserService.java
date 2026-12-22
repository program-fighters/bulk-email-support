package com.bulkEmail.service;

import com.bulkEmail.common.enums.Role;
import com.bulkEmail.db.models.User;
import com.bulkEmail.db.repos.UserRepository;
import com.bulkEmail.common.exceptions.ApiException;
import com.bulkEmail.web.dto.PageResponse;
import com.bulkEmail.web.dto.UserDtos.CreateUserRequest;
import com.bulkEmail.web.dto.UserDtos.UpdateProfileRequest;
import com.bulkEmail.web.dto.UserDtos.UpdateUserRequest;
import com.bulkEmail.web.dto.UserDtos.UserResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class UserService {
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;
    private final TokenService tokenService;

    public UserResponse create(CreateUserRequest req) {
        String email = req.email().trim().toLowerCase();
        log.debug("Creating user email={} role={}", email, req.role());
        if (userRepository.existsByEmailIgnoreCase(email)) {
            log.debug("User create conflict: email={} exists", email);
            throw ApiException.conflict("A user with this email already exists");
        }
        User user = User.builder()
                .email(email)
                .fullName(req.fullName().trim())
                .phone(req.phone())
                .department(req.department())
                .role(req.role())
                .active(true)
                .passwordHash(passwordEncoder.encode(req.password()))
                .passwordChangedAt(Instant.now())
                .build();
        user = userRepository.save(user);
        log.debug("User created id={} role={}", user.getId(), user.getRole());
        auditService.log("USER_CREATED", "USER", user.getId(), Map.of("role", user.getRole().name(), "email", email));
        return UserResponse.from(user);
    }

    public UserResponse update(String userId, UpdateUserRequest req) {
        log.debug("Updating user id={} role={}", userId, req.role());
        User user = get(userId);
        if (req.role() != null && req.role() != user.getRole()) {
            if (user.getRole() == Role.SYSTEM_ADMIN && user.isActive()) {
                ensureNotLastAdmin();
            }
            user.setRole(req.role());
        }
        if (req.fullName() != null) user.setFullName(req.fullName().trim());
        if (req.phone() != null) user.setPhone(req.phone());
        if (req.department() != null) user.setDepartment(req.department());
        user = userRepository.save(user);
        auditService.log("USER_UPDATED", "USER", userId, Map.of("role", user.getRole().name()));
        return UserResponse.from(user);
    }

    public UserResponse updateProfile(String userId, UpdateProfileRequest req) {
        log.debug("Updating profile user id={}", userId);
        User user = get(userId);
        if (req.fullName() != null) user.setFullName(req.fullName().trim());
        if (req.phone() != null) user.setPhone(req.phone());
        if (req.department() != null) user.setDepartment(req.department());
        user = userRepository.save(user);
        auditService.log("PROFILE_UPDATED", "USER", userId, Map.of());
        return UserResponse.from(user);
    }

    public UserResponse setActive(String userId, boolean active) {
        log.debug("Setting user id={} active={}", userId, active);
        User user = get(userId);
        if (!active && user.getRole() == Role.SYSTEM_ADMIN && user.isActive()) {
            ensureNotLastAdmin();
        }
        user.setActive(active);
        user = userRepository.save(user);
        if (!active) {
            tokenService.revokeAllForUser(userId);
        }
        auditService.log(active ? "USER_ACTIVATED" : "USER_DEACTIVATED", "USER", userId, Map.of());
        return UserResponse.from(user);
    }

    /** Soft delete: keeps referential integrity with jobs, groups and audit history. */
    public void delete(String userId) {
        log.debug("Soft-deleting user id={}", userId);
        User user = get(userId);
        if (user.getRole() == Role.SYSTEM_ADMIN && user.isActive()) {
            ensureNotLastAdmin();
        }
        user.setDeleted(true);
        user.setActive(false);
        user.setEmail("deleted+" + user.getId() + "+" + user.getEmail());
        userRepository.save(user);
        tokenService.revokeAllForUser(userId);
        auditService.log("USER_DELETED", "USER", userId, Map.of());
    }

    public void adminResetPassword(String userId, String newPassword) {
        log.debug("Admin password reset for user id={}", userId);
        User user = get(userId);
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setPasswordChangedAt(Instant.now());
        userRepository.save(user);
        tokenService.revokeAllForUser(userId);
        auditService.log("USER_PASSWORD_RESET_BY_ADMIN", "USER", userId, Map.of());
    }

    public UserResponse getById(String userId) {
        return UserResponse.from(get(userId));
    }

    public PageResponse<UserResponse> list(String q, Role role, Pageable pageable) {
        String regex = q == null || q.isBlank() ? ".*" : Pattern.quote(q.trim());
        var page = role == null ? userRepository.search(regex, pageable) : userRepository.searchByRole(regex, role, pageable);
        log.debug("User list q={} role={} -> total={}", q, role, page.getTotalElements());
        return PageResponse.of(page, UserResponse::from);
    }

    public User get(String userId) {
        return userRepository.findById(userId).filter(u -> !u.isDeleted())
                .orElseThrow(() -> ApiException.notFound("User", userId));
    }

    private void ensureNotLastAdmin() {
        if (userRepository.countByRoleAndActiveTrueAndDeletedFalse(Role.SYSTEM_ADMIN) <= 1) {
            log.debug("Operation blocked: would remove the last active SYSTEM_ADMIN");
            throw ApiException.conflict("Cannot remove, demote or deactivate the last active SYSTEM_ADMIN");
        }
    }
}
