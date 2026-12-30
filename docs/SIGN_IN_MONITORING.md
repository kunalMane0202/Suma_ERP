# Login Security sign-ins

Open **Login Security → Sign-ins**. Employees can open **Full sign-in history** from their profile. Security viewers see organization-wide records. Everyone else sees records for their own account. Organization-wide export also requires the existing export permission. Sign-in timestamps, date filters, and exports use India Standard Time.

## Devices and policy

The browser identifier is derived from an opaque, randomly generated HttpOnly cookie. It recognizes a browser profile across visits. A different profile or a cleared cookie presents a new identifier. Device blocking therefore applies to the recorded browser and its sessions. Enable device approval if unknown browsers must be denied even when they arrive with fresh cookies. Approve the Super Admin's current browser before enabling this setting.

Open a sign-in detail record to register a name or manually entered hostname. Administrators can approve or block a device, terminate a session, and revoke browser trust. Blocking ends active sessions linked to the device and revokes its trust. Trusted-device credentials remain subject to the existing expiry and MFA rules.

**Sign-in policy** controls the failed-password threshold, temporary lock duration, log retention, MFA for new browsers, approval requirements, and notifications. The default threshold is five failures and the default sign-in retention is 30 days. Existing customized retention values are preserved. Mandatory device approval and the new-browser MFA policy are opt-in. Existing account-wide MFA requirements continue to apply.

The policy also supports CIDR-to-location mappings. Matching uses the most specific configured range. Private addresses and loopback are classified separately. Other addresses show unavailable until a mapping exists. Location is approximate, and the address may represent a VPN or gateway.

## Optional desktop enrollment

After approving a device, a Super Admin can create a one-time enrollment credential from its detail record. The credential expires after 10 minutes. Use it only on the managed desktop that corresponds to the browser record. For example, a Windows provisioning script can read the OS hostname and submit it over the configured HTTPS origin:

```powershell
$credential = Read-Host 'One-time device enrollment credential' -AsSecureString
$pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($credential)
try {
  $body = @{
    credential = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer)
    hostname = [Environment]::MachineName
  } | ConvertTo-Json
  Invoke-RestMethod -Method Post -Uri 'https://your-erp-host/api/v1/security/device-attestation' -ContentType 'application/json' -Body $body
} finally {
  Remove-Variable body -ErrorAction SilentlyContinue
  [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer)
}
```

The dashboard identifies this as a hostname supplied by an enrolled agent. A one-time credential establishes which browser record the agent can update. Hardware attestation requires separate managed-device infrastructure.

## Data and verification

Flyway migration `V21__signin_device_monitoring.sql` extends the existing sign-in log and sessions. It adds browser registration, one-time agent enrollment, and project and roster context. The context reflects project membership and the published roster at the time of the event. Sign-ins are evidence of access timing. Existing audit evidence stays append-only.

From `ERP_Tool/backend`, run `mvn verify` against the configured dedicated test database. From `ERP_Tool/frontend`, run `npm test` and `npm run build`. Review both a Super Admin and an employee account. The integration covers password and MFA results, per-user history, device approval and blocking, one-time agent enrollment, session revocation, and both export formats.
