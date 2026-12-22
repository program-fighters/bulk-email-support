package com.bulkEmail.startup;

import com.bulkEmail.config.AppProperties;
import com.bulkEmail.common.enums.Role;
import com.bulkEmail.db.models.User;
import com.bulkEmail.db.repos.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.Instant;

/** Creates the first SYSTEM_ADMIN when no admin exists, using externally supplied credentials. */
@Slf4j
@Component
@RequiredArgsConstructor
public class AdminBootstrap implements ApplicationRunner {
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AppProperties props;

    @Override
    public void run(ApplicationArguments args) {
        if (userRepository.countByRoleAndActiveTrueAndDeletedFalse(Role.SYSTEM_ADMIN) > 0) {
            return;
        }
        var bootstrap = props.bootstrap();
        if (bootstrap == null || bootstrap.adminEmail() == null || bootstrap.adminPassword() == null) {
            log.warn("No SYSTEM_ADMIN exists and bootstrap credentials are not configured");
            return;
        }
        userRepository.save(User.builder()
                .email(bootstrap.adminEmail().toLowerCase())
                .fullName("System Administrator")
                .role(Role.SYSTEM_ADMIN)
                .active(true)
                .passwordHash(passwordEncoder.encode(bootstrap.adminPassword()))
                .passwordChangedAt(Instant.now())
                .build());
        log.info("Bootstrap SYSTEM_ADMIN created: {}", bootstrap.adminEmail());
    }
}
