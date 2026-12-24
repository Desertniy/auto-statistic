CREATE TABLE auth_request_quota (
    operation varchar(32) NOT NULL,
    scope varchar(8) NOT NULL CHECK (scope IN ('IP', 'EMAIL')),
    subject varchar(254) NOT NULL,
    used integer NOT NULL CHECK (used >= 0),
    expires_at timestamptz NOT NULL,
    PRIMARY KEY (operation, scope, subject)
);
CREATE INDEX auth_request_quota_expiration ON auth_request_quota (expires_at);

CREATE TABLE auth_login_attempt (
    email varchar(254) PRIMARY KEY,
    failed_at timestamptz[] NOT NULL CHECK (cardinality(failed_at) <= 4),
    blocked_until timestamptz,
    block_level smallint NOT NULL CHECK (block_level BETWEEN 0 AND 4),
    expires_at timestamptz NOT NULL
);
CREATE INDEX auth_login_attempt_expiration ON auth_login_attempt (expires_at);
