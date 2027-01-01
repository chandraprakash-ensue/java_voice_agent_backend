SET LOCAL search_path = voice_agent_platform, pg_catalog;

CREATE TABLE outbound_batches (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL REFERENCES tenants(id),
    agent_id uuid NOT NULL,
    created_by uuid NOT NULL REFERENCES users(id),
    idempotency_key varchar(128) NOT NULL,
    request_hash varchar(64) NOT NULL,
    currency varchar(3) NOT NULL,
    max_spend_minor bigint NOT NULL CHECK (max_spend_minor BETWEEN 1 AND 9007199254740991),
    rate_per_minute_minor bigint NOT NULL CHECK (rate_per_minute_minor > 0),
    max_call_seconds integer NOT NULL CHECK (max_call_seconds BETWEEN 1 AND 14400),
    runtime_fingerprint varchar(64) NOT NULL,
    status varchar(24) NOT NULL CHECK (status IN ('QUEUED','RUNNING','PAUSED','CANCELING','CANCELED','COMPLETED')),
    pause_reason varchar(32),
    version bigint NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    finished_at timestamptz,
    UNIQUE (tenant_id,id),
    UNIQUE (tenant_id,idempotency_key),
    FOREIGN KEY (tenant_id,agent_id) REFERENCES agents(tenant_id,id)
);
CREATE INDEX outbound_batches_ready ON outbound_batches(tenant_id,created_at,id)
    WHERE status IN ('QUEUED','RUNNING');

CREATE TABLE outbound_batch_items (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    batch_id uuid NOT NULL,
    position integer NOT NULL CHECK (position BETWEEN 1 AND 100),
    to_number varchar(16) NOT NULL,
    customer_name varchar(200),
    company_name varchar(200),
    state varchar(16) NOT NULL CHECK (state IN ('WAITING','ADMITTED','FINISHED','CANCELED')),
    call_id uuid UNIQUE,
    admitted_at timestamptz,
    UNIQUE (batch_id,position),
    UNIQUE (batch_id,to_number),
    FOREIGN KEY (tenant_id,batch_id) REFERENCES outbound_batches(tenant_id,id),
    FOREIGN KEY (tenant_id,call_id) REFERENCES call_logs(tenant_id,id),
    CHECK ((state IN ('ADMITTED','FINISHED')) = (call_id IS NOT NULL))
);
CREATE UNIQUE INDEX outbound_one_admitted_item ON outbound_batch_items(tenant_id) WHERE state='ADMITTED';
CREATE INDEX outbound_waiting_items ON outbound_batch_items(tenant_id,batch_id,position) WHERE state='WAITING';

CREATE TABLE outbound_worker_capacity (
    worker_id text PRIMARY KEY,
    active_call_id uuid UNIQUE REFERENCES call_logs(id)
);
CREATE INDEX wallet_open_by_tenant ON wallet_holds(tenant_id) WHERE settled_at IS NULL;

ALTER TABLE outbound_batches ENABLE ROW LEVEL SECURITY;
ALTER TABLE outbound_batch_items ENABLE ROW LEVEL SECURITY;
ALTER TABLE outbound_worker_capacity ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON outbound_batches, outbound_batch_items, outbound_worker_capacity FROM PUBLIC;
DO $$
DECLARE api_role text;
BEGIN
    FOR api_role IN SELECT rolname FROM pg_roles WHERE rolname IN ('anon','authenticated')
    LOOP
        EXECUTE format('REVOKE ALL ON outbound_batches, outbound_batch_items, outbound_worker_capacity FROM %I', api_role);
    END LOOP;
END $$;
