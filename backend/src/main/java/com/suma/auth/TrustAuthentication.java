package com.suma.auth;

import com.suma.audit.AuditService;
import com.suma.common.ApiException;
import com.suma.config.SumaProperties;
import com.suma.integration.CredentialCipher;
import com.suma.notification.NotificationService;
import com.suma.security.AuthUser;
import com.suma.user.User;
import dev.samstevens.totp.code.DefaultCodeGenerator;
import dev.samstevens.totp.exceptions.CodeGenerationException;
import dev.samstevens.totp.secret.DefaultSecretGenerator;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.IntStream;

@Service
public class TrustAuthentication {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int ATTEMPTS = 5;
    private static final Duration CHALLENGE_TTL = Duration.ofMinutes(5);
    private final JdbcTemplate db;
    private final CredentialCipher cipher;
    private final NotificationService mail;
    private final LoginRateLimiter limiter;
    private final AuditService audit;
    private final SumaProperties props;
    private final Clock clock;
    private final DefaultSecretGenerator secrets = new DefaultSecretGenerator(32);
    private final DefaultCodeGenerator totp = new DefaultCodeGenerator();

    public TrustAuthentication(JdbcTemplate db, CredentialCipher cipher, NotificationService mail,
                               LoginRateLimiter limiter, AuditService audit, SumaProperties props, Clock clock) {
        this.db = db;
        this.cipher = cipher;
        this.mail = mail;
        this.limiter = limiter;
        this.audit = audit;
        this.props = props;
        this.clock = clock;
    }

    public record ChallengeResponse(UUID id, String method, String secret, String options, List<String> recoveryCodes,
                                    String enrollmentQr) {
        ChallengeResponse(UUID id, String method, String secret, String options, List<String> recoveryCodes) {
            this(id, method, secret, options, recoveryCodes, null);
        }
        ChallengeResponse(UUID id, String method, String secret) { this(id, method, secret, null, List.of()); }
    }
    record Challenge(UUID id, UUID userId, String purpose, String binding, String payload, int attempts) {}
    public record Device(UUID id, String label, Instant createdAt, Instant expiresAt) {}
    record Verification(List<String> recoveryCodes, String deviceToken, Duration deviceTtl) {}

    boolean required(User user) {
        return Boolean.TRUE.equals(db.queryForObject("""
                select p.require_mfa or (p.require_admin_passkey and ?) or u.etac_enrollment_required
                  or exists(select 1 from etac_mfa where user_id = u.id)
                from users u cross join etac_policy p where u.id = ? and p.id = 1
                """, Boolean.class, "ADMIN".equals(user.roleCode()), user.getId()));
    }

    public boolean enrolled(UUID userId) {
        return Boolean.TRUE.equals(db.queryForObject(
                "select exists(select 1 from etac_mfa where user_id = ?)", Boolean.class, userId));
    }

    boolean passkeyRequired(User user) {
        return "ADMIN".equals(user.roleCode()) && Boolean.TRUE.equals(db.queryForObject(
                "select require_admin_passkey from etac_policy where id = 1", Boolean.class));
    }

    public boolean permitsSession(User user, String method) {
        if (passkeyRequired(user)) return "PASSKEY".equals(method);
        return List.of("TOTP", "PASSKEY", "TRUSTED_DEVICE").contains(method) || !required(user);
    }

