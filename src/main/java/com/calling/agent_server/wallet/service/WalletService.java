package com.calling.agent_server.wallet.service;

import com.calling.agent_server.call.entity.CallLog;
import com.calling.agent_server.call.enums.CallDirection;
import com.calling.agent_server.call.enums.CallStatus;
import com.calling.agent_server.common.dto.PageResponse;
import com.calling.agent_server.tenant.entity.Tenant;
import com.calling.agent_server.tenant.enums.TenantStatus;
import com.calling.agent_server.tenant.repository.TenantRepository;
import com.calling.agent_server.user.entity.User;
import com.calling.agent_server.user.enums.Role;
import com.calling.agent_server.user.repository.UserRepository;
import com.calling.agent_server.wallet.dto.WalletBalanceResponse;
import com.calling.agent_server.wallet.dto.WalletPricingResponse;
import com.calling.agent_server.wallet.dto.WalletTransactionResponse;
import com.calling.agent_server.wallet.entity.TenantPricing;
import com.calling.agent_server.wallet.entity.Wallet;
import com.calling.agent_server.wallet.entity.WalletHold;
import com.calling.agent_server.wallet.entity.WalletSettings;
import com.calling.agent_server.wallet.entity.WalletTransaction;
import com.calling.agent_server.wallet.enums.WalletTransactionKind;
import com.calling.agent_server.wallet.repository.TenantPricingRepository;
import com.calling.agent_server.wallet.repository.WalletHoldRepository;
import com.calling.agent_server.wallet.repository.WalletRepository;
import com.calling.agent_server.wallet.repository.WalletSettingsRepository;
import com.calling.agent_server.wallet.repository.WalletTransactionRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.calling.agent_server.plan.repository.CreditPlanRepository;
import com.calling.agent_server.tenant.enums.ReviewStatus;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.UUID;

@Service
public class WalletService {
    public static final long MAX_BALANCE_MINOR = 9_007_199_254_740_991L;
    private final CreditPlanRepository plans;
    private final WalletRepository wallets;
    private final WalletSettingsRepository settings;
    private final TenantPricingRepository tenantPricing;
    private final WalletHoldRepository holds;
    private final WalletTransactionRepository transactions;
    private final UserRepository users;
    private final TenantRepository tenants;

