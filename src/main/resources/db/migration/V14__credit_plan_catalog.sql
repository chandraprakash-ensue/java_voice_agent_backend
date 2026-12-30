CREATE TABLE voice_agent_platform.credit_plans (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name VARCHAR(60) NOT NULL CHECK (length(btrim(name)) > 0),
    description VARCHAR(240) NOT NULL CHECK (length(btrim(description)) > 0),
    currency VARCHAR(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    price_minor BIGINT NOT NULL CHECK (price_minor BETWEEN 1 AND 9007199254740991),
    credits BIGINT NOT NULL CHECK (credits BETWEEN 1 AND 9007199254740991),
    wallet_credit_minor BIGINT NOT NULL CHECK (wallet_credit_minor BETWEEN 1 AND 9007199254740991),
    rate_per_minute_minor BIGINT NOT NULL CHECK (rate_per_minute_minor BETWEEN 1 AND 1000000000),
    max_call_seconds INTEGER NOT NULL CHECK (max_call_seconds BETWEEN 1 AND 14400),
    featured BOOLEAN NOT NULL DEFAULT false,
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version BETWEEN 0 AND 9007199254740991),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by UUID NOT NULL REFERENCES voice_agent_platform.users(id),
    updated_by UUID NOT NULL REFERENCES voice_agent_platform.users(id)
);

CREATE INDEX idx_credit_plans_catalog ON voice_agent_platform.credit_plans
    (status, currency, featured DESC, id);

-- Each committed plan version has a permanent administrative snapshot.
CREATE TABLE voice_agent_platform.credit_plan_revisions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    plan_id UUID NOT NULL REFERENCES voice_agent_platform.credit_plans(id),
    version BIGINT NOT NULL,
    snapshot JSONB NOT NULL,
    UNIQUE (plan_id, version)
);

ALTER TABLE voice_agent_platform.credit_plans ENABLE ROW LEVEL SECURITY;
ALTER TABLE voice_agent_platform.credit_plan_revisions ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON voice_agent_platform.credit_plans, voice_agent_platform.credit_plan_revisions FROM PUBLIC;

DO $$
DECLARE
    api_role TEXT;
BEGIN
    FOR api_role IN SELECT rolname FROM pg_roles WHERE rolname IN ('anon', 'authenticated')
    LOOP
        EXECUTE format('REVOKE ALL ON voice_agent_platform.credit_plans, voice_agent_platform.credit_plan_revisions FROM %I', api_role);
    END LOOP;
END $$;
