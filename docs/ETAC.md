# Enterprise Trust & Accountability Center

Open **Trust & Accountability** in the Workforce navigation. The center uses ERP project access, attendance, ticket events, user sessions and security records.

## Account setup and deployment

- A Super Admin reviews account requests against an HR-approved employee code and work email. The invitation expires after one hour. Requesting a verification email issues a six-digit code valid for five minutes. The setup link and code are single-use, and the first sign-in requires authenticator enrollment.
- Existing accounts keep their current sign-in flow until they enroll or an administrator enables mandatory MFA. An enrolled account requires its authenticator or a trusted browser. Recovery codes are shown once and can each be used once. New browser trust requires successful verification, and password changes, reset and offboarding revoke trust.
- Enroll a Super Admin in **My account**, verify their identity and open **Security policy** to enable organization-wide MFA or privileged passkeys. Enabling either safeguard signs out affected active sessions. Once enabled, the policy cannot be disabled through the application.
- Set `SUMA_PUBLIC_URL` to the exact browser origin for WebAuthn and invitation links. Use HTTPS and secure cookies for deployments. Set `SUMA_ENCRYPTION_KEY`, the JWT secret and SMTP settings before rollout. The existing email outbox delivers encrypted verification messages and drops expired codes. If an authenticator is lost, use a one-time recovery code to sign in, then perform a password-confirmed replacement. A Super Admin who loses a required passkey can select passkey replacement during sign-in and use a recovery code.

## Database and audit

Flyway migration `V20__enterprise_trust_center.sql` adds verification and review records, associates ticket audit records with projects, and prevents updates, deletes and truncation of audit records through DML. In deployed environments, configure the Flyway migration user separately from the runtime user. Make the migration role the schema and audit table owner. Grant the runtime role only SELECT and INSERT on `audit_logs` and the privileges it needs on other application objects. Ensure inherited roles cannot alter the table, bypass triggers, or grant themselves audit write privileges. Existing single-role local installs retain the database triggers.

Verification digests, encrypted authenticator keys, passwords, recovery codes and session tokens do not appear in Trust Center logs. Existing audit-retention and backup procedures apply to the append-only evidence. The Trust Center retention setting purges expired verification data and aged review records. Unresolved corrections stay available for follow-up.

## Roster and performance review

Roster checks compare published working shifts to server-recorded sign-ins using the roster time zone and configured grace period. Overnight shifts span midnight. Approved leave, a reviewer’s outage decision, and excused entries are excluded from roster adherence. Scheduled sign-ins are evidence for review. Use **Corrections** to request a correction to a personal record.

Scorecards aggregate assigned tickets in the selected project date range. Completed tickets contribute to completion and measured SLA results. Reviewers can record quality and customer satisfaction where they have evidence. Missing measurements are omitted and the remaining weights are normalized. Quality and customer satisfaction remain blank until assessed. Reviewers can use the displayed evidence and correction process when reviewing scorecards.

Reviewers and employees see records according to their existing project and attendance permissions. Project audit also requires the existing audit permission. Account security and session management use the employee’s own records. Security settings and alert review require Super Admin authority.
