package com.calling.agent_server.wallet.repository;

import com.calling.agent_server.wallet.entity.TenantPricing;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface TenantPricingRepository extends JpaRepository<TenantPricing, UUID> {
}
