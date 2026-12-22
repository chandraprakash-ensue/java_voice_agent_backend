CREATE TABLE voice_agent_platform.tenants (
                                              id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
                                              business_name VARCHAR(150) NOT NULL,
                                              business_use_case TEXT,

                                              status VARCHAR(30) NOT NULL
                                                                  DEFAULT 'PENDING_VERIFICATION',

                                              review_status VARCHAR(20) NOT NULL
                                                                  DEFAULT 'NOT_SUBMITTED',

                                              created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                                              updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

                                              CHECK (status IN (
                                                                'PENDING_VERIFICATION',
                                                                'ACTIVE',
                                                                'SUSPENDED',
                                                                'CLOSED'
                                                  )),

                                              CHECK (review_status IN (
                                                                       'NOT_SUBMITTED',
                                                                       'PENDING',
                                                                       'APPROVED',
                                                                       'REJECTED'
                                                  ))
);

CREATE TABLE voice_agent_platform.users (
                                            id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

                                            tenant_id UUID UNIQUE REFERENCES
                                                voice_agent_platform.tenants(id),

                                            full_name VARCHAR(150) NOT NULL,
                                            email VARCHAR(254) NOT NULL,
                                            password_hash VARCHAR(255) NOT NULL,
                                            phone_number VARCHAR(20),

                                            role VARCHAR(30) NOT NULL,

                                            email_verified_at TIMESTAMPTZ,
                                            phone_verified_at TIMESTAMPTZ,

                                            enabled BOOLEAN NOT NULL DEFAULT TRUE,

                                            created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                                            updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

                                            CHECK (
                                                (role = 'SUPER_ADMIN' AND tenant_id IS NULL)
                                                    OR
                                                (role = 'TENANT_ADMIN' AND tenant_id IS NOT NULL)
                                                )
);

CREATE UNIQUE INDEX users_email_unique
    ON voice_agent_platform.users (LOWER(email));