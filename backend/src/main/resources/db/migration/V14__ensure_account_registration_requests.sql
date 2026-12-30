CREATE TABLE IF NOT EXISTS account_registration_requests (
    id              UUID PRIMARY KEY,
    full_name       VARCHAR(150) NOT NULL,
    email           VARCHAR(200) NOT NULL,
    status          VARCHAR(20)  NOT NULL DEFAULT 'PENDING'
                    CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    reviewed_at     TIMESTAMPTZ,
    reviewed_by     UUID REFERENCES users (id) ON DELETE SET NULL,
    created_user_id UUID REFERENCES users (id) ON DELETE SET NULL
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_account_registration_pending_email
    ON account_registration_requests (lower(email)) WHERE status = 'PENDING';

CREATE INDEX IF NOT EXISTS idx_account_registration_status_created
    ON account_registration_requests (status, created_at);
