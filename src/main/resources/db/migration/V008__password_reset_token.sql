CREATE TABLE password_reset_token (
    user_id uuid PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    token_hash varchar(64) NOT NULL UNIQUE,
    expires_at timestamptz NOT NULL
);
