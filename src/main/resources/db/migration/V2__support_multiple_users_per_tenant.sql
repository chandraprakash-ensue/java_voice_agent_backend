ALTER TABLE voice_agent_platform.users
DROP CONSTRAINT users_tenant_id_key;

ALTER TABLE voice_agent_platform.users
DROP CONSTRAINT users_check;

ALTER TABLE voice_agent_platform.users
    ADD CONSTRAINT users_role_tenant_check
        CHECK (
            (role = 'SUPER_ADMIN' AND tenant_id IS NULL)
                OR
            (
                role IN ('TENANT_ADMIN', 'TENANT_MEMBER')
                    AND tenant_id IS NOT NULL
                )
            );

CREATE INDEX idx_users_tenant_id
    ON voice_agent_platform.users (tenant_id);