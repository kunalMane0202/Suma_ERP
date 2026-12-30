ALTER TABLE workforce_rosters
    ADD COLUMN IF NOT EXISTS roster_name VARCHAR(160),
    ADD COLUMN IF NOT EXISTS start_date DATE,
    ADD COLUMN IF NOT EXISTS end_date DATE,
    ADD COLUMN IF NOT EXISTS timezone VARCHAR(60),
    ADD COLUMN IF NOT EXISTS creation_method VARCHAR(24) NOT NULL DEFAULT 'IMPORT',
    ADD COLUMN IF NOT EXISTS submitted_by UUID REFERENCES users (id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS approved_by UUID REFERENCES users (id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS rejected_reason TEXT,
    ADD COLUMN IF NOT EXISTS archived_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS parent_roster_id UUID REFERENCES workforce_rosters (id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS revision INTEGER NOT NULL DEFAULT 1,
    ADD COLUMN IF NOT EXISTS lock_version BIGINT NOT NULL DEFAULT 0;

UPDATE workforce_rosters r
SET roster_name = COALESCE(r.roster_name, 'Roster ' || r.period),
    start_date = COALESCE(r.start_date, to_date(r.period || '-01', 'YYYY-MM-DD')),
    end_date = COALESCE(r.end_date, (to_date(r.period || '-01', 'YYYY-MM-DD') + INTERVAL '1 month - 1 day')::date),
    timezone = COALESCE(r.timezone, p.timezone, 'Asia/Kolkata')
FROM projects p
WHERE p.id = r.project_id;

ALTER TABLE workforce_rosters
    ALTER COLUMN roster_name SET NOT NULL,
    ALTER COLUMN start_date SET NOT NULL,
    ALTER COLUMN end_date SET NOT NULL,
    ALTER COLUMN timezone SET DEFAULT 'Asia/Kolkata',
    ALTER COLUMN timezone SET NOT NULL;

ALTER TABLE workforce_rosters DROP CONSTRAINT IF EXISTS workforce_rosters_status_check;
ALTER TABLE workforce_rosters ADD CONSTRAINT workforce_rosters_status_check
    CHECK (status IN ('DRAFT', 'SUBMITTED', 'APPROVED', 'PUBLISHED', 'REJECTED', 'ARCHIVED'));
ALTER TABLE workforce_rosters ADD CONSTRAINT workforce_rosters_dates_check CHECK (end_date >= start_date);

ALTER TABLE workforce_roster_entries
    ALTER COLUMN shift_code DROP NOT NULL,
    ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS locked BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS approved BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    ADD COLUMN IF NOT EXISTS updated_by UUID REFERENCES users (id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS change_reason TEXT;

ALTER TABLE workforce_shift_types
    ADD COLUMN IF NOT EXISTS name VARCHAR(100),
    ADD COLUMN IF NOT EXISTS color VARCHAR(16) NOT NULL DEFAULT '#64748b',
    ADD COLUMN IF NOT EXISTS required_skill VARCHAR(100),
    ADD COLUMN IF NOT EXISTS is_custom BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE workforce_shift_types SET name = code WHERE name IS NULL;

CREATE INDEX IF NOT EXISTS idx_workforce_rosters_period ON workforce_rosters (project_id, period, status);
CREATE INDEX IF NOT EXISTS idx_workforce_entries_date_shift ON workforce_roster_entries (roster_id, work_date, shift_code);

CREATE TABLE workforce_roster_versions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    roster_id UUID NOT NULL REFERENCES workforce_rosters (id) ON DELETE CASCADE,
    version_no INTEGER NOT NULL,
    status VARCHAR(20) NOT NULL,
    snapshot JSONB NOT NULL,
    reason TEXT,
    created_by UUID REFERENCES users (id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (roster_id, version_no)
);

CREATE TABLE workforce_project_shift_requirements (
    project_id UUID NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    shift_code VARCHAR(20) NOT NULL REFERENCES workforce_shift_types (code),
    min_staff INTEGER NOT NULL DEFAULT 0 CHECK (min_staff BETWEEN 0 AND 500),
    require_team_leader BOOLEAN NOT NULL DEFAULT FALSE,
    required_skill VARCHAR(100),
    PRIMARY KEY (project_id, shift_code)
);

CREATE TABLE workforce_employee_skills (
    user_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    skill VARCHAR(100) NOT NULL,
    PRIMARY KEY (user_id, skill)
);

CREATE TABLE workforce_employee_availability (
    user_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    day_of_week SMALLINT NOT NULL CHECK (day_of_week BETWEEN 1 AND 7),
    available BOOLEAN NOT NULL DEFAULT TRUE,
    preferred_shift VARCHAR(20) REFERENCES workforce_shift_types (code),
    PRIMARY KEY (user_id, day_of_week)
);

CREATE TABLE workforce_employee_leaves (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    leave_type VARCHAR(30) NOT NULL CHECK (leave_type IN ('PLANNED', 'SICK', 'HOLIDAY', 'OTHER')),
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    reason TEXT NOT NULL,
    decided_by UUID REFERENCES users (id) ON DELETE SET NULL,
    decision_reason TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    decided_at TIMESTAMPTZ,
    CHECK (end_date >= start_date)
);
CREATE INDEX idx_workforce_leaves_user_dates ON workforce_employee_leaves (user_id, start_date, end_date, status);

CREATE TABLE workforce_roster_templates (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id UUID REFERENCES projects (id) ON DELETE CASCADE,
    name VARCHAR(120) NOT NULL,
    created_by UUID REFERENCES users (id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE workforce_roster_template_entries (
    template_id UUID NOT NULL REFERENCES workforce_roster_templates (id) ON DELETE CASCADE,
    employee_code VARCHAR(40) NOT NULL,
    day_offset INTEGER NOT NULL CHECK (day_offset BETWEEN 0 AND 365),
    shift_code VARCHAR(20) REFERENCES workforce_shift_types (code),
    PRIMARY KEY (template_id, employee_code, day_offset)
);

CREATE TABLE workforce_roster_requests (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    roster_id UUID NOT NULL REFERENCES workforce_rosters (id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    request_type VARCHAR(20) NOT NULL CHECK (request_type IN ('SWAP', 'AVAILABILITY', 'CORRECTION')),
    target_user_id UUID REFERENCES users (id) ON DELETE SET NULL,
    entry_id UUID REFERENCES workforce_roster_entries (id) ON DELETE SET NULL,
    requested_shift VARCHAR(20) REFERENCES workforce_shift_types (code),
    requested_date DATE,
    reason TEXT NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    decided_by UUID REFERENCES users (id) ON DELETE SET NULL,
    decision_reason TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    decided_at TIMESTAMPTZ
);

CREATE TABLE workforce_notifications (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    roster_id UUID REFERENCES workforce_rosters (id) ON DELETE SET NULL,
    message TEXT NOT NULL,
    read_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE workforce_planner_config (
    id SMALLINT PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    default_timezone VARCHAR(60) NOT NULL DEFAULT 'Asia/Kolkata',
    max_consecutive_days INTEGER NOT NULL DEFAULT 6 CHECK (max_consecutive_days BETWEEN 1 AND 31),
    max_weekly_hours NUMERIC(5, 2) NOT NULL DEFAULT 48 CHECK (max_weekly_hours > 0),
    min_rest_hours NUMERIC(5, 2) NOT NULL DEFAULT 11 CHECK (min_rest_hours BETWEEN 0 AND 48),
    approval_required BOOLEAN NOT NULL DEFAULT TRUE,
    autosave_seconds INTEGER NOT NULL DEFAULT 10 CHECK (autosave_seconds BETWEEN 1 AND 120),
    notifications_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    night_rotation_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    updated_by UUID REFERENCES users (id) ON DELETE SET NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
INSERT INTO workforce_planner_config (id) VALUES (1) ON CONFLICT (id) DO NOTHING;

INSERT INTO workforce_shift_types (code, start_time, end_time, active) VALUES
    ('SL', NULL, NULL, TRUE), ('H', NULL, NULL, TRUE), ('OT', '18:00', '22:00', TRUE), ('C', '09:00', '18:00', TRUE)
ON CONFLICT (code) DO NOTHING;
