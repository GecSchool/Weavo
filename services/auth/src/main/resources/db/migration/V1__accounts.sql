CREATE TABLE account (
    user_id uuid PRIMARY KEY,
    email text NOT NULL UNIQUE,
    password_hash text NOT NULL,
    display_name text NOT NULL,
    account_status text NOT NULL
);

CREATE TABLE refresh_session (
    session_id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES account,
    token_hash text NOT NULL UNIQUE,
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz
);
CREATE INDEX refresh_session_active ON refresh_session (user_id) WHERE revoked_at IS NULL;

-- Keep cleanup progress after the account and its personal data are gone.
CREATE TABLE account_cleanup (
    owner_id uuid PRIMARY KEY,
    status text NOT NULL,
    cleanup_job_id uuid,
    updated_at timestamptz NOT NULL DEFAULT now()
);
