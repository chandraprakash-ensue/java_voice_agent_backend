package com.calling.agent_server.auth.service;

import com.calling.agent_server.auth.dto.LoginRequest;
import com.calling.agent_server.auth.dto.LoginResponse;
import com.calling.agent_server.auth.dto.RegisterRequest;
import com.calling.agent_server.auth.dto.RegisterResponse;
import com.calling.agent_server.auth.exception.EmailAlreadyExistsException;
import com.calling.agent_server.tenant.entity.Tenant;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.tenant.repository.TenantRepository;
import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.enums.Role;
import com.calling.agent_server.user.repository.UserRepository;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.UUID;

@Service
public class AuthService {
    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final String dummyPasswordHash;

    // constructor injection
    public AuthService(
            TenantRepository tenantRepository,
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService
    ) {
        this.tenantRepository = tenantRepository;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;

        this.dummyPasswordHash = passwordEncoder.encode(
                UUID.randomUUID().toString()
        );
    }

    @Transactional
    public RegisterResponse register(RegisterRequest request){
        String email = request.email()
                .trim()
                .toLowerCase(Locale.ROOT);

        if(userRepository.existsByEmailIgnoreCase(email)){
            throw new EmailAlreadyExistsException("Email already exists");
        }

        String passwordHash =
                passwordEncoder.encode(request.password());

        Tenant tenant = new Tenant(
                request.businessName().trim(),
                request.businessUseCase()
        );

        tenant = tenantRepository.save(tenant);

        User user = new User(
                tenant,
                request.fullName().trim(),
                request.email(),
                passwordHash,
                request.phoneNumber()
        );

        user = userRepository.save(user);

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

    @Transactional(readOnly = true)
    public LoginResponse login(LoginRequest request){
        String email = request.email().trim().toLowerCase(Locale.ROOT);

        User user = userRepository
                .findByEmailIgnoreCase(email)
                .orElse(null);

        String hash = user == null ? dummyPasswordHash : user.getPasswordHash();

        boolean passwordMatches = passwordEncoder.matches(request.password(), hash);

        if(user == null || !passwordMatches || !user.isEnabled()){
            throw new BadCredentialsException("Invalid email or password");
        }

        Tenant tenant = user.getTenant();


        // potentially give null pointer exception
        if (user.getRole() != Role.SUPER_ADMIN) {
            if (tenant == null
                    || tenant.getStatus() == TenantStatus.SUSPENDED
                    || tenant.getStatus() == TenantStatus.CLOSED) {

                throw new BadCredentialsException("Invalid email or password");
            }
        }

        String accessToken = jwtService.generateToken(user);

        return new LoginResponse(
                accessToken,
                "Bearer",
                JwtService.EXPIRATION_SECONDS,
                user.getId(),
                tenant != null ? tenant.getId() : null,
                user.getRole(),
                tenant != null ? tenant.getStatus() : null,
                tenant != null ? tenant.getReviewStatus() : null,
                user.getEmailVerifiedAt() != null,
                user.getPhoneVerifiedAt() != null
        );
    }
}