    public WalletService(CreditPlanRepository plans, WalletRepository wallets, WalletSettingsRepository settings,
                         TenantPricingRepository tenantPricing, WalletHoldRepository holds,
                         WalletTransactionRepository transactions, UserRepository users, TenantRepository tenants) {
        this.plans = plans;
        this.wallets = wallets;
        this.settings = settings;
        this.tenantPricing = tenantPricing;
        this.holds = holds;
        this.transactions = transactions;
        this.users = users;
        this.tenants = tenants;
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public WalletPricingResponse settings(Authentication authentication, UUID tenant) {
        if (tenant == null) account(authentication, Role.SUPER_ADMIN);
        else requireAdminTenant(authentication, tenant);
        return pricing(defaults(), tenant);
    }

    private void requireAdminTenant(Authentication authentication, UUID tenant) {
        account(authentication, Role.SUPER_ADMIN);
        if (!tenants.existsById(tenant)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Tenant not found");
        }
    }

    @Transactional
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public WalletPricingResponse saveSettings(Authentication authentication, boolean enabled, String currency, long rate, int seconds) {
        User actor = account(authentication, Role.SUPER_ADMIN);
        try {
            if (Currency.getInstance(currency).getDefaultFractionDigits() < 0) throw new IllegalArgumentException();
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported currency");
        }
        validatePricing(rate, seconds);
        WalletSettings defaults = settings.findForUpdateBySingleton(true).orElseThrow();
        if (wallets.existsByCurrencyNot(currency)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Existing wallets lock the currency");
        }
        defaults.update(enabled, currency, rate, seconds, actor);
        return pricing(settings.saveAndFlush(defaults), null);
    }

    @Transactional
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public WalletPricingResponse saveTenantPricing(Authentication authentication, UUID tenant, long rate, int seconds) {
        User actor = account(authentication, Role.SUPER_ADMIN);
        validatePricing(rate, seconds);
        Tenant owner = lockTenant(tenant);
        WalletSettings defaults = settings.findForUpdateBySingleton(true).orElseThrow();
        if (defaults.getCurrency() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Save platform pricing first");
        }
        TenantPricing override = tenantPricing.findById(tenant).orElseGet(() -> new TenantPricing(owner));
        override.update(rate, seconds, actor);
        tenantPricing.saveAndFlush(override);
        return pricing(defaults, tenant);
    }

    @Transactional
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public WalletPricingResponse resetTenantPricing(Authentication authentication, UUID tenant) {
        account(authentication, Role.SUPER_ADMIN);
        lockTenant(tenant);
        WalletSettings defaults = settings.findForUpdateBySingleton(true).orElseThrow();
        tenantPricing.deleteById(tenant);
        return pricing(defaults, tenant);
    }

    private WalletSettings defaults() {
        return settings.findById(true).orElseThrow();
    }

    private WalletPricingResponse pricing(WalletSettings defaults, UUID tenant) {
        TenantPricing override = tenant == null ? null : tenantPricing.findById(tenant).orElse(null);
        if (override == null && tenant != null) {
            var plan = tenants.findById(tenant).map(Tenant::getPlanId).flatMap(plans::findById).orElse(null);
            if (plan != null && plan.getCurrency().equals(defaults.getCurrency())) {
                return new WalletPricingResponse(defaults.isEnabled(), defaults.getCurrency(),
                        plan.getRatePerMinuteMinor(), plan.getMaxCallSeconds(), false,
                        wallets.count() > 0, plan.getUpdatedAt());
            }
        }
        return new WalletPricingResponse(defaults.isEnabled(), defaults.getCurrency(),
                override == null ? defaults.getRatePerMinuteMinor() : Long.valueOf(override.getRatePerMinuteMinor()),
                override == null ? defaults.getMaxCallSeconds() : override.getMaxCallSeconds(),
                override != null, wallets.count() > 0,
                override == null ? defaults.getUpdatedAt() : override.getUpdatedAt());
    }

    private void validatePricing(long rate, int seconds) {
        if (rate < 1 || rate > 1_000_000_000 || seconds < 1 || seconds > 14_400) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid wallet rate or call limit");
        }
    }

    private Tenant lockTenant(UUID tenant) {
        return tenants.findByIdForUpdate(tenant)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Tenant not found"));
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    public WalletBalanceResponse balance(Authentication authentication) {
        return balanceFor(tenantId(authentication));
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public WalletBalanceResponse tenantBalance(Authentication authentication, UUID tenant) {
        requireAdminTenant(authentication, tenant);
        return balanceFor(tenant);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public PageResponse<WalletTransactionResponse> tenantTransactions(Authentication authentication,
            UUID tenant, int page, int size) {
        requireAdminTenant(authentication, tenant);
        return transactionPage(tenant, page, size, true);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    public PageResponse<WalletTransactionResponse> transactions(Authentication authentication, int page, int size) {
        return transactionPage(tenantId(authentication), page, size, false);
    }

    private PageResponse<WalletTransactionResponse> transactionPage(UUID tenant, int page, int size, boolean admin) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid wallet page");
        }
        var entries = transactions.findAllByWallet_TenantIdOrderByCreatedAtDescIdDesc(tenant, PageRequest.of(page, size));
        return PageResponse.from(entries.map(entry -> new WalletTransactionResponse(
                entry.getId(), entry.getKind().name(), entry.getAmountMinor(), entry.getCallId(), entry.getCreatedAt(),
                entry.getKind() == WalletTransactionKind.CREDIT ? (TRIAL_KEY.equals(entry.getCreditKey()) ? "TRIAL" : "MANUAL") : null,
                admin ? entry.getCreditKey() : null, admin ? entry.getCreditedById() : null)));
    }

    private static final String TRIAL_KEY = "trial-usd-v1";

    @Transactional
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public WalletBalanceResponse reviewTrial(Authentication authentication, UUID tenant, ReviewStatus decision) {
        User reviewer = account(authentication, Role.SUPER_ADMIN);
        Tenant owner = lockTenant(tenant);
        if (decision != ReviewStatus.APPROVED && decision != ReviewStatus.REJECTED) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A final trial decision is required");
        }
        if (owner.getTrialStatus() == decision) return balanceFor(tenant);
        if (owner.getTrialStatus() != ReviewStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Trial already reviewed");
        }
        if (owner.getStatus() != TenantStatus.ACTIVE || users.findAllUserByTenant_Id(tenant).stream()
                .noneMatch(u -> u.isEnabled() && u.getRole() == Role.TENANT_ADMIN
                        && u.getEmailVerifiedAt() != null && u.getPhoneVerifiedAt() != null)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email and phone verification are required");
        }
        if (decision == ReviewStatus.APPROVED) {
            if (!"USD".equals(defaults().getCurrency()) || owner.getStatus() == TenantStatus.CLOSED
                    || owner.getStatus() == TenantStatus.SUSPENDED) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Tenant is ineligible for the USD trial");
            }
            credit(authentication, tenant, TRIAL_KEY, 1000);
        }
        owner.reviewTrial(decision, reviewer.getId());
        owner.setReviewStatus(decision);
        return balanceFor(tenant);
    }

