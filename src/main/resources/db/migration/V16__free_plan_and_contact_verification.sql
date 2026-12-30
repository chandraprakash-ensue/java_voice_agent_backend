SET LOCAL search_path = voice_agent_platform, pg_catalog;

ALTER TABLE credit_plans ADD COLUMN agent_limit integer NOT NULL DEFAULT 1 CHECK (agent_limit BETWEEN 1 AND 10000);
ALTER TABLE credit_plans ALTER COLUMN credits DROP NOT NULL;
ALTER TABLE credit_plans DROP CONSTRAINT credit_plans_price_minor_check;


-- V15 assigned its starter automatically. Preserve every explicitly assigned non-starter.
CREATE TEMP TABLE previous_starter ON COMMIT DROP AS SELECT id FROM credit_plans WHERE starter;
UPDATE credit_plans SET starter=false, agent_limit=2, wallet_credit_minor=price_minor,
    version=version+1, updated_at=now() WHERE id IN (SELECT id FROM previous_starter);
INSERT INTO credit_plans(name, description, currency, price_minor, wallet_credit_minor,
    rate_per_minute_minor, max_call_seconds, agent_limit, status, starter)
SELECT 'Free', 'One agent and a one-time $10 allowance after organisation review.', 'USD', 0, 1000,
    30, 250, 1, 'PUBLISHED', true FROM wallet_settings WHERE currency='USD';

ALTER TABLE credit_plans ADD CONSTRAINT plan_price_check CHECK (
    (starter AND price_minor = 0 AND wallet_credit_minor = 1000)
    OR (NOT starter AND price_minor BETWEEN 1 AND 9007199254740991)
);

UPDATE tenants SET plan_id=(SELECT id FROM credit_plans WHERE starter)
WHERE (plan_id IS NULL OR plan_id IN (SELECT id FROM previous_starter))
    AND EXISTS (SELECT 1 FROM credit_plans WHERE starter);

INSERT INTO credit_plan_revisions(plan_id, version, snapshot)
SELECT id, version, jsonb_build_object('id',id,'name',name,'description',description,'currency',currency,
    'priceMinor',price_minor,'walletCreditMinor',wallet_credit_minor,'agentLimit',agent_limit,'starter',starter,
    'ratePerMinuteMinor',rate_per_minute_minor,'maxCallSeconds',max_call_seconds,'featured',featured,
    'status',status,'version',version,'createdAt',created_at,'updatedAt',updated_at,
    'createdBy',created_by,'updatedBy',updated_by)
FROM credit_plans WHERE starter OR id IN (SELECT id FROM previous_starter);

ALTER TABLE tenants DROP CONSTRAINT tenants_review_status_check;
ALTER TABLE tenants ADD CONSTRAINT tenants_review_status_check
    CHECK (review_status IN ('NOT_SUBMITTED','PENDING','APPROVED','REJECTED'));
UPDATE tenants SET review_status='NOT_SUBMITTED'
WHERE status='PENDING_VERIFICATION' AND review_status='PENDING';

CREATE TABLE contact_verifications (
    user_id uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    email_hash varchar(255),
    email_sent_at timestamptz,
    email_attempts integer NOT NULL DEFAULT 0,
    sms_sent_at timestamptz,
    sms_attempts integer NOT NULL DEFAULT 0,
    sms_sid varchar(64)
);
ALTER TABLE contact_verifications ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON contact_verifications FROM PUBLIC;
DO $$
DECLARE api_role text;
BEGIN
    FOR api_role IN SELECT rolname FROM pg_roles WHERE rolname IN ('anon', 'authenticated')
    LOOP
        EXECUTE format('REVOKE ALL ON contact_verifications FROM %I', api_role);
    END LOOP;
END $$;
