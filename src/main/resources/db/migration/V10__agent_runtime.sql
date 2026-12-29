ALTER TABLE voice_agent_platform.agents
    ADD COLUMN provider_agent_id VARCHAR(128) UNIQUE,
    ADD COLUMN provisioning_status VARCHAR(20) NOT NULL DEFAULT 'UNCONFIGURED',
    ADD COLUMN last_synced_at TIMESTAMPTZ,
    ADD COLUMN provisioned_worker_id TEXT,
    ADD CONSTRAINT agents_provisioning_check CHECK (
        provisioning_status IN ('UNCONFIGURED', 'SYNCING', 'READY', 'FAILED', 'UNCERTAIN', 'STALE')
        AND (provisioning_status <> 'READY' OR
            (provider_agent_id IS NOT NULL AND last_synced_at IS NOT NULL AND provisioned_worker_id IS NOT NULL))
    );
