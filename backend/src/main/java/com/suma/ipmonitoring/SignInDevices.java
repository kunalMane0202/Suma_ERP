package com.suma.ipmonitoring;

import com.suma.audit.AuditService;
import com.suma.common.ApiException;
import com.suma.settings.SettingsService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

@Service
public class SignInDevices {
    public static final String COOKIE = "suma_browser";
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcTemplate db;
    private final SettingsService settings;
    private final AuditService audit;
    private final Clock clock;

    public SignInDevices(JdbcTemplate db, SettingsService settings, AuditService audit, Clock clock) {
        this.db = db;
        this.settings = settings;
        this.audit = audit;
        this.clock = clock;
    }

    public record Device(UUID userId, UUID deviceId, String name, String hostname, String hostnameSource, String status,
                         boolean recognized) {}

    public static boolean validToken(String token) { return token != null && token.matches("[A-Za-z0-9_-]{43}"); }

    public static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    UUID id(String token) {
        ByteBuffer hash = ByteBuffer.wrap(digest("erp-browser-v1:" + token));
        return new UUID(hash.getLong(), hash.getLong());
    }

    /** Called after primary credentials, and again before issuing a session after MFA. */
    public boolean recognize(UUID userId) {
        var request = SignInRequest.current();
        if (request == null) return false;
        db.update("""
                insert into signin_devices (user_id, device_id, first_seen, last_seen) values (?, ?, ?, ?)
                on conflict (user_id, device_id) do update set last_seen = excluded.last_seen
                """, userId, request.deviceId, now(), now());
        Device device = find(userId, request.deviceId).orElseThrow();
        request.recognized = device.recognized() || "APPROVED".equals(device.status());
        if ("BLOCKED".equals(device.status())) {
            SignInRequest.blocked("DEVICE_BLOCKED");
            throw new ApiException(HttpStatus.FORBIDDEN, "DEVICE_BLOCKED", "This browser device has been blocked");
        }
        if (enabled("security.device_approval_required") && !"APPROVED".equals(device.status())) {
            SignInRequest.blocked("DEVICE_APPROVAL_REQUIRED");
            throw new ApiException(HttpStatus.FORBIDDEN, "DEVICE_APPROVAL_REQUIRED", "This browser device needs administrator approval");
        }
        return !device.recognized() && enabled("security.new_device_mfa");
    }

    public void markAuthenticated(UUID userId) {
        var request = SignInRequest.current();
        if (request == null) return;
        db.update("update signin_devices set auth_seen_at = coalesce(auth_seen_at, ?) where user_id = ? and device_id = ?",
                now(), userId, request.deviceId);
    }

    public boolean blocked(UUID userId, UUID deviceId) {
        return deviceId != null && Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from signin_devices where user_id = ? and device_id = ? and status = 'BLOCKED')
                """, Boolean.class, userId, deviceId));
    }

    public Optional<Device> find(UUID userId, UUID deviceId) {
        return db.query("""
                select user_id, device_id, name, hostname, hostname_source, status, auth_seen_at is not null
                from signin_devices where user_id = ? and device_id = ?
                """, (rs, row) -> new Device(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getString(6), rs.getBoolean(7)), userId, deviceId).stream().findFirst();
    }

    public boolean enabled(String key) { return Boolean.parseBoolean(settings.get(key, "false")); }

    @Transactional
    public void register(UUID userId, UUID deviceId, String name, String hostname) {
        String host = hostname == null || hostname.isBlank() ? null : hostname.trim();
        int updated = db.update("""
                update signin_devices set name = ?,
                  hostname = case when hostname_source = 'AGENT' then hostname else ? end,
                  hostname_source = case when hostname_source = 'AGENT' then 'AGENT' when ?::text is not null then 'MANUAL' end
                where user_id = ? and device_id = ? and status <> 'BLOCKED' and auth_seen_at is not null
                """, name.trim(), host, host, userId, deviceId);
        if (updated == 0) throw ApiException.notFound("Authenticated device");
        audit.log("SIGNIN_DEVICE_REGISTERED", "SignInDevice", deviceId, null);
    }

    @Transactional
    public void decide(UUID userId, UUID deviceId, String status) {
        if (db.update("update signin_devices set status = ? where user_id = ? and device_id = ?", status, userId, deviceId) == 0) {
            throw ApiException.notFound("Browser device");
        }
        if ("BLOCKED".equals(status)) {
            db.update("delete from signin_device_enrollment where user_id = ? and device_id = ?", userId, deviceId);
            revokeTrust(userId, deviceId);
        }
        audit.log("SIGNIN_DEVICE_" + status, "SignInDevice", deviceId, "Account " + userId);
    }

    @Transactional
    public void revokeTrust(UUID userId, UUID deviceId) {
        if (find(userId, deviceId).isEmpty()) throw ApiException.notFound("Browser device");
        int revoked = db.update("""
                update etac_trusted_devices set revoked_at = ? where user_id = ? and browser_device_id = ? and revoked_at is null
                """, now(), userId, deviceId);
        if (revoked > 0) audit.log("SIGNIN_DEVICE_TRUST_REVOKED", "SignInDevice", deviceId, null);
    }

    @Transactional
    public String issueAgentCredential(UUID userId, UUID deviceId) {
        Device device = find(userId, deviceId).orElseThrow(() -> ApiException.notFound("Browser device"));
        if (!"APPROVED".equals(device.status())) throw ApiException.conflict("Approve the browser device before enrolling an agent");
        db.update("delete from signin_device_enrollment where user_id = ? and device_id = ?", userId, deviceId);
        String token = newToken();
        db.update("insert into signin_device_enrollment values (?, ?, ?, ?)", agentDigest(token), userId, deviceId, now().plusMinutes(10));
        audit.log("SIGNIN_AGENT_CREDENTIAL_ISSUED", "SignInDevice", deviceId, null);
        return token;
    }

    @Transactional
    public void attest(String token, String hostname) {
        int updated = db.update("""
                with claim as (
                  delete from signin_device_enrollment where digest = ? and expires_at > ?
                  returning user_id, device_id
                )
                update signin_devices d set hostname = ?, hostname_source = 'AGENT'
                  from claim c where c.user_id = d.user_id and c.device_id = d.device_id and d.status = 'APPROVED'
                """, agentDigest(token), now(), hostname);
        if (updated != 1) throw ApiException.unauthorized("AGENT_ENROLLMENT_INVALID", "The enrollment credential is invalid or expired");
        audit.log("SIGNIN_AGENT_HOSTNAME_REGISTERED", "SignInDevice", null, null);
    }

    private static String agentDigest(String value) { return HexFormat.of().formatHex(digest("erp-agent-v1:" + value)); }
    private OffsetDateTime now() { return clock.instant().atOffset(ZoneOffset.UTC); }
    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
