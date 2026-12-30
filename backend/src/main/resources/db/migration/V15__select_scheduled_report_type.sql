INSERT INTO system_settings (setting_key, value, value_type, category, description) VALUES
 ('reports.email.report_type', 'daily', 'STRING', 'REPORTS', 'Operational report to send on the configured schedule');

ALTER TABLE report_email_runs
    DROP CONSTRAINT IF EXISTS report_email_runs_report_type_check;

ALTER TABLE report_email_runs
    ADD CONSTRAINT chk_report_email_runs_type
    CHECK (report_type IN ('productivity', 'sla', 'pending', 'ageing', 'client', 'project', 'team', 'daily', 'weekly', 'monthly'));
