ALTER TABLE users ADD COLUMN etac_enrollment_required boolean NOT NULL DEFAULT false;
ALTER TABLE user_sessions ADD COLUMN mfa_verified_at timestamptz;

CREATE TABLE etac_policy (
    id integer PRIMARY KEY CHECK (id = 1),
    require_mfa boolean NOT NULL DEFAULT false,
    require_admin_passkey boolean NOT NULL DEFAULT false,
    trust_days integer NOT NULL DEFAULT 30 CHECK (trust_days BETWEEN 1 AND 30),
    roster_grace_minutes integer NOT NULL DEFAULT 15 CHECK (roster_grace_minutes BETWEEN 0 AND 120),
    retention_days integer NOT NULL DEFAULT 180 CHECK (retention_days BETWEEN 30 AND 730),
    score_weights jsonb NOT NULL DEFAULT '{}'
);
INSERT INTO etac_policy (id) VALUES (1);

CREATE TABLE etac_mfa (
    user_id uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    encrypted_secret text NOT NULL,
    enrolled_at timestamptz NOT NULL,
    last_counter bigint NOT NULL
);
CREATE TABLE etac_recovery_codes (
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    digest text NOT NULL,
    PRIMARY KEY (user_id, digest)
);
CREATE TABLE etac_challenges (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    purpose text NOT NULL,
    bound_hash text NOT NULL,
    payload text,
    attempts integer NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    consumed_at timestamptz
);
CREATE INDEX etac_challenges_account_purpose ON etac_challenges(user_id, purpose, created_at DESC);
CREATE INDEX etac_challenges_expiration ON etac_challenges(expires_at);

CREATE TABLE etac_trusted_devices (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_digest text NOT NULL UNIQUE,
    label text NOT NULL,
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz
);
CREATE INDEX etac_devices_account ON etac_trusted_devices(user_id);

CREATE TABLE etac_passkeys (
    credential_id text PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    public_key text NOT NULL,
    signature_count bigint NOT NULL,
    created_at timestamptz NOT NULL
);
CREATE INDEX etac_passkeys_account ON etac_passkeys(user_id);

ALTER TABLE audit_logs ADD COLUMN project_id uuid;
UPDATE audit_logs a SET project_id = t.project_id FROM tickets t
    WHERE lower(a.entity_type) = 'ticket' AND a.entity_id = t.id::text;
CREATE INDEX audit_logs_etac_project ON audit_logs(project_id, created_at DESC) WHERE project_id IS NOT NULL;

CREATE FUNCTION reject_audit_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND pg_trigger_depth() > 1 AND OLD.actor_id IS NOT NULL
        AND NEW.actor_id IS NULL AND to_jsonb(NEW) - 'actor_id' = to_jsonb(OLD) - 'actor_id' THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'Audit entries are append-only';
END;
$$;
CREATE TRIGGER audit_logs_append_only BEFORE UPDATE OR DELETE ON audit_logs
    FOR EACH ROW EXECUTE FUNCTION reject_audit_mutation();
CREATE TRIGGER audit_logs_no_truncate BEFORE TRUNCATE ON audit_logs
    FOR EACH STATEMENT EXECUTE FUNCTION reject_audit_mutation();

CREATE TABLE etac_workforce_reviews (
    project_id uuid NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    entry_id uuid NOT NULL REFERENCES workforce_roster_entries(id) ON DELETE CASCADE,
    reviewer_id uuid REFERENCES users(id) ON DELETE SET NULL,
    outcome text NOT NULL CHECK (outcome IN ('CONFIRMED', 'EXCUSED', 'OUTAGE')),
    note text NOT NULL,
    reviewed_at timestamptz NOT NULL,
    PRIMARY KEY (project_id, entry_id)
);
CREATE TABLE etac_employee_corrections (
    id uuid PRIMARY KEY,
    project_id uuid NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    note text NOT NULL,
    created_at timestamptz NOT NULL,
    resolution text,
    reviewed_at timestamptz,
    reviewed_by uuid REFERENCES users(id) ON DELETE SET NULL
);
CREATE INDEX etac_corrections_project ON etac_employee_corrections(project_id, created_at DESC);
CREATE TABLE etac_ticket_assessments (
    ticket_id uuid PRIMARY KEY REFERENCES tickets(id) ON DELETE CASCADE,
    reviewer_id uuid REFERENCES users(id) ON DELETE SET NULL,
    quality integer CHECK (quality BETWEEN 0 AND 100),
    satisfaction integer CHECK (satisfaction BETWEEN 0 AND 100),
    note text NOT NULL,
    reviewed_at timestamptz NOT NULL
);
CREATE TABLE etac_alert_reviews (
    event_id uuid PRIMARY KEY,
    reviewed_by uuid REFERENCES users(id) ON DELETE SET NULL,
    note text NOT NULL,
    reviewed_at timestamptz NOT NULL
);
