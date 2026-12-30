package com.calling.agent_server.wallet.controller;

import com.calling.agent_server.common.dto.PageResponse;
import com.calling.agent_server.config.OpenApiConfig;
import com.calling.agent_server.wallet.dto.WalletPricingResponse;
import com.calling.agent_server.wallet.dto.WalletBalanceResponse;
import com.calling.agent_server.wallet.dto.WalletTransactionResponse;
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

    @PostMapping("/admin/tenants/{tenantId}/wallet/trial-review")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Operation(summary = "Approve or reject the one-time USD 10 trial")
    public WalletBalanceResponse reviewTrial(Authentication authentication, @PathVariable UUID tenantId,
            @Valid @RequestBody TrialDecision request) {
        return wallet.reviewTrial(authentication, tenantId,
                com.calling.agent_server.tenant.enums.ReviewStatus.valueOf(request.decision()));
    }

    public record TrialDecision(@jakarta.validation.constraints.NotNull
            @jakarta.validation.constraints.Pattern(regexp = "APPROVED|REJECTED") String decision) {}
}
