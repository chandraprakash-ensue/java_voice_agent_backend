CREATE TABLE voice_agent_platform.auth_sessions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES voice_agent_platform.users(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT auth_sessions_expiry_check CHECK (expires_at > created_at)
);

CREATE INDEX idx_auth_sessions_user_id ON voice_agent_platform.auth_sessions(user_id);

CREATE TABLE voice_agent_platform.refresh_tokens (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    session_id UUID NOT NULL REFERENCES voice_agent_platform.auth_sessions(id) ON DELETE CASCADE,
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    used_at TIMESTAMPTZ,
    CONSTRAINT refresh_tokens_hash_check CHECK (token_hash ~ '^[0-9a-f]{64}$')
);

CREATE INDEX idx_refresh_tokens_session_id ON voice_agent_platform.refresh_tokens(session_id);

ALTER TABLE voice_agent_platform.auth_sessions ENABLE ROW LEVEL SECURITY;
ALTER TABLE voice_agent_platform.refresh_tokens ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON voice_agent_platform.auth_sessions, voice_agent_platform.refresh_tokens FROM PUBLIC;

DO $$
DECLARE
    api_role TEXT;
BEGIN
    FOR api_role IN SELECT rolname FROM pg_roles WHERE rolname IN ('anon', 'authenticated')
    LOOP
        EXECUTE format('REVOKE ALL ON voice_agent_platform.auth_sessions, voice_agent_platform.refresh_tokens FROM %I', api_role);
    END LOOP;
END $$;
