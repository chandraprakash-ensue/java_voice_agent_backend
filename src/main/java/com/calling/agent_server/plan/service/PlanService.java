package com.calling.agent_server.plan.service;

import com.calling.agent_server.common.dto.PageResponse;
import com.calling.agent_server.plan.dto.AdminPlanResponse;
import com.calling.agent_server.plan.dto.CreatePlanRequest;
import com.calling.agent_server.plan.dto.PlanResponse;
import com.calling.agent_server.plan.dto.UpdatePlanRequest;
import com.calling.agent_server.plan.entity.CreditPlan;
import com.calling.agent_server.plan.entity.CreditPlanRevision;
import com.calling.agent_server.plan.enums.PlanStatus;
import com.calling.agent_server.plan.repository.CreditPlanRepository;
import com.calling.agent_server.plan.repository.CreditPlanRevisionRepository;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.enums.Role;
import com.calling.agent_server.user.repository.UserRepository;
import com.calling.agent_server.wallet.entity.Wallet;
import com.calling.agent_server.wallet.entity.WalletSettings;
import com.calling.agent_server.wallet.repository.WalletRepository;
import com.calling.agent_server.wallet.repository.WalletSettingsRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.util.Currency;
import java.util.Objects;
import java.util.UUID;

@Service
public class PlanService {
    private static final Sort CATALOG_ORDER = Sort.by(Sort.Order.desc("featured"), Sort.Order.asc("id"));

    private final CreditPlanRepository plans;
    private final CreditPlanRevisionRepository revisions;
    private final UserRepository users;
    private final WalletRepository wallets;
    private final WalletSettingsRepository settings;
    private final JsonMapper json;

    public PlanService(CreditPlanRepository plans, CreditPlanRevisionRepository revisions, UserRepository users,
                       WalletRepository wallets, WalletSettingsRepository settings, JsonMapper json) {
        this.plans = plans;
        this.revisions = revisions;
        this.users = users;
        this.wallets = wallets;
        this.settings = settings;
        this.json = json;
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public PageResponse<AdminPlanResponse> catalog(Authentication authentication, PlanStatus status, int page, int size) {
        account(authentication, Role.SUPER_ADMIN);
        var request = PageRequest.of(page, size, CATALOG_ORDER);
        var result = status == null ? plans.findAll(request) : plans.findAllByStatus(status, request);
        return PageResponse.from(result.map(AdminPlanResponse::from));
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public AdminPlanResponse get(Authentication authentication, UUID id) {
        account(authentication, Role.SUPER_ADMIN);
        return AdminPlanResponse.from(plans.findById(id).orElseThrow(this::unavailable));
    }

    @Transactional
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public AdminPlanResponse create(Authentication authentication, CreatePlanRequest request) {
        User actor = account(authentication, Role.SUPER_ADMIN);
        WalletSettings defaults = requireCurrency(request.currency());
        if (request.ratePerMinuteMinor() == null && defaults.getRatePerMinuteMinor() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Supply a per-minute rate or set platform pricing");
        }
        CreditPlan plan = new CreditPlan(request.currency(), actor);
        plan.update(request.name(), request.description(), request.priceMinor().longValueExact(),
                request.agentLimit() == null ? 1 : request.agentLimit(),
                request.ratePerMinuteMinor() == null ? defaults.getRatePerMinuteMinor() : request.ratePerMinuteMinor().longValueExact(),
                request.maxCallSeconds() == null ? defaults.getMaxCallSeconds() : request.maxCallSeconds().intValueExact(),
                Boolean.TRUE.equals(request.featured()), PlanStatus.DRAFT, actor);
        return save(plan);
    }

    @Transactional
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public AdminPlanResponse update(Authentication authentication, UUID id, UpdatePlanRequest request) {
        User actor = account(authentication, Role.SUPER_ADMIN);
        CreditPlan plan = plans.findById(id).orElseThrow(this::unavailable);
        if (plan.getVersion() != request.version().longValueExact()) {
            throw new ObjectOptimisticLockingFailureException(CreditPlan.class, id);
        }
        if (request.currency() != null && !plan.getCurrency().equals(request.currency())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Create a new plan to change currency");
        }
        PlanStatus status = Objects.requireNonNullElse(request.status(), plan.getStatus());
        if (plan.isStarter() && (request.priceMinor() != null || request.agentLimit() != null
                || request.ratePerMinuteMinor() != null || request.maxCallSeconds() != null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Free plan terms are fixed");
        }
        if (plan.isStarter() && status != PlanStatus.PUBLISHED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The default plan must stay published");
        }
        if (status == PlanStatus.PUBLISHED) requireCurrency(plan.getCurrency());
        plan.update(Objects.requireNonNullElse(request.name(), plan.getName()),
                Objects.requireNonNullElse(request.description(), plan.getDescription()),
                request.priceMinor() == null ? plan.getPriceMinor() : request.priceMinor().longValueExact(),
                request.agentLimit() == null ? plan.getAgentLimit() : request.agentLimit(),
                request.ratePerMinuteMinor() == null ? plan.getRatePerMinuteMinor() : request.ratePerMinuteMinor().longValueExact(),
                request.maxCallSeconds() == null ? plan.getMaxCallSeconds() : request.maxCallSeconds().intValueExact(),
                Objects.requireNonNullElse(request.featured(), plan.isFeatured()), status, actor);
        return save(plan);
    }

    private AdminPlanResponse save(CreditPlan plan) {
        boolean creating = plan.getId() == null;
        long before = plan.getVersion();
        plans.saveAndFlush(plan);
        AdminPlanResponse result = AdminPlanResponse.from(plan);
        if (creating || before != plan.getVersion()) {
            revisions.save(new CreditPlanRevision(plan, json.valueToTree(result)));
        }
        return result;
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    public PageResponse<PlanResponse> published(Authentication authentication, int page, int size) {
        String currency = tenantCurrency(authentication);
        var result = plans.findAllByStatusAndCurrency(PlanStatus.PUBLISHED, currency, PageRequest.of(page, size, CATALOG_ORDER));
        return PageResponse.from(result.map(PlanResponse::from));
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    public PlanResponse publishedPlan(Authentication authentication, UUID id) {
        return plans.findByIdAndStatusAndCurrency(id, PlanStatus.PUBLISHED, tenantCurrency(authentication))
                .map(PlanResponse::from).orElseThrow(this::unavailable);
    }

    private String tenantCurrency(Authentication authentication) {
        var tenant = account(authentication, Role.TENANT_ADMIN).getTenant();
        if (tenant == null || tenant.getStatus() != TenantStatus.ACTIVE && tenant.getStatus() != TenantStatus.PENDING_VERIFICATION) {
            throw new AccessDeniedException("Inactive tenant");
        }
        return wallets.findById(tenant.getId()).map(Wallet::getCurrency)
                .orElseGet(() -> settings.findById(true).orElseThrow().getCurrency());
    }

    private User account(Authentication authentication, Role role) {
        return users.findById(UUID.fromString(authentication.getName()))
                .filter(user -> user.isEnabled() && user.getRole() == role)
                .orElseThrow(() -> new AccessDeniedException("Account unavailable"));
    }

    private WalletSettings requireCurrency(String currency) {
        try {
            if (Currency.getInstance(currency).getDefaultFractionDigits() < 0) throw new IllegalArgumentException();
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported currency");
        }
        WalletSettings defaults = settings.findForReservationBySingleton(true).orElseThrow();
        if (!currency.equals(defaults.getCurrency())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Plan currency must match platform wallet settings");
        }
        return defaults;
    }

    private ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Plan unavailable");
    }
}
