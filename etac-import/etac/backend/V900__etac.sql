-- Adapt migration version and user/project foreign keys to the host application.
CREATE TABLE etac_policy (scope text PRIMARY KEY, settings jsonb NOT NULL DEFAULT '{}');
CREATE TABLE etac_mfa (user_id bigint PRIMARY KEY, encrypted_secret bytea NOT NULL, enrolled_at timestamptz, last_counter bigint);
CREATE TABLE etac_otp (id uuid PRIMARY KEY, user_id bigint NOT NULL, purpose text NOT NULL, digest bytea NOT NULL, expires_at timestamptz NOT NULL, attempts integer NOT NULL DEFAULT 0, consumed_at timestamptz);
CREATE TABLE etac_device (id uuid PRIMARY KEY, user_id bigint NOT NULL, token_digest bytea NOT NULL UNIQUE, label text NOT NULL, expires_at timestamptz NOT NULL, revoked_at timestamptz);
CREATE TABLE etac_audit (id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, actor_id bigint NOT NULL, project_id bigint, event_type text NOT NULL, object_ref text, occurred_at timestamptz NOT NULL DEFAULT now(), details jsonb NOT NULL DEFAULT '{}');
CREATE INDEX etac_audit_project_time ON etac_audit(project_id, occurred_at DESC);
CREATE TABLE etac_alert (id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, user_id bigint, project_id bigint, kind text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), resolved_at timestamptz);
CREATE TABLE etac_roster_check (id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, user_id bigint NOT NULL, project_id bigint NOT NULL, scheduled_start timestamptz NOT NULL, observed_login timestamptz, outcome text NOT NULL);
-- Use a separate migration owner; runtime role must not own audit table.
-- GRANT INSERT, SELECT ON etac_audit TO your_runtime_role;
-- Do not grant UPDATE, DELETE or TRUNCATE on audit table to runtime role.
