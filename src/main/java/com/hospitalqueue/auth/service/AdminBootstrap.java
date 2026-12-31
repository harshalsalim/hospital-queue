package com.hospitalqueue.auth.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import com.hospitalqueue.auth.entity.AppUser;
import com.hospitalqueue.auth.entity.Role;
import com.hospitalqueue.auth.repository.AppUserRepository;

/**
 * Creates the very first SYSTEM_ADMIN account at start-up, so there is someone who can sign in and create everyone else.
 *
 * <p>It acts only when BOTH {@code app.auth.bootstrap-admin-email} and {@code app.auth.bootstrap-admin-password} are set
 * (environment variables BOOTSTRAP_ADMIN_EMAIL and BOOTSTRAP_ADMIN_PASSWORD) and no SYSTEM_ADMIN exists yet. The password
 * needs at least 12 characters. Once an admin exists the settings are ignored, so remove them from the environment. The
 * password is never logged.
 */
@Component
public class AdminBootstrap implements ApplicationRunner {

    /** Shortest password accepted for the bootstrap account. */
    static final int MIN_PASSWORD_LENGTH = 12;

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final AppUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final String email;
    private final String password;

    public AdminBootstrap(AppUserRepository userRepository,
                          PasswordEncoder passwordEncoder,
                          @Value("${app.auth.bootstrap-admin-email:}") String email,
                          @Value("${app.auth.bootstrap-admin-password:}") String password) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.email = email;
        this.password = password;
    }

    /**
     * Creates the first system admin when configured and none exists.
     *
     * @throws IllegalStateException when only one of the two settings is set, or the password is too short
     */
    @Override
    public void run(ApplicationArguments args) {
        if (email.isBlank() && password.isBlank()) {
            return;
        }
        if (email.isBlank() || password.isBlank()) {
            throw new IllegalStateException("Set both BOOTSTRAP_ADMIN_EMAIL and BOOTSTRAP_ADMIN_PASSWORD, or neither");
        }
        if (password.length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalStateException("BOOTSTRAP_ADMIN_PASSWORD must be at least " + MIN_PASSWORD_LENGTH + " characters");
        }
        if (userRepository.existsByRole(Role.SYSTEM_ADMIN)) {
            log.info("A system admin already exists; the bootstrap admin settings are ignored");
            return;
        }
        userRepository.save(new AppUser(Role.SYSTEM_ADMIN, email, passwordEncoder.encode(password), null, null, null, null));
        log.info("Created the bootstrap system admin account");
    }
}
