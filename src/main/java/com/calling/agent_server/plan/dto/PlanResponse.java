package com.calling.agent_server.plan.dto;

import com.calling.agent_server.plan.entity.CreditPlan;
import com.calling.agent_server.plan.enums.PlanStatus;

import java.util.UUID;

public record PlanResponse(
        UUID id,
        String name,
        String description,
        String currency,
        long priceMinor,
        long credits,
        long walletCreditMinor,
        long ratePerMinuteMinor,
        int maxCallSeconds,
        boolean featured,
        PlanStatus status,
        long version
) {
    public static PlanResponse from(CreditPlan plan) {
        return new PlanResponse(plan.getId(), plan.getName(), plan.getDescription(), plan.getCurrency(),
                plan.getPriceMinor(), plan.getCredits(), plan.getWalletCreditMinor(), plan.getRatePerMinuteMinor(),
                plan.getMaxCallSeconds(), plan.isFeatured(), plan.getStatus(), plan.getVersion());
    }
}
