ALTER TABLE report_email_runs
    ADD COLUMN frequency VARCHAR(10) NOT NULL DEFAULT 'DAILY';

UPDATE report_email_runs
SET frequency = upper(report_type)
WHERE report_type IN ('daily', 'weekly', 'monthly');

ALTER TABLE report_email_runs
    DROP CONSTRAINT report_email_runs_pkey;

ALTER TABLE report_email_runs
    ADD CONSTRAINT report_email_runs_frequency_check
    CHECK (frequency IN ('DAILY', 'WEEKLY', 'MONTHLY'));

ALTER TABLE report_email_runs
    ADD PRIMARY KEY (report_type, frequency, period_start);
