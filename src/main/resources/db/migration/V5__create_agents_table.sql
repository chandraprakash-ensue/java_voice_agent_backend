CREATE TABLE voice_agent_platform.agents (

                                             id UUID PRIMARY KEY,

                                             tenant_id UUID NOT NULL
                                                 REFERENCES voice_agent_platform.tenants(id),

                                             title VARCHAR(150) NOT NULL,

                                             system_prompt TEXT NOT NULL,

                                             opening_message TEXT NOT NULL,

                                             settings JSONB NOT NULL DEFAULT '{}'::jsonb,

                                             status VARCHAR(20) NOT NULL DEFAULT 'DRAFT',

                                             created_by UUID NOT NULL
                                                 REFERENCES voice_agent_platform.users(id),

                                             created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

                                             updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

                                             CONSTRAINT agents_status_check
                                                 CHECK (status IN ('DRAFT', 'ACTIVE', 'INACTIVE')),

                                             CONSTRAINT agents_settings_check
                                                 CHECK (jsonb_typeof(settings) = 'object')
);

CREATE INDEX idx_agents_tenant_created_at
    ON voice_agent_platform.agents (
                                    tenant_id,
                                    created_at DESC,
                                    id DESC
        );