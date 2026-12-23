-- Ensure a call cannot reference an agent from another tenant.

ALTER TABLE voice_agent_platform.agents
    ADD CONSTRAINT agents_tenant_id_id_unique
        UNIQUE (tenant_id, id);


-- 1. Call logs

CREATE TABLE voice_agent_platform.call_logs (

                                                id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

                                                tenant_id UUID NOT NULL
                                                    REFERENCES voice_agent_platform.tenants(id),

                                                agent_id UUID NOT NULL,

                                                call_sid TEXT UNIQUE,

                                                from_number TEXT,
                                                to_number TEXT,
                                                customer_name TEXT,
                                                company_name TEXT,

                                                direction VARCHAR(20) NOT NULL,

                                                status VARCHAR(30) NOT NULL DEFAULT 'QUEUED',

                                                started_at TIMESTAMPTZ,
                                                answered_at TIMESTAMPTZ,
                                                ended_at TIMESTAMPTZ,

                                                duration_seconds NUMERIC,
                                                avg_response_seconds NUMERIC,
                                                avg_route_ms NUMERIC,

                                                turn_count INTEGER NOT NULL DEFAULT 0,

                                                outcome TEXT,
                                                failure_reason TEXT,

                                                metadata JSONB NOT NULL DEFAULT '{}'::jsonb,

                                                call_json_bucket TEXT,
                                                call_json_storage_key TEXT,

                                                created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                                                updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                                                deleted_at TIMESTAMPTZ,

                                                CONSTRAINT call_logs_agent_tenant_fk
                                                    FOREIGN KEY (tenant_id, agent_id)
                                                        REFERENCES voice_agent_platform.agents(tenant_id, id),

                                                CONSTRAINT call_logs_direction_check
                                                    CHECK (direction IN ('INBOUND', 'OUTBOUND')),

                                                CONSTRAINT call_logs_status_check
                                                    CHECK (status IN (
                                                                      'QUEUED',
                                                                      'IN_PROGRESS',
                                                                      'RINGING',
                                                                      'CONNECTED',
                                                                      'COMPLETED',
                                                                      'FAILED',
                                                                      'NOT_CONNECTED',
                                                                      'BUSY',
                                                                      'NO_ANSWER',
                                                                      'CANCELED'
                                                        )),

                                                CONSTRAINT call_logs_metadata_check
                                                    CHECK (jsonb_typeof(metadata) = 'object')
);


-- 2. Individual conversation turns

CREATE TABLE voice_agent_platform.call_turns (

                                                 id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

                                                 call_id UUID NOT NULL
                                                     REFERENCES voice_agent_platform.call_logs(id),

                                                 turn_index INTEGER NOT NULL,

                                                 user_text TEXT NOT NULL DEFAULT '',
                                                 agent_text TEXT NOT NULL DEFAULT '',

                                                 intent TEXT,
                                                 node_before TEXT,
                                                 node_after TEXT,

                                                 response_seconds NUMERIC,
                                                 route_ms NUMERIC,

                                                 interrupted BOOLEAN NOT NULL DEFAULT FALSE,

                                                 created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

                                                 CONSTRAINT call_turns_unique
                                                     UNIQUE (call_id, turn_index)
);


-- 3. Transcript messages

CREATE TABLE voice_agent_platform.call_transcript_lines (

                                                            id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

                                                            call_id UUID NOT NULL
                                                                REFERENCES voice_agent_platform.call_logs(id),

                                                            seq INTEGER NOT NULL,
                                                            role VARCHAR(20) NOT NULL,
                                                            content TEXT NOT NULL,

                                                            offset_ms BIGINT,

                                                            created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

                                                            CONSTRAINT transcript_lines_unique
                                                                UNIQUE (call_id, seq),

                                                            CONSTRAINT transcript_role_check
                                                                CHECK (role IN ('USER', 'AGENT'))
);


-- 4. Recording metadata

CREATE TABLE voice_agent_platform.call_recordings (

                                                      id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

                                                      call_id UUID NOT NULL
                                                          REFERENCES voice_agent_platform.call_logs(id),

                                                      recording_sid TEXT UNIQUE,

                                                      storage_bucket TEXT,
                                                      storage_key TEXT,

                                                      content_type VARCHAR(100),
                                                      size_bytes BIGINT,
                                                      duration_seconds NUMERIC,

                                                      status VARCHAR(20) NOT NULL DEFAULT 'PENDING',

                                                      created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                                                      updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
                                                      deleted_at TIMESTAMPTZ,

                                                      CONSTRAINT recording_storage_unique
                                                          UNIQUE (storage_bucket, storage_key),

                                                      CONSTRAINT recording_status_check
                                                          CHECK (status IN ('PENDING', 'AVAILABLE', 'FAILED')),

                                                      CONSTRAINT recording_available_check
                                                          CHECK (
                                                              status <> 'AVAILABLE'
                                                                  OR (storage_bucket IS NOT NULL AND storage_key IS NOT NULL)
                                                              )
);


-- Indexes

CREATE INDEX idx_call_logs_tenant_created_at
    ON voice_agent_platform.call_logs (
                                       tenant_id, created_at DESC, id DESC
        );

CREATE INDEX idx_call_logs_tenant_agent
    ON voice_agent_platform.call_logs (
                                       tenant_id, agent_id, created_at DESC
        );

CREATE INDEX idx_call_recordings_call_id
    ON voice_agent_platform.call_recordings (call_id);

-- Call history is accessed through the backend. No direct client RLS policies are granted.
ALTER TABLE voice_agent_platform.call_logs ENABLE ROW LEVEL SECURITY;
ALTER TABLE voice_agent_platform.call_turns ENABLE ROW LEVEL SECURITY;
ALTER TABLE voice_agent_platform.call_transcript_lines ENABLE ROW LEVEL SECURITY;
ALTER TABLE voice_agent_platform.call_recordings ENABLE ROW LEVEL SECURITY;

REVOKE ALL PRIVILEGES ON TABLE
    voice_agent_platform.call_logs,
    voice_agent_platform.call_turns,
    voice_agent_platform.call_transcript_lines,
    voice_agent_platform.call_recordings
FROM PUBLIC;

-- Supabase API roles may inherit privileges from database default grants.
-- Plain PostgreSQL installations, including the test container, need not have these roles.
DO $$
DECLARE
    api_role TEXT;
BEGIN
    FOR api_role IN SELECT rolname FROM pg_roles WHERE rolname IN ('anon', 'authenticated')
    LOOP
        EXECUTE format('REVOKE ALL PRIVILEGES ON TABLE voice_agent_platform.call_logs, voice_agent_platform.call_turns, voice_agent_platform.call_transcript_lines, voice_agent_platform.call_recordings FROM %I', api_role);
    END LOOP;
END $$;
