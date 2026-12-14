CREATE TABLE IF NOT EXISTS projects (
    id BIGSERIAL PRIMARY KEY,
    name TEXT UNIQUE NOT NULL
);

CREATE TABLE IF NOT EXISTS employees (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    email TEXT UNIQUE NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE TABLE IF NOT EXISTS allocations (
    project_id BIGINT NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    employee_id TEXT NOT NULL REFERENCES employees (id) ON DELETE CASCADE,
    PRIMARY KEY (project_id, employee_id)
);

CREATE TABLE IF NOT EXISTS shifts (
    code TEXT PRIMARY KEY,
    start_time TIME,
    end_time TIME
);

INSERT INTO shifts (code, start_time, end_time) VALUES
    ('M',  '06:00', '15:00'),
    ('G',  '09:00', '18:00'),
    ('E',  '14:00', '23:00'),
    ('N',  '22:00', '07:00'),
    ('WO', NULL, NULL),
    ('PL', NULL, NULL)
ON CONFLICT (code) DO NOTHING;

CREATE TABLE IF NOT EXISTS rosters (
    id BIGSERIAL PRIMARY KEY,
    project_id BIGINT NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    period TEXT NOT NULL,
    status TEXT NOT NULL DEFAULT 'DRAFT',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS entries (
    id BIGSERIAL PRIMARY KEY,
    roster_id BIGINT NOT NULL REFERENCES rosters (id) ON DELETE CASCADE,
    employee_id TEXT NOT NULL REFERENCES employees (id),
    day DATE NOT NULL,
    shift TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS attendance (
    employee_id TEXT NOT NULL REFERENCES employees (id),
    day DATE NOT NULL,
    check_in TIMESTAMP,
    check_out TIMESTAMP,
    PRIMARY KEY (employee_id, day)
);

CREATE TABLE IF NOT EXISTS audit (
    id BIGSERIAL PRIMARY KEY,
    action TEXT NOT NULL,
    detail TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
