package com.calling.agent_server.user.entity;

import com.calling.agent_server.tenant.entity.Tenant;
import com.calling.agent_server.user.EmailNormalizer;
import com.calling.agent_server.user.enums.Role;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;
import java.util.Objects;

@Entity
@Table(name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "tenant_id")
    private Tenant tenant;

    @Column(name = "full_name", nullable = false, length = 150)
    private String fullName;

    @Column(nullable = false, length = 254)
    private String email;

    @Column(name = "password_hash", nullable = false, length = 255)
    private String passwordHash;

    @Column(name = "phone_number", length = 20)
    private String phoneNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private Role role;

    @Column(name = "email_verified_at")
    private Instant emailVerifiedAt;

    @Column(name = "phone_verified_at")
    private Instant phoneVerifiedAt;

    @Column(nullable = false)
    private boolean enabled = true;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected User() {
    }
    public static User createSuperAdmin(
            String fullName,
            String email,
            String passwordHash
    ) {
        User user = new User();

        user.fullName = fullName;
        user.email = EmailNormalizer.normalize(email);
        user.passwordHash = passwordHash;
        user.role = Role.SUPER_ADMIN;
        user.tenant = null;
        user.enabled = true;

        return user;
    }
    public User(
            Tenant tenant,
            String fullName,
            String email,
            String passwordHash,
            String phoneNumber
    ) {
        this.tenant = Objects.requireNonNull(tenant);
        this.fullName = fullName;
        this.email = EmailNormalizer.normalize(email);
        this.passwordHash = passwordHash;
        this.phoneNumber = phoneNumber;
        this.role = Role.TENANT_ADMIN;
    }

    public UUID getId() {
        return id;
    }

    public Tenant getTenant() {
        return tenant;
    }

    public String getFullName() {
        return fullName;
    }

    public String getEmail() {
        return email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getPhoneNumber() {
        return phoneNumber;
    }

    public Role getRole() {
        return role;
    }

    public void verifyEmail() { emailVerifiedAt = Instant.now(); }
    public void verifyPhone() { phoneVerifiedAt = Instant.now(); }

    public Instant getEmailVerifiedAt() {
        return emailVerifiedAt;
    }

    public Instant getPhoneVerifiedAt() {
        return phoneVerifiedAt;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
