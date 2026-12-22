package com.bulkEmail.service;

import com.bulkEmail.db.models.PasswordResetToken;
import com.bulkEmail.db.models.RefreshToken;
import com.bulkEmail.web.dto.AuthDtos.TokenResponse;
import com.bulkEmail.common.exceptions.ApiException;
import com.bulkEmail.config.AppProperties;
import com.bulkEmail.web.dto.EmailMessage;
import com.bulkEmail.middleWare.utility.emailProviders.EmailProvider;
import com.bulkEmail.security.JwtService;
import com.bulkEmail.db.models.User;
import com.bulkEmail.web.dto.UserDtos.UserResponse;
import com.bulkEmail.db.repos.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {
    private static final String DUMMY_HASH = "$2a$12$C6UzMDM.H6dfI/f/IKcEeO6Vh5K1fJmF3a0Zp2aGd8jH9aSx4pT2W";
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final TokenService tokenService;
    private final AuditService auditService;
    private final MongoTemplate mongo;
    private final EmailProvider emailProvider;
    private final AppProperties props;
    @Qualifier("appTaskExecutor")
    private final TaskExecutor appTaskExecutor;

    public TokenResponse login(String email, String password) {
        log.debug("Login attempt email={}", email);
        User user = userRepository.findByEmailIgnoreCaseAndDeletedFalse(email.trim()).orElse(null);
        if (user == null) {
            log.debug("Login failed: no active user for email={}", email);
            passwordEncoder.matches(password, DUMMY_HASH); // constant-ish time to prevent user enumeration
            auditService.logAs(null, "LOGIN_FAILED", "USER", null, Map.of("email", email));
            throw new BadCredentialsException("bad credentials");
        }
        if (!user.isActive() || !passwordEncoder.matches(password, user.getPasswordHash())) {
            log.debug("Login failed for user={} active={}", user.getId(), user.isActive());
            auditService.logAs(user.getId(), "LOGIN_FAILED", "USER", user.getId(), Map.of());
            throw new BadCredentialsException("bad credentials");
        }
        mongo.updateFirst(Query.query(Criteria.where("_id").is(user.getId())),
                new Update().set("lastLoginAt", Instant.now()), User.class);
        auditService.logAs(user.getId(), "LOGIN", "USER", user.getId(), Map.of());
        log.debug("Login succeeded user={} role={}", user.getId(), user.getRole());
        return issue(user, null);
    }

    public TokenResponse refresh(String rawRefresh) {
        log.debug("Refresh token requested");
        RefreshToken old = tokenService.consumeRefreshToken(rawRefresh);
        User user = userRepository.findById(old.getUserId())
                .filter(u -> u.isActive() && !u.isDeleted())
                .orElseThrow(() -> ApiException.unauthorized("Account inactive"));
        log.debug("Refresh token rotated for user={} family={}", user.getId(), old.getFamilyId());
        return issue(user, old.getFamilyId());
    }

    public void logout(String userId, String jti, String rawRefresh) {
        log.debug("Logout user={} jti={} refreshPresent={}", userId, jti, rawRefresh != null && !rawRefresh.isBlank());
        tokenService.revokeAccessToken(jti, Instant.now().plus(props.jwt().accessTokenTtl()));
        if (rawRefresh != null && !rawRefresh.isBlank()) {
            tokenService.revokeRefreshToken(rawRefresh);
        }
        auditService.log("LOGOUT", "USER", userId, Map.of());
    }

    public void changePassword(String userId, String current, String next) {
        log.debug("Change password requested user={}", userId);
        User user = userRepository.findById(userId).orElseThrow(() -> ApiException.notFound("User", userId));
        if (!passwordEncoder.matches(current, user.getPasswordHash())) {
            log.debug("Change password rejected user={}: current password mismatch", userId);
            throw ApiException.badRequest("Current password is incorrect");
        }
        if (passwordEncoder.matches(next, user.getPasswordHash())) {
            log.debug("Change password rejected user={}: new password equals current", userId);
            throw ApiException.badRequest("New password must differ from current password");
        }
        user.setPasswordHash(passwordEncoder.encode(next));
        user.setPasswordChangedAt(Instant.now());
        userRepository.save(user);
        tokenService.revokeAllForUser(userId);
        auditService.log("PASSWORD_CHANGED", "USER", userId, Map.of());
        log.debug("Password changed user={}; all sessions revoked", userId);
    }

    /** Always succeeds from the caller's perspective to avoid account enumeration. */
    public void forgotPassword(String email) {
        log.debug("Forgot password requested email={}", email);
        userRepository.findByEmailIgnoreCaseAndDeletedFalse(email.trim()).filter(User::isActive).ifPresent(user -> {
            String raw = tokenService.newOpaqueToken();
            mongo.insert(PasswordResetToken.builder()
                    .tokenHash(TokenService.sha256(raw))
                    .userId(user.getId())
                    .expiresAt(Instant.now().plus(Duration.ofMinutes(30)))
                    .build());
            auditService.logAs(user.getId(), "PASSWORD_RESET_REQUESTED", "USER", user.getId(), Map.of());
            String to = user.getEmail();
            log.debug("Password reset token created for user={}; dispatching reset mail async", user.getId());
            appTaskExecutor.execute(() -> sendResetMail(to, raw));
        });
    }

    private void sendResetMail(String to, String raw) {
        String link = props.frontendBaseUrl() + "/#/reset-password?token=" + raw;
        try {
            log.debug("Sending password reset mail via {} to={}", emailProvider.name(), to);
            var res = emailProvider.send(new EmailMessage(to, null, "Password reset request",
                    null, "Use this link within 30 minutes to reset your password: " + link, List.of(), "pwreset-" + TokenService.sha256(raw)));
            log.debug("Password reset mail sent to={} providerMessageId={}", to, res.providerMessageId());
        } catch (Exception e) {
            log.warn("Password reset email could not be sent to user: {}", e.getMessage());
            log.debug("Password reset mail failure detail to={}", to, e);
        }
    }

    public void resetPassword(String raw, String newPassword) {
        log.debug("Reset password with token requested");
        PasswordResetToken token = mongo.findAndModify(
                Query.query(Criteria.where("tokenHash").is(TokenService.sha256(raw)).and("used").is(false)
                        .and("expiresAt").gt(Instant.now())),
                new Update().set("used", true), PasswordResetToken.class);
        if (token == null) {
            log.debug("Reset password rejected: invalid, used or expired token");
            throw ApiException.badRequest("Invalid or expired reset token");
        }
        User user = userRepository.findById(token.getUserId()).orElseThrow(() -> ApiException.badRequest("Invalid token"));
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setPasswordChangedAt(Instant.now());
        userRepository.save(user);
        tokenService.revokeAllForUser(user.getId());
        auditService.logAs(user.getId(), "PASSWORD_RESET", "USER", user.getId(), Map.of());
        log.debug("Password reset completed user={}", user.getId());
    }

    private TokenResponse issue(User user, String familyId) {
        var access = jwtService.issueAccessToken(user);
        String refresh = tokenService.issueRefreshToken(user, familyId);
        log.debug("Issued tokens user={} accessExpiresAt={} newFamily={}", user.getId(), access.expiresAt(), familyId == null);
        return new TokenResponse(access.token(), access.expiresAt(), refresh, "Bearer", UserResponse.from(user));
    }
}

