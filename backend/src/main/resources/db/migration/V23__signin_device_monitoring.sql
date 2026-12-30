ALTER TABLE login_activity_logs DROP CONSTRAINT IF EXISTS login_activity_logs_failure_category_check;
ALTER TABLE login_activity_logs ADD CONSTRAINT login_activity_logs_failure_category_check CHECK (
    failure_category IN ('UNKNOWN_USER','INVALID_CREDENTIALS','ACCOUNT_LOCKED','ACCOUNT_DISABLED',
    'BLOCKED_IP','RATE_LIMITED','DEVICE_BLOCKED','DEVICE_APPROVAL_REQUIRED','MFA_REJECTED',
    'OTP_REJECTED','REQUEST_REJECTED','AUTH_ERROR','ORIGIN_BLOCKED')
);
ALTER TABLE login_activity_logs ADD COLUMN outcome varchar(24), ADD COLUMN browser_device_id uuid,
    ADD COLUMN recognized_device boolean, ADD COLUMN trusted_device boolean NOT NULL DEFAULT false;
UPDATE login_activity_logs
SET outcome = CASE WHEN success THEN 'SUCCESS' WHEN failure_category IN
    ('BLOCKED_IP','ACCOUNT_LOCKED','ACCOUNT_DISABLED','RATE_LIMITED') THEN 'BLOCKED' ELSE 'FAILED' END;
ALTER TABLE login_activity_logs ALTER COLUMN outcome SET DEFAULT 'FAILED', ALTER COLUMN outcome SET NOT NULL;
ALTER TABLE login_activity_logs ADD CONSTRAINT login_activity_outcome_check CHECK (
    outcome IN ('SUCCESS','FAILED','BLOCKED','PENDING_MFA','PENDING_OTP','FAILED_MFA','FAILED_OTP','VERIFIED')
);
CREATE INDEX login_activity_device_time ON login_activity_logs(browser_device_id, created_at DESC);
CREATE INDEX login_activity_outcome_time ON login_activity_logs(outcome, created_at DESC);
CREATE INDEX login_activity_user_time ON login_activity_logs(user_id, created_at DESC);
ALTER TABLE user_sessions ADD COLUMN browser_device_id uuid;
CREATE INDEX user_sessions_browser_active ON user_sessions(browser_device_id, user_id) WHERE status = 'ACTIVE';
ALTER TABLE etac_trusted_devices ADD COLUMN browser_device_id uuid;
CREATE INDEX etac_trust_browser ON etac_trusted_devices(user_id,browser_device_id) WHERE revoked_at IS NULL;

CREATE TABLE signin_devices (
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    device_id uuid NOT NULL,
    name varchar(120),
    hostname varchar(253),
    hostname_source varchar(12) CHECK (hostname_source IN ('MANUAL','AGENT')),
    status varchar(12) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','APPROVED','BLOCKED')),
    first_seen timestamptz NOT NULL DEFAULT now(),
    last_seen timestamptz NOT NULL DEFAULT now(),
    auth_seen_at timestamptz,
    PRIMARY KEY (user_id, device_id)
);
CREATE TABLE signin_device_enrollment (
    digest char(64) PRIMARY KEY,
    user_id uuid NOT NULL,
    device_id uuid NOT NULL,
    expires_at timestamptz NOT NULL,
    FOREIGN KEY (user_id, device_id) REFERENCES signin_devices(user_id,device_id) ON DELETE CASCADE
);
CREATE TABLE signin_project_context (
    login_id uuid NOT NULL REFERENCES login_activity_logs(id) ON DELETE CASCADE,
    project_id uuid NOT NULL,
    project_name varchar(200) NOT NULL,
    roster_status varchar(30) NOT NULL,
    PRIMARY KEY (login_id, project_id)
);
CREATE INDEX signin_project_filter ON signin_project_context(project_id,login_id);
CREATE TABLE signin_ip_locations (
    network cidr PRIMARY KEY,
    location varchar(120) NOT NULL
);

UPDATE system_settings SET value = '30' WHERE setting_key = 'retention.security_log_days' AND value = '365' AND updated_by IS NULL;
INSERT INTO system_settings (setting_key,value,value_type,category,description) VALUES
 ('security.new_device_mfa','false','BOOLEAN','SECURITY','Require authenticator verification on an unrecognized browser'),
 ('security.device_approval_required','false','BOOLEAN','SECURITY','Require administrator approval for browser devices'),
 ('security.signin_notifications','false','BOOLEAN','SECURITY','Notify security administrators about new browsers and high-risk sign-ins')
ON CONFLICT (setting_key) DO NOTHING;
