ALTER TABLE projects
    ADD COLUMN IF NOT EXISTS timezone VARCHAR(60) NOT NULL DEFAULT 'Asia/Kolkata',
    ADD COLUMN IF NOT EXISTS active BOOLEAN NOT NULL DEFAULT TRUE;

ALTER TABLE employees
    ADD COLUMN IF NOT EXISTS designation VARCHAR(120) NOT NULL DEFAULT 'Employee',
    ADD COLUMN IF NOT EXISTS project_role VARCHAR(60) NOT NULL DEFAULT 'MEMBER',
    ADD COLUMN IF NOT EXISTS weekly_hours_limit NUMERIC(5, 2) NOT NULL DEFAULT 48;

ALTER TABLE allocations
    ADD COLUMN IF NOT EXISTS start_date DATE,
    ADD COLUMN IF NOT EXISTS end_date DATE;

ALTER TABLE shifts
    ADD COLUMN IF NOT EXISTS name VARCHAR(100),
    ADD COLUMN IF NOT EXISTS color VARCHAR(16) NOT NULL DEFAULT '#64748b',
    ADD COLUMN IF NOT EXISTS active BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN IF NOT EXISTS required_skill VARCHAR(100),
    ADD COLUMN IF NOT EXISTS is_custom BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE shifts SET name = code WHERE name IS NULL;

ALTER TABLE rosters
    ADD COLUMN IF NOT EXISTS roster_name VARCHAR(160),
    ADD COLUMN IF NOT EXISTS start_date DATE,
    ADD COLUMN IF NOT EXISTS end_date DATE,
    ADD COLUMN IF NOT EXISTS timezone VARCHAR(60) NOT NULL DEFAULT 'Asia/Kolkata',
    ADD COLUMN IF NOT EXISTS creation_method VARCHAR(24) NOT NULL DEFAULT 'IMPORT',
    ADD COLUMN IF NOT EXISTS created_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS submitted_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS approved_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS rejected_reason TEXT,
    ADD COLUMN IF NOT EXISTS published_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS archived_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS parent_roster_id BIGINT REFERENCES rosters (id),
    ADD COLUMN IF NOT EXISTS revision INTEGER NOT NULL DEFAULT 1,
    ADD COLUMN IF NOT EXISTS lock_version BIGINT NOT NULL DEFAULT 0;

UPDATE rosters
SET roster_name = COALESCE(roster_name, 'Roster ' || period),
    start_date = COALESCE(start_date, to_date(period || '-01', 'YYYY-MM-DD')),
    end_date = COALESCE(end_date, (to_date(period || '-01', 'YYYY-MM-DD') + INTERVAL '1 month - 1 day')::date);

ALTER TABLE rosters ALTER COLUMN roster_name SET NOT NULL;
ALTER TABLE rosters ALTER COLUMN start_date SET NOT NULL;
ALTER TABLE rosters ALTER COLUMN end_date SET NOT NULL;

ALTER TABLE entries
    ALTER COLUMN shift DROP NOT NULL,
    ADD COLUMN IF NOT EXISTS locked BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS approved BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    ADD COLUMN IF NOT EXISTS updated_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS change_reason TEXT;

ALTER TABLE entries DROP CONSTRAINT IF EXISTS entries_employee_id_fkey;

