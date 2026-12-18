CREATE TABLE app_user (
    id uuid PRIMARY KEY,
    email varchar(254) NOT NULL CHECK (email = lower(email)),
    display_name varchar(100),
    password_hash varchar(255) NOT NULL,
    email_confirmed_at timestamptz,
    created_at timestamptz NOT NULL,
    CONSTRAINT app_user_email_uk UNIQUE (email)
);

CREATE TABLE user_consent (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES app_user (id),
    privacy_policy_version_id varchar(64) NOT NULL REFERENCES legal_document_version (id),
    consent_version_id varchar(64) NOT NULL REFERENCES legal_document_version (id),
    given_at timestamptz NOT NULL,
    ip inet NOT NULL
);

CREATE INDEX user_consent_user_id_idx ON user_consent (user_id);

CREATE TABLE email_verification_token (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES app_user (id),
    token_hash varchar(64) NOT NULL UNIQUE,
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    used_at timestamptz,
    revoked_at timestamptz
);

CREATE INDEX email_verification_token_active_idx ON email_verification_token (user_id)
    WHERE used_at IS NULL AND revoked_at IS NULL;
