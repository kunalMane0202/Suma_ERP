INSERT INTO system_settings (setting_key, value, value_type, category, description) VALUES
 ('reports.email.recipients', '', 'STRING', 'REPORTS', 'Default operational report email recipients, separated by commas or new lines'),
 ('reports.email.frequency', 'OFF', 'STRING', 'REPORTS', 'Automatic operational report cadence: OFF, DAILY, WEEKLY, or MONTHLY'),
 ('reports.email.hour_utc', '8', 'NUMBER', 'REPORTS', 'UTC hour at which scheduled operational reports are queued (0-23)');

CREATE TABLE report_email_runs (
    report_type  VARCHAR(20) NOT NULL CHECK (report_type IN ('daily', 'weekly', 'monthly')),
    period_start DATE        NOT NULL,
    queued_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (report_type, period_start)
);
