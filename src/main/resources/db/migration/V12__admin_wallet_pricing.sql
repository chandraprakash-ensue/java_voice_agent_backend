CREATE TABLE voice_agent_platform.wallet_settings (
    singleton BOOLEAN PRIMARY KEY DEFAULT true CHECK (singleton),
    enabled BOOLEAN NOT NULL DEFAULT false,
    currency VARCHAR(3) CHECK (currency ~ '^[A-Z]{3}$'),
    rate_per_minute_minor BIGINT CHECK (rate_per_minute_minor BETWEEN 1 AND 1000000000),
    max_call_seconds INTEGER NOT NULL DEFAULT 300 CHECK (max_call_seconds BETWEEN 1 AND 14400),
    updated_by UUID REFERENCES voice_agent_platform.users(id),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (NOT enabled OR (currency IS NOT NULL AND rate_per_minute_minor IS NOT NULL))
);

-- Preserve the currency of any existing wallets without guessing a selling price.
INSERT INTO voice_agent_platform.wallet_settings(currency)
SELECT CASE WHEN count(DISTINCT currency) = 1 THEN min(currency) END
FROM voice_agent_platform.wallets;

CREATE TABLE voice_agent_platform.wallet_tenant_pricing (
    tenant_id UUID PRIMARY KEY REFERENCES voice_agent_platform.tenants(id),
    rate_per_minute_minor BIGINT NOT NULL CHECK (rate_per_minute_minor BETWEEN 1 AND 1000000000),
    max_call_seconds INTEGER NOT NULL CHECK (max_call_seconds BETWEEN 1 AND 14400),
    updated_by UUID NOT NULL REFERENCES voice_agent_platform.users(id),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

ALTER TABLE voice_agent_platform.wallet_settings ENABLE ROW LEVEL SECURITY;
ALTER TABLE voice_agent_platform.wallet_tenant_pricing ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON voice_agent_platform.wallet_settings, voice_agent_platform.wallet_tenant_pricing FROM PUBLIC;

DO $$
DECLARE
    api_role TEXT;
BEGIN
    FOR api_role IN SELECT rolname FROM pg_roles WHERE rolname IN ('anon', 'authenticated')
    LOOP
        EXECUTE format('REVOKE ALL ON voice_agent_platform.wallet_settings, voice_agent_platform.wallet_tenant_pricing FROM %I', api_role);
    END LOOP;
END $$;
