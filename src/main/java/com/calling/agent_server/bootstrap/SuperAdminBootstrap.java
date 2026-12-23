package com.calling.agent_server.bootstrap;

import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.EmailNormalizer;
import com.calling.agent_server.user.enums.Role;
import com.calling.agent_server.user.repository.UserRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("bootstrap-admin")
public class SuperAdminBootstrap implements ApplicationRunner {

    private static final Logger log =
            LoggerFactory.getLogger(SuperAdminBootstrap.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    private final String email;
    private final String password;

    public SuperAdminBootstrap(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            @Value("${BOOTSTRAP_ADMIN_EMAIL}") String email,
            @Value("${BOOTSTRAP_ADMIN_PASSWORD}") String password
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.email = email;
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {

        String normalizedEmail =
                EmailNormalizer.normalize(email);

        if (normalizedEmail.isBlank()
                || normalizedEmail.length() > 254) {
            throw new IllegalArgumentException(
                    "Invalid bootstrap admin email"
            );
        }

        if (password.isBlank()
                || password.length() < 8
                || password.length() > 128) {
            throw new IllegalArgumentException(
                    "Admin password must contain 8 to 128 characters"
            );
        }

        User existingUser = userRepository
                .findByEmailIgnoreCase(normalizedEmail)
                .orElse(null);

        if (existingUser != null) {

            if (existingUser.getRole() != Role.SUPER_ADMIN
                    || existingUser.getTenant() != null) {
                throw new IllegalStateException(
                        "Bootstrap email belongs to another user"
                );
            }

            log.info("Super admin already exists. Skipping creation.");
            return;
        }

        User admin = User.createSuperAdmin(
                "Platform Administrator",
                normalizedEmail,
                passwordEncoder.encode(password)
        );

        userRepository.save(admin);

        log.info("Super admin provisioned successfully.");
    }
}
