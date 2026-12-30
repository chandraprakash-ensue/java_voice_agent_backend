package com.calling.agent_server.tenant.entity;

import com.calling.agent_server.tenant.enums.ReviewStatus;
import com.calling.agent_server.tenant.enums.TenantStatus;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "tenants")
public class Tenant {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "business_name", nullable = false, length=150)
    private String businessName;

    @Column(name = "business_use_case", columnDefinition = "TEXT")
    private String businessUseCase;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private TenantStatus status = TenantStatus.PENDING_VERIFICATION;

    @Enumerated(EnumType.STRING)
    @Column(name = "review_status", nullable = false, length = 20)
    private ReviewStatus reviewStatus = ReviewStatus.NOT_SUBMITTED;

    public void completeVerification() {
        if (status == TenantStatus.PENDING_VERIFICATION) {
            status = TenantStatus.ACTIVE;
            reviewStatus = ReviewStatus.PENDING;
        }
    }

    @Column(name = "plan_id")
    private UUID planId;

    @Enumerated(EnumType.STRING)
    @Column(name = "trial_status", nullable = false, length = 20)
    private ReviewStatus trialStatus = ReviewStatus.PENDING;

    @Column(name = "trial_reviewed_at")
    private Instant trialReviewedAt;

    @Column(name = "trial_reviewed_by")
    private UUID trialReviewedBy;

    public UUID getPlanId() { return planId; }

    public void assignStarter(UUID id) {
        if (planId == null) planId = id;
    }

    public ReviewStatus getTrialStatus() { return trialStatus; }

    public void reviewTrial(ReviewStatus decision, UUID reviewer) {
        trialStatus = decision;
        trialReviewedBy = reviewer;
        trialReviewedAt = Instant.now();
    }

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Tenant(){}

    public Tenant(String businessName, String businessUseCase){
        this.businessName = businessName;
        this.businessUseCase = businessUseCase;
    }

    public UUID getId() {
        return id;
    }

    public String getBusinessName() {
        return businessName;
    }

    public String getBusinessUseCase() {
        return businessUseCase;
    }

    public TenantStatus getStatus() {
        return status;
    }

    public ReviewStatus getReviewStatus() {
        return reviewStatus;
    }

    public void setReviewStatus(ReviewStatus reviewStatus) {
        this.reviewStatus = reviewStatus;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
