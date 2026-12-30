-- The platform owns the initial Basic revision. Subsequent revisions have a real administrator.
SET LOCAL search_path = voice_agent_platform, pg_catalog;
ALTER TABLE credit_plans ALTER COLUMN created_by DROP NOT NULL, ALTER COLUMN updated_by DROP NOT NULL;
ALTER TABLE credit_plans ADD COLUMN starter boolean NOT NULL DEFAULT false;
CREATE UNIQUE INDEX one_starter_plan ON credit_plans (starter) WHERE starter;
ALTER TABLE tenants ADD COLUMN plan_id uuid REFERENCES credit_plans(id),
    ADD COLUMN trial_status varchar(20) NOT NULL DEFAULT 'PENDING' CHECK (trial_status IN ('PENDING','APPROVED','REJECTED')),
    ADD COLUMN trial_reviewed_at timestamptz,
    ADD COLUMN trial_reviewed_by uuid REFERENCES users(id),
    ADD CONSTRAINT trial_review_time CHECK ((trial_status = 'PENDING') = (trial_reviewed_at IS NULL));

-- A system-authorized rollout credit has no administrator identity. Keep all other ledger checks.
ALTER TABLE wallet_transactions DROP CONSTRAINT wallet_transactions_check;
ALTER TABLE wallet_transactions ADD CONSTRAINT wallet_transaction_reference CHECK (
    (kind='CREDIT' AND credit_key IS NOT NULL AND call_id IS NULL
        AND (credited_by IS NOT NULL OR (credit_key='trial-usd-v1' AND amount_minor=1000)))
    OR (kind<>'CREDIT' AND credit_key IS NULL AND credited_by IS NULL AND call_id IS NOT NULL)
);

UPDATE wallet_settings SET enabled=true, currency='USD', rate_per_minute_minor=20, max_call_seconds=300,
    updated_at=now(), updated_by=NULL
WHERE singleton AND (currency IS NULL OR currency='USD')
    AND NOT EXISTS (SELECT 1 FROM wallets WHERE currency <> 'USD');

INSERT INTO credit_plans(name, description, currency, price_minor, credits, wallet_credit_minor,
    rate_per_minute_minor, max_call_seconds, status, starter)
SELECT 'Basic', 'Prepaid calling with a five-minute limit per call.', 'USD', 500, 100, 500,
    20, 300, 'PUBLISHED', true FROM wallet_settings WHERE currency='USD';

INSERT INTO credit_plan_revisions(plan_id, version, snapshot)
SELECT id, version, jsonb_build_object('id',id,'name',name,'description',description,'currency',currency,
    'priceMinor',price_minor,'credits',credits,'walletCreditMinor',wallet_credit_minor,
    'ratePerMinuteMinor',rate_per_minute_minor,'maxCallSeconds',max_call_seconds,'featured',featured,
    'status',status,'version',version,'createdAt',created_at,'updatedAt',updated_at,'createdBy',NULL,'updatedBy',NULL)
FROM credit_plans WHERE starter;

UPDATE tenants SET plan_id=(SELECT id FROM credit_plans WHERE starter) WHERE plan_id IS NULL;
