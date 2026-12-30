package com.calling.agent_server.auth.service;

import com.calling.agent_server.auth.entity.ContactVerification;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.tenant.repository.TenantRepository;
import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.enums.Role;
import com.calling.agent_server.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

@Service
public class ContactVerificationService {
    public enum Channel { EMAIL, PHONE }
    public record Progress(boolean emailVerified, boolean phoneVerified, String tenantStatus, String reviewStatus) {}

    private final UserRepository users;
    private final TenantRepository tenants;
    private final EntityManager entities;
    private final PasswordEncoder encoder;
    private final VerificationDelivery delivery;
    private final SecureRandom random = new SecureRandom();

    public ContactVerificationService(UserRepository users, TenantRepository tenants, EntityManager entities,
            PasswordEncoder encoder, VerificationDelivery delivery) {
        this.users = users;
        this.tenants = tenants;
        this.entities = entities;
        this.encoder = encoder;
        this.delivery = delivery;
    }

    private User owner(Authentication auth) {
        User user = users.findById(UUID.fromString(auth.getName()))
                .filter(u -> u.isEnabled() && u.getRole() == Role.TENANT_ADMIN && u.getTenant() != null)
                .orElseThrow(() -> new AccessDeniedException("Tenant unavailable"));
        var tenant = tenants.findByIdForUpdate(user.getTenant().getId()).orElseThrow();
        entities.flush();
        entities.refresh(user);
        if (tenant.getStatus() != TenantStatus.PENDING_VERIFICATION && tenant.getStatus() != TenantStatus.ACTIVE) {
            throw new AccessDeniedException("Tenant unavailable");
        }
        return user;
    }

    private Progress progress(User user) {
        var tenant = user.getTenant();
        return new Progress(user.getEmailVerifiedAt() != null, user.getPhoneVerifiedAt() != null,
                tenant.getStatus().name(), tenant.getReviewStatus().name());
    }

    @Transactional
    public Progress send(Authentication auth, Channel channel) {
        User user = owner(auth);
        if (verified(user, channel)) return progress(user);
        var record = entities.find(ContactVerification.class, user.getId());
        if (record == null) {
            record = new ContactVerification(user.getId());
            entities.persist(record);
        }
        Instant now = Instant.now();
        boolean email = channel == Channel.EMAIL;
        record.checkCooldown(email, now);
        if (email) {
            String code = String.format(Locale.ROOT, "%06d", random.nextInt(1000000));
            delivery.email(user.getEmail(), code);
            record.sentEmail(encoder.encode(code), now);
        } else {
            if (user.getPhoneNumber() == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "Phone number required");
            record.sentSms(delivery.sms(user.getPhoneNumber()), now);
        }
        return progress(user);
    }

    private boolean verified(User user, Channel channel) {
        return channel == Channel.EMAIL ? user.getEmailVerifiedAt() != null : user.getPhoneVerifiedAt() != null;
    }

    @Transactional
    public Progress confirm(Authentication auth, Channel channel, String code) {
        User user = owner(auth);
        if (verified(user, channel)) return progress(user);
        var record = entities.find(ContactVerification.class, user.getId());
        boolean email = channel == Channel.EMAIL;
        if (record == null || !record.tryCode(email, Instant.now())) return progress(user);
        boolean accepted = email ? encoder.matches(code, record.getEmailHash()) : delivery.checkSms(record.getSmsSid(), code);
        if (accepted) {
            if (email) user.verifyEmail();
            else user.verifyPhone();
            record.consume(email);
            if (user.getEmailVerifiedAt() != null && user.getPhoneVerifiedAt() != null) {
                user.getTenant().completeVerification();
            }
        }
        return progress(user);
    }
}
