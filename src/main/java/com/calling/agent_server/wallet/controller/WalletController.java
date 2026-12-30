package com.calling.agent_server.wallet.controller;

import com.calling.agent_server.common.dto.PageResponse;
import com.calling.agent_server.config.OpenApiConfig;
import com.calling.agent_server.wallet.dto.WalletPricingResponse;
import com.calling.agent_server.wallet.dto.WalletBalanceResponse;
import com.calling.agent_server.wallet.dto.WalletTransactionResponse;
import com.calling.agent_server.wallet.dto.WalletSettingsRequest;
import com.calling.agent_server.wallet.dto.TenantPricingRequest;
import com.calling.agent_server.wallet.dto.WalletCreditRequest;
import com.calling.agent_server.wallet.service.WalletService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Tenant wallet")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class WalletController {
    private final WalletService wallet;

    public WalletController(WalletService wallet) {
        this.wallet = wallet;
    }

    @GetMapping("/admin/wallet/settings")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Operation(summary = "Read default wallet settings and currency lock")
    public WalletPricingResponse settings(Authentication authentication) {
        return wallet.settings(authentication, null);
    }

    @PutMapping("/admin/wallet/settings")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Operation(summary = "Set billing, currency and default outbound pricing",
            description = "Rates use minor units per minute. Disabling billing pauses new outbound calls and credits. Existing holds keep their original terms.")
    @ApiResponse(responseCode = "409", description = "Existing wallets prevent a currency change")
    public WalletPricingResponse saveSettings(Authentication authentication, @Valid @RequestBody WalletSettingsRequest request) {
        return wallet.saveSettings(authentication, request.enabled(), request.currency(),
                request.ratePerMinuteMinor().longValueExact(), request.maxCallSeconds().intValueExact());
    }

    @GetMapping("/admin/tenants/{tenantId}/wallet")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Operation(summary = "Read a tenant's wallet as Super Admin",
            description = "Includes available funds, open reservations and effective outbound pricing. An unfunded tenant has a zero balance.")
    @ApiResponse(responseCode = "200", description = "Tenant wallet", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "403", description = "Enabled Super Admin required")
    @ApiResponse(responseCode = "404", description = "Tenant not found")
    public WalletBalanceResponse tenantBalance(Authentication authentication, @PathVariable UUID tenantId) {
        return wallet.tenantBalance(authentication, tenantId);
    }

    @GetMapping("/admin/tenants/{tenantId}/wallet/transactions")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Operation(summary = "List one tenant's wallet transactions as Super Admin",
            description = "Newest first. Page starts at zero, size is 1 to 100. Manual credits include the payment reference and crediting administrator ID.")
    @ApiResponse(responseCode = "200", description = "Tenant ledger page", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid tenant ID or pagination")
    @ApiResponse(responseCode = "403", description = "Enabled Super Admin required")
    @ApiResponse(responseCode = "404", description = "Tenant not found")
    public PageResponse<WalletTransactionResponse> tenantTransactions(Authentication authentication,
            @PathVariable UUID tenantId, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return wallet.tenantTransactions(authentication, tenantId, page, size);
    }

    @GetMapping("/admin/tenants/{tenantId}/wallet/pricing")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Operation(summary = "Read effective pricing for a tenant")
    public WalletPricingResponse tenantPricing(Authentication authentication, @PathVariable UUID tenantId) {
        return wallet.settings(authentication, tenantId);
    }

    @PutMapping("/admin/tenants/{tenantId}/wallet/pricing")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Operation(summary = "Override rate and call limit for a tenant in the platform currency")
    public WalletPricingResponse saveTenantPricing(Authentication authentication, @PathVariable UUID tenantId,
                                                    @Valid @RequestBody TenantPricingRequest request) {
        return wallet.saveTenantPricing(authentication, tenantId, request.ratePerMinuteMinor().longValueExact(),
                request.maxCallSeconds().intValueExact());
    }

    @DeleteMapping("/admin/tenants/{tenantId}/wallet/pricing")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Operation(summary = "Restore platform pricing for a tenant")
    public WalletPricingResponse resetTenantPricing(Authentication authentication, @PathVariable UUID tenantId) {
        return wallet.resetTenantPricing(authentication, tenantId);
    }

    @GetMapping("/wallet")
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    @Operation(summary = "Get the tenant's wallet balance, funds on hold and outbound pricing")
    public WalletBalanceResponse balance(Authentication authentication) {
        return wallet.balance(authentication);
    }

    @GetMapping("/wallet/transactions")
    @PreAuthorize("hasRole('TENANT_ADMIN')")
    @Operation(summary = "List the tenant's credits, call holds, charges and releases")
    public PageResponse<WalletTransactionResponse> transactions(Authentication authentication,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return wallet.transactions(authentication, page, size);
    }

    @PostMapping("/admin/tenants/{tenantId}/wallet/credits")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Operation(summary = "Record a manual credit for a tenant", description = """
            Use only for funds confirmed outside the platform. Amounts are in the currency's smallest unit.
            Reuse the same Idempotency-Key and amount for retries of the same credit.
            """)
    @ApiResponse(responseCode = "200", description = "Credit recorded or already applied", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "409", description = "Credit conflicts with a previous entry or configured balance limit")
    @ApiResponse(responseCode = "503", description = "Wallet funding disabled")
    public WalletBalanceResponse credit(Authentication authentication, @PathVariable UUID tenantId,
            @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody WalletCreditRequest request) {
        return wallet.credit(authentication, tenantId, key, request.amountMinor().longValueExact());
    }
}
