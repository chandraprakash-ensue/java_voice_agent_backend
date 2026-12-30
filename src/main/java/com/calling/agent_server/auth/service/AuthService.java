package com.calling.agent_server.auth.service;

import com.calling.agent_server.auth.dto.LoginRequest;
import com.calling.agent_server.auth.dto.LoginResponse;
import com.calling.agent_server.auth.dto.RegisterRequest;
import com.calling.agent_server.auth.dto.RegisterResponse;
import com.calling.agent_server.auth.entity.AuthSession;
import com.calling.agent_server.auth.entity.RefreshToken;
import com.calling.agent_server.auth.exception.EmailAlreadyExistsException;
import com.calling.agent_server.auth.repository.AuthSessionRepository;
import com.calling.agent_server.auth.repository.RefreshTokenRepository;
import com.calling.agent_server.tenant.entity.Tenant;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.tenant.repository.TenantRepository;
import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.enums.Role;
import com.calling.agent_server.user.repository.UserRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

@Service
public class AuthService {
    private final com.calling.agent_server.plan.repository.CreditPlanRepository plans;
    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuthSessionRepository sessions;
    private final RefreshTokenRepository refreshTokens;
    private final Duration sessionTtl;
    private final SecureRandom random = new SecureRandom();
    private final String dummyPasswordHash;

    // constructor injection
    public AuthService(
            com.calling.agent_server.plan.repository.CreditPlanRepository plans,
            TenantRepository tenantRepository,
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            AuthSessionRepository sessions,
            RefreshTokenRepository refreshTokens,
            @Value("${app.auth.session-ttl-seconds:604800}") long sessionTtlSeconds
    ) {
        this.plans = plans;
        this.tenantRepository = tenantRepository;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.sessions = sessions;
        this.refreshTokens = refreshTokens;
        if (sessionTtlSeconds < 1) {
            throw new IllegalArgumentException("Session lifetime must be at least one second");
        }
        this.sessionTtl = Duration.ofSeconds(sessionTtlSeconds);

        this.dummyPasswordHash = passwordEncoder.encode(
                UUID.randomUUID().toString()
        );
    }

    @Transactional
    public RegisterResponse register(RegisterRequest request){
        String email = request.email();

        if(userRepository.existsByEmailIgnoreCase(email)){
            throw new EmailAlreadyExistsException("Email already exists");
        }

        String passwordHash =
                passwordEncoder.encode(request.password());

        Tenant tenant = new Tenant(
                request.businessName().trim(),
                request.businessUseCase()
        );

        assignStarter(tenant);
        tenant = tenantRepository.save(tenant);

        User user = new User(
                tenant,
                request.fullName().trim(),
                email,
                passwordHash,
                request.phoneNumber()
        );

        try {
            user = userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException exception) {
            if (exception.getCause() instanceof ConstraintViolationException violation
                    && "users_email_unique".equals(violation.getConstraintName())) {
                throw new EmailAlreadyExistsException("Email already exists");
            }
            throw exception;
        }

        return new RegisterResponse(
                user.getId(),
                tenant.getId(),
                user.getFullName(),
                user.getEmail(),
                user.getRole(),
                tenant.getStatus(),
                tenant.getReviewStatus()
        );

    }

    private void assignStarter(Tenant tenant) {
        if (tenant != null && tenant.getPlanId() == null) {
            plans.findByStarterTrue().ifPresent(plan -> tenant.assignStarter(plan.getId()));
        }
    }

    private void prepareTenant(User user) {
        assignStarter(user.getTenant());
        if (user.getTenant() != null && user.getEmailVerifiedAt() != null && user.getPhoneVerifiedAt() != null) {
            user.getTenant().completeVerification();
        }
    }

    @Transactional
    public LoginResponse login(LoginRequest request) {
        User user = authenticate(request);
        prepareTenant(user);
        return accessResponse(user);
    }

    @Transactional
    public SessionLogin loginWithSession(LoginRequest request) {
        User user = authenticate(request);
        prepareTenant(user);
        Instant now = Instant.now();
        AuthSession session = sessions.save(new AuthSession(user, now, now.plus(sessionTtl)));
        return issue(session, now);
    }

    @Transactional
    public Optional<SessionLogin> refresh(String rawToken) {
        Optional<String> hash = validHash(rawToken);
        if (hash.isEmpty()) {
            return Optional.empty();
        }
        Optional<AuthSession> locked = lockSession(hash.get());
        Instant now = Instant.now();
        if (locked.isEmpty() || !locked.get().isActiveAt(now)) {
            return Optional.empty();
        }
        AuthSession session = locked.get();
        // Read the token only after locking. A concurrent refresh may have used it while we waited.
        RefreshToken token = refreshTokens.findByTokenHash(hash.get()).orElseThrow();
        if (token.isUsed() || !eligible(session.getUser())) {
            session.revoke(now);
            // A normal return commits the revocation before the controller sends 401.
            return Optional.empty();
        }
        token.markUsed(now);
        return Optional.of(issue(session, now));
    }

    @Transactional
    public void logout(String rawToken) {
        validHash(rawToken).flatMap(this::lockSession).ifPresent(session -> session.revoke(Instant.now()));
    }

    private Optional<AuthSession> lockSession(String hash) {
        return refreshTokens.findSessionIdByHash(hash).flatMap(sessions::findLockedById);
    }

    private SessionLogin issue(AuthSession session, Instant now) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        refreshTokens.save(new RefreshToken(session, hash(token), now));
        return new SessionLogin(accessResponse(session.getUser()), token, Duration.between(now, session.getExpiresAt()));
    }

    private Optional<String> validHash(String rawToken) {
        if (rawToken == null || !rawToken.matches("[A-Za-z0-9_-]{43}")) {
            return Optional.empty();
        }
        return Optional.of(hash(rawToken));
    }

    private String hash(String rawToken) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(rawToken.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private User authenticate(LoginRequest request) {
        String email = request.email();

        User user = userRepository
                .findByEmailIgnoreCase(email)
                .orElse(null);

        String hash = user == null ? dummyPasswordHash : user.getPasswordHash();

        boolean passwordMatches = passwordEncoder.matches(request.password(), hash);

        if(user == null || !passwordMatches || !eligible(user)){
            throw new BadCredentialsException("Invalid email or password");
        }
        return user;
    }

    private boolean eligible(User user) {
        if (!user.isEnabled()) {
            return false;
        }
        if (user.getRole() == Role.SUPER_ADMIN) {
            return true;
        }
        Tenant tenant = user.getTenant();
        return tenant != null && tenant.getStatus() != TenantStatus.SUSPENDED && tenant.getStatus() != TenantStatus.CLOSED;
    }

    private LoginResponse accessResponse(User user) {
        Tenant tenant = user.getTenant();
        return new LoginResponse(
                jwtService.generateToken(user),
                "Bearer",
                jwtService.expirationSeconds(),
                user.getId(),
                tenant != null ? tenant.getId() : null,
                user.getRole(),
                tenant != null ? tenant.getStatus() : null,
                tenant != null ? tenant.getReviewStatus() : null,
                user.getEmailVerifiedAt() != null,
                user.getPhoneVerifiedAt() != null
        );
    }

    public record SessionLogin(LoginResponse response, String refreshToken, Duration cookieAge) {
        @Override
        public String toString() {
            return "SessionLogin[credentials redacted]";
        }
    }
}