    boolean trusted(User user, String token) {
        if (token == null || passkeyRequired(user) || !enrolled(user.getId())) return false;
        var request = com.suma.ipmonitoring.SignInRequest.current();
        return Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from etac_trusted_devices d cross join etac_policy p
                  where d.user_id = ? and d.token_digest = ? and d.revoked_at is null and d.expires_at > ?
                    and d.created_at + p.trust_days * interval '1 day' > ?
                    and (d.browser_device_id is null or d.browser_device_id = ?))
                """, Boolean.class, user.getId(), digest("DEVICE", token), now(), now(), request == null ? null : request.deviceId));
    }

    ChallengeResponse startLogin(User user, String ip) {
        limit("trust-login", user.getId(), ip);
        lockAccount(user.getId());
        boolean enrolled = enrolled(user.getId());
        String method = enrolled ? "TOTP" : "ENROLL";
        String secret = enrolled ? null : secrets.generate();
        UUID id = createChallenge(user.getId(), method, digest("LOGIN_IP", ip),
                secret == null ? null : cipher.encrypt(secret));
        return enrolled ? new ChallengeResponse(id, method, null)
                : new ChallengeResponse(id, method, secret, null, List.of(), AuthenticatorQr.encode(user.getUsername(), secret));
    }

    Challenge lockLogin(UUID id, String ip) {
        UUID owner = db.query("select user_id from etac_challenges where id = ?",
                (rs, row) -> rs.getObject(1, UUID.class), id).stream().findFirst().orElseThrow(TrustAuthentication::invalid);
        com.suma.ipmonitoring.SignInRequest.identify(owner, null);
        lockAccount(owner);
        return lockChallenge(id, digest("LOGIN_IP", ip), "ENROLL", "TOTP", "PASSKEY_CREATE", "PASSKEY_GET", "PASSKEY_RECOVERY");
    }

    ChallengeResponse startPasskeyRecovery(UUID userId, String ip) {
        lockAccount(userId);
        limit("trust-recovery", userId, ip);
        UUID id = createChallenge(userId, "PASSKEY_RECOVERY", digest("LOGIN_IP", ip), null);
        return new ChallengeResponse(id, "PASSKEY_RECOVERY", null);
    }

    void authorizePasskeyReplacement(Challenge challenge, String code) {
        if (code == null || !code.matches("[\u0041-Za-z0-9_-]{22}") || !verifyFactor(challenge.userId(), code)) fail(challenge);
        db.update("delete from etac_passkeys where user_id = ?", challenge.userId());
        consume(challenge.id());
        audit.log("PASSKEY_RECOVERY", "User", challenge.userId(), null);
    }

    Verification verifyLogin(Challenge challenge, String code, boolean remember, String label, boolean privileged) {
        UUID userId = challenge.userId();
        lockAccount(userId);
        List<String> recoveryCodes = List.of();
        if ("ENROLL".equals(challenge.purpose())) {
            if (enrolled(userId)) throw invalid();
            String secret = cipher.decrypt(challenge.payload());
            Long counter = matchingCounter(secret, code, -1);
            if (counter == null) fail(challenge);
            db.update("insert into etac_mfa values (?, ?, ?, ?)", userId, challenge.payload(), now(), counter);
            recoveryCodes = IntStream.range(0, 8).mapToObj(i -> randomToken(16)).toList();
            for (String recovery : recoveryCodes) {
                db.update("insert into etac_recovery_codes values (?, ?)", userId, digest("RECOVERY", recovery));
            }
            audit.log("MFA_ENROLLED", "User", userId, null);
        } else if (!verifyFactor(userId, code)) {
            fail(challenge);
        }
        consume(challenge.id());
        String token = remember && !privileged ? randomToken(32) : null;
        Duration ttl = Duration.ofDays(db.queryForObject("select trust_days from etac_policy where id = 1", Integer.class));
        if (token != null) {
            String deviceLabel = label == null || label.isBlank() ? "Browser" : label.substring(0, Math.min(120, label.length()));
            var request = com.suma.ipmonitoring.SignInRequest.current();
            db.update("""
                    insert into etac_trusted_devices(id,user_id,token_digest,label,created_at,expires_at,browser_device_id)
                    values (?, ?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), userId, digest("DEVICE", token), deviceLabel, now(), now().plus(ttl),
                    request == null ? null : request.deviceId);
            audit.log("TRUSTED_DEVICE_ADDED", "User", userId, null);
        }
        return new Verification(recoveryCodes, token, ttl);
    }

    @Transactional
    public void stepUp(AuthUser user, String code, String ip) {
        limit("trust-step-up", user.id(), ip);
        lockAccount(user.id());
        if (!verifyFactor(user.id(), code)) throw invalid();
        db.update("update user_sessions set mfa_verified_at = ? where id = ? and user_id = ? and status = 'ACTIVE'",
                now(), user.sessionId(), user.id());
        audit.log("MFA_STEP_UP", "UserSession", user.sessionId(), null);
    }

    public void requireRecentForEnrolled(UUID userId, UUID sessionId) {
        if (enrolled(userId)) requireRecent(userId, sessionId);
    }

    public void requireRecent(UUID userId, UUID sessionId) {
        if (!Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from user_sessions where id = ? and user_id = ? and status = 'ACTIVE'
                    and mfa_verified_at > ?)
                """, Boolean.class, sessionId, userId, now().minus(Duration.ofMinutes(10))))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "MFA_STEP_UP_REQUIRED", "Verify your authenticator in the Trust Center first");
        }
    }

    boolean verifyFactor(UUID userId, String code) {
        if (code == null || code.isBlank()) return false;
        if (!code.matches("[0-9]{6}")) {
            return db.update("delete from etac_recovery_codes where user_id = ? and digest = ?",
                    userId, digest("RECOVERY", code.trim())) == 1;
        }
        return db.query("select encrypted_secret, last_counter from etac_mfa where user_id = ? for update",
                (rs, row) -> {
                    Long counter = matchingCounter(cipher.decrypt(rs.getString(1)), code, rs.getLong(2));
                    if (counter == null) return false;
                    db.update("update etac_mfa set last_counter = ? where user_id = ? and last_counter < ?", counter, userId, counter);
                    return true;
                }, userId).stream().findFirst().orElse(false);
    }

    UUID sendSetupCode(User user, String invitationHash, String ip) {
        limit("trust-otp-send", user.getId(), ip);
        lockAccount(user.getId());
        Boolean recent = db.queryForObject("""
                select exists(select 1 from etac_challenges where user_id = ? and purpose = 'SETUP_OTP' and created_at > ?)
                """, Boolean.class, user.getId(), now().minusSeconds(60));
        if (Boolean.TRUE.equals(recent)) throw throttled();
        String code = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
        UUID id = createChallenge(user.getId(), "SETUP_OTP", invitationHash, null);
        db.update("update etac_challenges set payload = ? where id = ?", digest("OTP:" + id, code), id);
        String body = "Your SUMA account verification code is " + code + ". It expires in five minutes.";
        mail.enqueueEmail(user.getEmail(), "SUMA account verification", cipher.encrypt(body), null, null, null,
                "TrustVerification", id.toString(), 1);
        return id;
    }

    void verifySetup(UUID userId, UUID id, String invitationHash, String code, String ip) {
        limit("trust-otp-verify", userId, ip);
        if (id == null || code == null) throw invalid();
        Challenge challenge = lockChallenge(id, invitationHash, "SETUP_OTP");
        if (!challenge.userId().equals(userId) || !equal(challenge.payload(), digest("OTP:" + id, code))) fail(challenge);
        consume(id);
    }

    public List<Device> devices(UUID userId) {
        return db.query("""
                select id, label, created_at, expires_at from etac_trusted_devices
                where user_id = ? and revoked_at is null and expires_at > ? order by created_at desc
                """, (rs, row) -> new Device(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getObject(3, OffsetDateTime.class).toInstant(), rs.getObject(4, OffsetDateTime.class).toInstant()), userId, now());
    }

    @Transactional
    public void revokeDevice(AuthUser caller, UUID id) {
        requireRecentForEnrolled(caller.id(), caller.sessionId());
        if (db.update("update etac_trusted_devices set revoked_at = ? where id = ? and user_id = ? and revoked_at is null",
                now(), id, caller.id()) == 0) throw ApiException.notFound("Trusted device");
        audit.log("TRUSTED_DEVICE_REVOKED", "TrustedDevice", id, null);
    }

    public void revokeDevices(UUID userId) {
        db.update("update etac_trusted_devices set revoked_at = ? where user_id = ? and revoked_at is null", now(), userId);
        db.update("update etac_challenges set consumed_at = ? where user_id = ? and consumed_at is null", now(), userId);
    }

    void markVerified(UUID sessionId) {
        db.update("update user_sessions set mfa_verified_at = ? where id = ?", now(), sessionId);
    }

    void requireEnrollment(UUID userId) {
        db.update("update users set etac_enrollment_required = true where id = ?", userId);
    }

    void resetAuthenticator(UUID userId) {
        db.update("delete from etac_recovery_codes where user_id = ?", userId);
        db.update("delete from etac_mfa where user_id = ?", userId);
        audit.log("MFA_AUTHENTICATOR_RESET", "User", userId, null);
    }

    UUID createChallenge(UUID userId, String purpose, String binding, String payload) {
        UUID id = UUID.randomUUID();
        db.update("update etac_challenges set consumed_at = ? where user_id = ? and purpose = ? and consumed_at is null",
                now(), userId, purpose);
        db.update("""
                insert into etac_challenges (id, user_id, purpose, bound_hash, payload, created_at, expires_at)
                values (?, ?, ?, ?, ?, ?, ?)
                """, id, userId, purpose, binding, payload, now(), now().plus(CHALLENGE_TTL));
        return id;
    }

    Challenge lockChallenge(UUID id, String binding, String... purposes) {
        return db.query("""
                select id, user_id, purpose, bound_hash, payload, attempts from etac_challenges
                where id = ? and expires_at > ? and consumed_at is null and attempts < ? for update
                """, (rs, row) -> new Challenge(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getString(3), rs.getString(4), rs.getString(5), rs.getInt(6)), id, now(), ATTEMPTS)
                .stream().filter(c -> List.of(purposes).contains(c.purpose()) && equal(c.binding(), binding))
                .findFirst().orElseThrow(TrustAuthentication::invalid);
    }

    void lockAccount(UUID id) {
        db.queryForObject("select id from users where id = ? for update", UUID.class, id);
    }

    void consume(UUID id) {
        db.update("update etac_challenges set consumed_at = ?, payload = null where id = ?", now(), id);
    }

    void fail(Challenge challenge) {
        db.update("update etac_challenges set attempts = attempts + 1 where id = ?", challenge.id());
        audit.log("MFA_VERIFICATION_FAILED", "User", challenge.userId(), null);
        throw invalid();
    }

    void limit(String purpose, UUID userId, String ip) {
        if (!limiter.tryAcquire(purpose + ":ip:" + ip) || !limiter.tryAcquire(purpose + ":user:" + userId)) {
            throw throttled();
        }
    }

    String digest(String purpose, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(props.encryptionKey().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((purpose + "\u0000" + value).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Unable to authenticate verification data", ex);
        }
    }

    private Long matchingCounter(String secret, String code, long last) {
        if (code == null || !code.matches("[0-9]{6}")) return null;
        long current = Instant.now(clock).getEpochSecond() / 30;
        try {
            for (long counter = current + 1; counter >= current - 1; counter--) {
                if (counter > last && equal(totp.generate(secret, counter), code)) return counter;
            }
            return null;
        } catch (CodeGenerationException ex) {
            throw new IllegalStateException("Unable to verify authenticator code", ex);
        }
    }

    OffsetDateTime now() { return Instant.now(clock).atOffset(ZoneOffset.UTC); }
    private static boolean equal(String a, String b) {
        return a != null && b != null && MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
    private static String randomToken(int size) {
        byte[] bytes = new byte[size];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    static ApiException invalid() {
        return ApiException.unauthorized("VERIFICATION_FAILED", "The verification code or challenge is invalid or expired");
    }
    private static ApiException throttled() {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "VERIFICATION_THROTTLED", "Wait before requesting or verifying another code");
    }
}
