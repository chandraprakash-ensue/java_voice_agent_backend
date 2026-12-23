-- Remove old constraint
ALTER TABLE voice_agent_platform.tenants
DROP CONSTRAINT tenants_review_status_check;

-- Update existing records
UPDATE voice_agent_platform.tenants
SET review_status = 'PENDING'
WHERE review_status = 'NOT_SUBMITTED';

-- Change default value
ALTER TABLE voice_agent_platform.tenants
    ALTER COLUMN review_status SET DEFAULT 'PENDING';

-- Add updated constraint
ALTER TABLE voice_agent_platform.tenants
    ADD CONSTRAINT tenants_review_status_check
        CHECK (review_status IN ('PENDING', 'APPROVED', 'REJECTED'));