CREATE INDEX IF NOT EXISTS idx_allocations_project_dates ON allocations (project_id, start_date, end_date);
CREATE INDEX IF NOT EXISTS idx_rosters_project_period ON rosters (project_id, period, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_entries_roster_day ON entries (roster_id, day, employee_id);
CREATE INDEX IF NOT EXISTS idx_entries_employee_day ON entries (employee_id, day);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'rosters_status_check') THEN
        ALTER TABLE rosters ADD CONSTRAINT rosters_status_check
            CHECK (status IN ('DRAFT', 'SUBMITTED', 'APPROVED', 'PUBLISHED', 'REJECTED', 'ARCHIVED'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'rosters_dates_check') THEN
        ALTER TABLE rosters ADD CONSTRAINT rosters_dates_check CHECK (end_date >= start_date);
    END IF;
END $$;

CREATE TABLE IF NOT EXISTS app_users (
    username VARCHAR(80) PRIMARY KEY,
    password_hash VARCHAR(100) NOT NULL,
    role VARCHAR(20) NOT NULL CHECK (role IN ('ADMIN', 'PLANNER', 'APPROVER', 'EMPLOYEE')),
    employee_id TEXT REFERENCES employees (id) ON DELETE SET NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS roster_config (
    id SMALLINT PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    default_timezone VARCHAR(60) NOT NULL DEFAULT 'Asia/Kolkata',
    max_consecutive_days INTEGER NOT NULL DEFAULT 6 CHECK (max_consecutive_days BETWEEN 1 AND 31),
    max_weekly_hours NUMERIC(5, 2) NOT NULL DEFAULT 48 CHECK (max_weekly_hours > 0),
    min_rest_hours NUMERIC(5, 2) NOT NULL DEFAULT 11 CHECK (min_rest_hours >= 0),
    approval_required BOOLEAN NOT NULL DEFAULT TRUE,
    auto_save_seconds INTEGER NOT NULL DEFAULT 10 CHECK (auto_save_seconds BETWEEN 1 AND 120),
    notifications_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    night_rotation_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    updated_by VARCHAR(80),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
INSERT INTO roster_config (id) VALUES (1) ON CONFLICT (id) DO NOTHING;

CREATE TABLE IF NOT EXISTS employee_skills (
    employee_id TEXT NOT NULL REFERENCES employees (id) ON DELETE CASCADE,
    skill VARCHAR(100) NOT NULL,
    PRIMARY KEY (employee_id, skill)
);

CREATE TABLE IF NOT EXISTS employee_availability (
    employee_id TEXT NOT NULL REFERENCES employees (id) ON DELETE CASCADE,
    day_of_week SMALLINT NOT NULL CHECK (day_of_week BETWEEN 1 AND 7),
    available BOOLEAN NOT NULL DEFAULT TRUE,
    available_from TIME,
    available_until TIME,
    preferred_shift VARCHAR(20) REFERENCES shifts (code),
    PRIMARY KEY (employee_id, day_of_week),
    CHECK ((available_from IS NULL) = (available_until IS NULL))
);

CREATE TABLE IF NOT EXISTS employee_leaves (
    id BIGSERIAL PRIMARY KEY,
    employee_id TEXT NOT NULL REFERENCES employees (id) ON DELETE CASCADE,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    leave_type VARCHAR(30) NOT NULL CHECK (leave_type IN ('PLANNED', 'SICK', 'HOLIDAY', 'OTHER')),
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    reason TEXT,
    approved_by VARCHAR(80),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (end_date >= start_date)
);
CREATE INDEX IF NOT EXISTS idx_employee_leaves_dates ON employee_leaves (employee_id, start_date, end_date, status);

CREATE TABLE IF NOT EXISTS roster_requirements (
    project_id BIGINT NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    shift_code VARCHAR(20) NOT NULL REFERENCES shifts (code),
    min_staff INTEGER NOT NULL DEFAULT 0 CHECK (min_staff >= 0),
    require_team_leader BOOLEAN NOT NULL DEFAULT FALSE,
    required_skill VARCHAR(100),
    PRIMARY KEY (project_id, shift_code)
);

CREATE TABLE IF NOT EXISTS roster_versions (
    id BIGSERIAL PRIMARY KEY,
    roster_id BIGINT NOT NULL REFERENCES rosters (id) ON DELETE CASCADE,
    version_no INTEGER NOT NULL,
    status VARCHAR(20) NOT NULL,
    snapshot JSONB NOT NULL,
    reason TEXT,
    created_by VARCHAR(80) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (roster_id, version_no)
);

CREATE TABLE IF NOT EXISTS roster_templates (
    id BIGSERIAL PRIMARY KEY,
    project_id BIGINT REFERENCES projects (id) ON DELETE CASCADE,
    name VARCHAR(120) NOT NULL,
    created_by VARCHAR(80) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS roster_template_entries (
    template_id BIGINT NOT NULL REFERENCES roster_templates (id) ON DELETE CASCADE,
    employee_id TEXT NOT NULL REFERENCES employees (id) ON DELETE CASCADE,
    day_offset INTEGER NOT NULL CHECK (day_offset BETWEEN 0 AND 365),
    shift_code VARCHAR(20) REFERENCES shifts (code),
    PRIMARY KEY (template_id, employee_id, day_offset)
);

CREATE TABLE IF NOT EXISTS roster_requests (
    id BIGSERIAL PRIMARY KEY,
    roster_id BIGINT NOT NULL REFERENCES rosters (id) ON DELETE CASCADE,
    employee_id TEXT NOT NULL REFERENCES employees (id),
    request_type VARCHAR(20) NOT NULL CHECK (request_type IN ('SWAP', 'AVAILABILITY', 'CORRECTION')),
    target_employee_id TEXT REFERENCES employees (id),
    entry_id BIGINT REFERENCES entries (id) ON DELETE SET NULL,
    requested_shift VARCHAR(20) REFERENCES shifts (code),
    requested_date DATE,
    reason TEXT NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    decided_by VARCHAR(80),
    decision_reason TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    decided_at TIMESTAMPTZ
);

CREATE TABLE IF NOT EXISTS roster_notifications (
    id BIGSERIAL PRIMARY KEY,
    username VARCHAR(80) NOT NULL REFERENCES app_users (username) ON DELETE CASCADE,
    roster_id BIGINT REFERENCES rosters (id) ON DELETE SET NULL,
    message TEXT NOT NULL,
    read_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS presence_events (
    id BIGSERIAL PRIMARY KEY,
    username VARCHAR(80) NOT NULL REFERENCES app_users (username) ON DELETE CASCADE,
    employee_id TEXT REFERENCES employees (id) ON DELETE SET NULL,
    event_type VARCHAR(20) NOT NULL CHECK (event_type IN ('APP_LOGIN', 'APP_LOGOUT')),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    source VARCHAR(30) NOT NULL DEFAULT 'APPLICATION'
);

ALTER TABLE audit
    ADD COLUMN IF NOT EXISTS actor_username VARCHAR(80),
    ADD COLUMN IF NOT EXISTS project_id BIGINT REFERENCES projects (id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS entity_type VARCHAR(40),
    ADD COLUMN IF NOT EXISTS entity_id VARCHAR(80),
    ADD COLUMN IF NOT EXISTS previous_value TEXT,
    ADD COLUMN IF NOT EXISTS new_value TEXT,
    ADD COLUMN IF NOT EXISTS reason TEXT;

INSERT INTO shifts (code, name, start_time, end_time, color, active, is_custom) VALUES
    ('M', 'Morning', '06:00', '15:00', '#f59e0b', TRUE, FALSE),
    ('G', 'General', '09:00', '18:00', '#2563eb', TRUE, FALSE),
    ('E', 'Evening', '14:00', '23:00', '#8b5cf6', TRUE, FALSE),
    ('N', 'Night', '22:00', '07:00', '#0f172a', TRUE, FALSE),
    ('WO', 'Weekly Off', NULL, NULL, '#94a3b8', TRUE, FALSE),
    ('PL', 'Planned Leave', NULL, NULL, '#22c55e', TRUE, FALSE),
    ('SL', 'Sick Leave', NULL, NULL, '#ef4444', TRUE, FALSE),
    ('H', 'Holiday', NULL, NULL, '#14b8a6', TRUE, FALSE),
    ('OT', 'Overtime', '18:00', '22:00', '#f97316', TRUE, FALSE),
    ('C', 'Custom Shift', '09:00', '18:00', '#64748b', TRUE, TRUE)
ON CONFLICT (code) DO UPDATE SET
    name = EXCLUDED.name,
    color = EXCLUDED.color,
    active = TRUE;
