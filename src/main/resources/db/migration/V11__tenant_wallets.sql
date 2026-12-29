CREATE TABLE voice_agent_platform.wallets (
    tenant_id UUID PRIMARY KEY REFERENCES voice_agent_platform.tenants(id),
    currency VARCHAR(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    balance_minor BIGINT NOT NULL DEFAULT 0 CHECK (balance_minor BETWEEN 0 AND 9007199254740991),
    reserved_minor BIGINT NOT NULL DEFAULT 0 CHECK (reserved_minor BETWEEN 0 AND balance_minor)
);

-- A hold must reference a call owned by the same tenant as its wallet.
ALTER TABLE voice_agent_platform.call_logs ADD CONSTRAINT call_logs_tenant_id_id_unique UNIQUE (tenant_id, id);

CREATE TABLE voice_agent_platform.wallet_holds (
    call_id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES voice_agent_platform.wallets(tenant_id),
    rate_per_minute_minor BIGINT NOT NULL CHECK (rate_per_minute_minor > 0),
    max_seconds INTEGER NOT NULL CHECK (max_seconds BETWEEN 1 AND 14400),
    amount_minor BIGINT NOT NULL CHECK (amount_minor > 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    settled_at TIMESTAMPTZ,
    charged_minor BIGINT,
    FOREIGN KEY (tenant_id, call_id) REFERENCES voice_agent_platform.call_logs(tenant_id, id),
    UNIQUE (tenant_id, call_id),
    CHECK ((settled_at IS NULL AND charged_minor IS NULL) OR
           (settled_at IS NOT NULL AND charged_minor IS NOT NULL AND charged_minor BETWEEN 0 AND amount_minor))
);

CREATE TABLE voice_agent_platform.wallet_transactions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES voice_agent_platform.wallets(tenant_id),
    kind VARCHAR(12) NOT NULL CHECK (kind IN ('CREDIT', 'HOLD', 'CHARGE', 'RELEASE')),
    amount_minor BIGINT NOT NULL CHECK (amount_minor > 0),
    call_id UUID,
    credit_key VARCHAR(128),
    credited_by UUID REFERENCES voice_agent_platform.users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, call_id) REFERENCES voice_agent_platform.wallet_holds(tenant_id, call_id),
    UNIQUE (tenant_id, credit_key),
    UNIQUE (call_id, kind),
    CHECK ((kind = 'CREDIT' AND credit_key IS NOT NULL AND credited_by IS NOT NULL AND call_id IS NULL)
        OR (kind <> 'CREDIT' AND credit_key IS NULL AND credited_by IS NULL AND call_id IS NOT NULL))
);

CREATE INDEX idx_wallet_transactions_tenant_time
    ON voice_agent_platform.wallet_transactions(tenant_id, created_at DESC, id DESC);

ALTER TABLE voice_agent_platform.wallets ENABLE ROW LEVEL SECURITY;
ALTER TABLE voice_agent_platform.wallet_holds ENABLE ROW LEVEL SECURITY;
ALTER TABLE voice_agent_platform.wallet_transactions ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON voice_agent_platform.wallets, voice_agent_platform.wallet_holds,
    voice_agent_platform.wallet_transactions FROM PUBLIC;

DO $$
DECLARE
    api_role TEXT;
BEGIN
    FOR api_role IN SELECT rolname FROM pg_roles WHERE rolname IN ('anon', 'authenticated')
    LOOP
        EXECUTE format('REVOKE ALL ON voice_agent_platform.wallets, voice_agent_platform.wallet_holds, voice_agent_platform.wallet_transactions FROM %I', api_role);
    END LOOP;
END $$;