    @Transactional
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    public WalletBalanceResponse credit(Authentication authentication, UUID tenant, String idempotencyKey, long amount) {
        User creditedBy = account(authentication, Role.SUPER_ADMIN);
        if (idempotencyKey == null || !idempotencyKey.matches("[A-Za-z0-9._-]{1,128}")
                || amount < 1 || amount > MAX_BALANCE_MINOR) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid credit amount or idempotency key");
        }
        // The tenant lock serializes creation of the first wallet, before a wallet row exists.
        Tenant owner = lockTenant(tenant);
        WalletSettings defaults = settings.findForReservationBySingleton(true).orElseThrow();
        if (!defaults.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Wallet funding is disabled");
        }
        Wallet wallet = wallets.findLockedByTenantId(tenant)
                .orElseGet(() -> wallets.save(new Wallet(owner, defaults.getCurrency())));
        if (!defaults.getCurrency().equals(wallet.getCurrency())) throw currencyConflict();

        var existing = transactions.findByWallet_TenantIdAndCreditKey(tenant, idempotencyKey);
        if (existing.isPresent()) {
            if (existing.get().getAmountMinor() != amount) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency-Key already used");
            }
            return balanceFor(tenant);
        }
        if (amount > MAX_BALANCE_MINOR - wallet.getBalanceMinor()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Wallet balance limit exceeded");
        }
        wallet.credit(amount);
        transactions.save(WalletTransaction.credit(wallet, amount, idempotencyKey, creditedBy));
        return balanceFor(tenant);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Quote quote(UUID tenant) {
        WalletPricingResponse policy = pricing(settings.findForReservationBySingleton(true).orElseThrow(), tenant);
        if (!policy.enabled()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Outbound wallet billing is paused");
        }
        long rate = policy.ratePerMinuteMinor();
        int maxSeconds = policy.maxCallSeconds();
        long amount = cost(rate, BigDecimal.valueOf(maxSeconds));
        Wallet wallet = wallets.findLockedByTenantId(tenant).orElseThrow(this::insufficient);
        if (!policy.currency().equals(wallet.getCurrency())) throw currencyConflict();
        if (wallet.getAvailableMinor() < amount) throw insufficient();

        return new Quote(policy.currency(), rate, maxSeconds, amount);
    }

    public record Quote(String currency, long rate, int seconds, long amount) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public void reserve(CallLog call, Quote quote) {
        UUID tenant = call.getTenant().getId();
        Wallet wallet = wallets.findLockedByTenantId(tenant).orElseThrow(this::insufficient);
        long amount = quote.amount();
        if (wallet.getAvailableMinor() < amount) throw insufficient();
        wallet.reserve(amount);
        WalletHold hold = holds.save(new WalletHold(call, wallet, quote.rate(), quote.seconds(), amount));
        transactions.save(WalletTransaction.forCall(hold, WalletTransactionKind.HOLD, amount));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void settle(CallLog call) {
        if (call.getDirection() != CallDirection.OUTBOUND || !terminal(call.getStatus())) return;
        BigDecimal duration = call.getDurationSeconds();
        if (duration == null) {
            // A completed or answered call may still receive its duration in a later event.
            if (call.getStatus() == CallStatus.COMPLETED || call.getAnsweredAt() != null) return;
            duration = BigDecimal.ZERO;
        }

        UUID tenant = call.getTenant().getId();
        UUID callId = call.getId();
        WalletHold hold = holds.findLockedByCallIdAndWallet_TenantIdAndSettledAtIsNull(callId, tenant).orElse(null);
        if (hold == null) return;

        Wallet wallet = wallets.findLockedByTenantId(tenant).orElseThrow();
        long charged = cost(hold.getRatePerMinuteMinor(), duration.min(BigDecimal.valueOf(hold.getMaxSeconds())));
        wallet.settle(hold.getAmountMinor(), charged);
        hold.settle(charged);
        if (charged > 0) {
            transactions.save(WalletTransaction.forCall(hold, WalletTransactionKind.CHARGE, charged));
        }
        long released = hold.getAmountMinor() - charged;
        if (released > 0) {
            transactions.save(WalletTransaction.forCall(hold, WalletTransactionKind.RELEASE, released));
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hasOpenHold(UUID callId) {
        return holds.existsByCallIdAndSettledAtIsNull(callId);
    }

    private static boolean terminal(CallStatus status) {
        return switch (status) {
            case COMPLETED, FAILED, NOT_CONNECTED, BUSY, NO_ANSWER, CANCELED -> true;
            default -> false;
        };
    }

    private static long cost(long rate, BigDecimal durationSeconds) {
        return durationSeconds.multiply(BigDecimal.valueOf(rate)).divide(BigDecimal.valueOf(60), 0, RoundingMode.CEILING)
                .longValueExact();
    }

    private WalletBalanceResponse balanceFor(UUID tenant) {
        WalletPricingResponse policy = pricing(defaults(), tenant);
        Wallet wallet = wallets.findById(tenant).orElse(null);
        Tenant owner = tenants.findById(tenant).orElseThrow();
        var plan = java.util.Optional.ofNullable(owner.getPlanId()).flatMap(plans::findById).orElse(null);
        boolean enabled = policy.enabled();
        return new WalletBalanceResponse(enabled, wallet == null ? policy.currency() : wallet.getCurrency(),
                wallet == null ? 0 : wallet.getBalanceMinor(),
                wallet == null ? 0 : wallet.getReservedMinor(),
                wallet == null ? 0 : wallet.getAvailableMinor(),
                enabled ? policy.ratePerMinuteMinor() : null, enabled ? policy.maxCallSeconds() : null,
                enabled ? cost(policy.ratePerMinuteMinor(), BigDecimal.valueOf(policy.maxCallSeconds())) : null,
                plan == null ? null : plan.getName(), owner.getTrialStatus().name(),
                plan == null ? null : plan.getAgentLimit(), owner.getReviewStatus().name(), owner.getStatus().name());
    }

    private UUID tenantId(Authentication authentication) {
        User user = account(authentication, Role.TENANT_ADMIN);
        if (user.getTenant() == null || (user.getTenant().getStatus() != TenantStatus.ACTIVE
                && user.getTenant().getStatus() != TenantStatus.PENDING_VERIFICATION)) {
            throw new AccessDeniedException("Inactive tenant");
        }
        return user.getTenant().getId();
    }

    private User account(Authentication authentication, Role role) {
        return users.findById(UUID.fromString(authentication.getName()))
                .filter(user -> user.isEnabled() && user.getRole() == role)
                .orElseThrow(() -> new AccessDeniedException("Account unavailable"));
    }

    private ResponseStatusException insufficient() {
        return new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED, "Insufficient wallet balance");
    }

    private ResponseStatusException currencyConflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Wallet currency differs from configured currency");
    }
}
