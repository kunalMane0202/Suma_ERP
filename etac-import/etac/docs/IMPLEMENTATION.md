# Remaining implementation and acceptance criteria
## Authentication (not implemented)
Prefer integrating the host identity provider or Keycloak rather than replacing existing Spring Security. First login: expiring single-use invitation, email OTP (six digits, five minutes, five attempts, resend throttling), password creation, mandatory TOTP enrollment, then full access. Store OTP as keyed HMAC with a server-side secret; atomically consume it, enforce per-account and per-IP rate limits. Do not grant a normal session before enrollment is complete. Use a vetted RFC 6238 implementation; encrypt TOTP secrets with managed keys, prevent replay of accepted time steps, hash recovery codes, and require MFA for recovery/reset. Use passkeys for privileged users. Never log secrets. Email ownership does not prove employee identity: match HR-approved records.
## Sessions and devices (not implemented)
Integrate existing session/token lifecycle; rotate tokens, revoke on offboarding/password reset, use Secure HttpOnly SameSite cookies where applicable and CSRF protection. Device trust uses random revocable tokens stored hashed server-side; do not rely on fingerprints. Enforce MFA for new devices and sensitive actions.
## Workforce (not implemented)
Compare server-side login events with approved project roster, timezone, grace period and leave. Flag exceptions for human review. Online status is not proof of work. Notify only authorized project members. Record ticket/task events server-side; avoid covert monitoring.
## Performance and settings (not implemented)
Use quality, SLA, completion, customer satisfaction and roster adherence with role-specific weights and review. Handle missing metrics, approved leave and outages. Restrict policy edits to authorized admins, audit changes, prevent disabling mandatory safeguards. Scope all reads/writes to project membership. Add retention and employee access/correction procedures.
## Acceptance tests required
- OTP expiry, replay, throttling, concurrent consumption; no bypass of MFA enrollment.
- TOTP replay, recovery, new-device challenge, session revocation.
- Anonymous and cross-project audit access denied; authorized read succeeds.
- Audit runtime role cannot update/delete/truncate events; no credentials logged.
- Roster overnight shifts, timezones, approved leave, missed login and outage cases.
- Performance calculation and permission boundaries; no automatic disciplinary decisions.
