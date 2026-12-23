ALTER TABLE voice_agent_platform.agents
    DROP CONSTRAINT agents_status_check;

UPDATE voice_agent_platform.agents
SET status = CASE status
    WHEN 'ACTIVE' THEN 'PUBLISHED'
    WHEN 'INACTIVE' THEN 'DRAFT'
END
WHERE status IN ('ACTIVE', 'INACTIVE');

ALTER TABLE voice_agent_platform.agents
    ADD CONSTRAINT agents_status_check
        CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED'));
