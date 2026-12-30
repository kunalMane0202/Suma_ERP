CREATE TABLE workforce_shift_types (
    code       VARCHAR(20) PRIMARY KEY,
    start_time TIME,
    end_time   TIME,
    active     BOOLEAN NOT NULL DEFAULT TRUE,
    CHECK ((start_time IS NULL) = (end_time IS NULL)),
    CHECK (start_time IS NULL OR start_time <> end_time)
);

INSERT INTO workforce_shift_types (code, start_time, end_time) VALUES
    ('M',  '06:00', '15:00'),
    ('G',  '09:00', '18:00'),
    ('E',  '14:00', '23:00'),
    ('N',  '22:00', '07:00'),
    ('WO', NULL, NULL),
    ('PL', NULL, NULL)
ON CONFLICT (code) DO NOTHING;

CREATE TABLE workforce_rosters (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id  UUID NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    period      VARCHAR(7) NOT NULL CHECK (period ~ '^[0-9]{4}-(0[1-9]|1[0-2])$'),
    status      VARCHAR(20) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    created_by  UUID REFERENCES users (id) ON DELETE SET NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at TIMESTAMPTZ
);
CREATE INDEX idx_workforce_rosters_project_period
    ON workforce_rosters (project_id, period, created_at DESC);

CREATE TABLE workforce_roster_entries (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    roster_id     UUID NOT NULL REFERENCES workforce_rosters (id) ON DELETE CASCADE,
    employee_code VARCHAR(40) NOT NULL,
    work_date     DATE NOT NULL,
    shift_code    VARCHAR(20) NOT NULL,
    CHECK (employee_code = upper(employee_code))
);
CREATE INDEX idx_workforce_entries_roster_date
    ON workforce_roster_entries (roster_id, work_date, employee_code);
CREATE INDEX idx_workforce_entries_employee_date
    ON workforce_roster_entries (employee_code, work_date);
