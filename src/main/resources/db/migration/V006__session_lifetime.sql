ALTER TABLE auth_session
    ADD COLUMN last_activity_at timestamptz,
    ADD COLUMN absolute_expires_at timestamptz;

UPDATE auth_session
SET last_activity_at = created_at,
    absolute_expires_at = created_at + INTERVAL '2160 hours',
    revoked_at = COALESCE(revoked_at, CURRENT_TIMESTAMP);

ALTER TABLE auth_session
    ALTER COLUMN last_activity_at SET NOT NULL,
    ALTER COLUMN absolute_expires_at SET NOT NULL;

CREATE INDEX auth_session_user_idx ON auth_session (user_id);

CREATE TABLE auth_session_token (
    token_hash varchar(64) PRIMARY KEY,
    session_id uuid NOT NULL REFERENCES auth_session (id) ON DELETE CASCADE,
    kind text NOT NULL,
    access_expires_at timestamptz,
    consumed_at timestamptz,
    CHECK (
        (kind = 'ACCESS' AND access_expires_at IS NOT NULL AND consumed_at IS NULL)
        OR (kind = 'REFRESH' AND access_expires_at IS NULL)
    )
);

CREATE INDEX auth_session_token_session_idx ON auth_session_token (session_id);

CREATE UNIQUE INDEX auth_session_token_current_refresh_idx
    ON auth_session_token (session_id) WHERE kind = 'REFRESH' AND consumed_at IS NULL;

INSERT INTO auth_session_token (token_hash, session_id, kind, access_expires_at)
SELECT token_hash, id, 'ACCESS', created_at FROM auth_session;

ALTER TABLE auth_session DROP COLUMN token_hash;
