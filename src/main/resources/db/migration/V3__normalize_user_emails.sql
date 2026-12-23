-- Prevent concurrent writes between the collision check and the normalization.
LOCK TABLE voice_agent_platform.users IN SHARE ROW EXCLUSIVE MODE;

-- The trim range matches Java String.trim() for characters PostgreSQL can store.
-- Preserve the existing global, case-insensitive users_email_unique index.
DO $$
DECLARE
    conflict_count BIGINT;
BEGIN
    SELECT count(*) INTO conflict_count
    FROM (
        SELECT lower(regexp_replace(email, '^[\x01-\x20]+|[\x01-\x20]+$', '', 'g'))
        FROM voice_agent_platform.users
        GROUP BY 1
        HAVING count(*) > 1
    ) conflicts;

    IF conflict_count > 0 THEN
        RAISE EXCEPTION 'Email normalization blocked: % conflicting email groups. Resolve accounts before retrying.', conflict_count;
    END IF;
END $$;

UPDATE voice_agent_platform.users
SET email = lower(regexp_replace(email, '^[\x01-\x20]+|[\x01-\x20]+$', '', 'g')),
    updated_at = CURRENT_TIMESTAMP
WHERE email <> lower(regexp_replace(email, '^[\x01-\x20]+|[\x01-\x20]+$', '', 'g'));

ALTER TABLE voice_agent_platform.users
    ADD CONSTRAINT users_email_normalized_check
    CHECK (email = lower(regexp_replace(email, '^[\x01-\x20]+|[\x01-\x20]+$', '', 'g')));
