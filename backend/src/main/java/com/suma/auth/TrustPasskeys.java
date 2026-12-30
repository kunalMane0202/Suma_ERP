package com.suma.auth;

import com.suma.audit.AuditService;
import com.suma.user.User;
import com.yubico.webauthn.AssertionRequest;
import com.yubico.webauthn.CredentialRepository;
import com.yubico.webauthn.FinishAssertionOptions;
import com.yubico.webauthn.FinishRegistrationOptions;
import com.yubico.webauthn.RegisteredCredential;
import com.yubico.webauthn.RelyingParty;
import com.yubico.webauthn.StartAssertionOptions;
import com.yubico.webauthn.StartRegistrationOptions;
import com.yubico.webauthn.data.AuthenticatorSelectionCriteria;
import com.yubico.webauthn.data.ByteArray;
import com.yubico.webauthn.data.PublicKeyCredential;
import com.yubico.webauthn.data.PublicKeyCredentialCreationOptions;
import com.yubico.webauthn.data.PublicKeyCredentialDescriptor;
import com.yubico.webauthn.data.PublicKeyCredentialParameters;
import com.yubico.webauthn.data.RelyingPartyIdentity;
import com.yubico.webauthn.data.UserIdentity;
import com.yubico.webauthn.data.UserVerificationRequirement;
import com.yubico.webauthn.exception.AssertionFailedException;
import com.yubico.webauthn.exception.RegistrationFailedException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class TrustPasskeys implements CredentialRepository {
    private final JdbcTemplate db;
    private final TrustAuthentication trust;
    private final AuditService audit;
    private final RelyingParty relyingParty;

    public TrustPasskeys(JdbcTemplate db, TrustAuthentication trust, AuditService audit,
                         @Value("${suma.public-url:http://localhost:5173}") String publicUrl) {
        this.db = db;
        this.trust = trust;
        this.audit = audit;
        URI url = URI.create(publicUrl);
        this.relyingParty = RelyingParty.builder()
                .identity(RelyingPartyIdentity.builder().id(url.getHost()).name("SUMA Tracking Tool").build())
                .credentialRepository(this)
                .origins(Set.of(url.getScheme() + "://" + url.getRawAuthority()))
                .preferredPubkeyParams(List.of(PublicKeyCredentialParameters.ES256, PublicKeyCredentialParameters.RS256))
                .build();
    }

    boolean hasKey(UUID userId) {
        return Boolean.TRUE.equals(db.queryForObject(
                "select exists(select 1 from etac_passkeys where user_id = ?)", Boolean.class, userId));
    }

    TrustAuthentication.ChallengeResponse start(User user, String ip, boolean create, List<String> recoveryCodes) {
        UUID userId = user.getId();
        trust.lockAccount(userId);
        trust.limit("trust-passkeys", userId, ip);
        String method = create ? "PASSKEY_CREATE" : "PASSKEY_GET";
        String binding = trust.digest("LOGIN_IP", ip);
        try {
            if (create) {
                var request = relyingParty.startRegistration(StartRegistrationOptions.builder()
                        .user(UserIdentity.builder().name(userId.toString()).displayName(user.getFullName()).id(handle(userId)).build())
                        .authenticatorSelection(AuthenticatorSelectionCriteria.builder()
                                .userVerification(UserVerificationRequirement.REQUIRED).build())
                        .build());
                UUID id = trust.createChallenge(userId, method, binding, request.toJson());
                return new TrustAuthentication.ChallengeResponse(id, method, null, request.toCredentialsCreateJson(), recoveryCodes);
            }
            var request = relyingParty.startAssertion(StartAssertionOptions.builder().username(userId.toString())
                    .userVerification(UserVerificationRequirement.REQUIRED).build());
            UUID id = trust.createChallenge(userId, method, binding, request.toJson());
            return new TrustAuthentication.ChallengeResponse(id, method, null, request.toCredentialsGetJson(), recoveryCodes);
        } catch (IOException ex) {
            throw new IllegalStateException("Unable to start passkey verification", ex);
        }
    }

    void finish(TrustAuthentication.Challenge challenge, String credential) {
        if (credential == null || credential.isBlank()) trust.fail(challenge);
        try {
            if ("PASSKEY_CREATE".equals(challenge.purpose())) {
                var result = relyingParty.finishRegistration(FinishRegistrationOptions.builder()
                        .request(PublicKeyCredentialCreationOptions.fromJson(challenge.payload()))
                        .response(PublicKeyCredential.parseRegistrationResponseJson(credential)).build());
                if (!result.isUserVerified()) trust.fail(challenge);
                int inserted = db.update("""
                        insert into etac_passkeys values (?, ?, ?, ?, ?) on conflict do nothing
                        """, result.getKeyId().getId().getBase64Url(), challenge.userId(),
                        result.getPublicKeyCose().getBase64Url(), result.getSignatureCount(), trust.now());
                if (inserted != 1) trust.fail(challenge);
                audit.log("PASSKEY_ENROLLED", "User", challenge.userId(), null);
            } else {
                var result = relyingParty.finishAssertion(FinishAssertionOptions.builder()
                        .request(AssertionRequest.fromJson(challenge.payload()))
                        .response(PublicKeyCredential.parseAssertionResponseJson(credential)).build());
                if (!result.isSuccess() || !result.isUserVerified()
                        || !challenge.userId().toString().equals(result.getUsername())) trust.fail(challenge);
                db.update("update etac_passkeys set signature_count = ? where credential_id = ? and user_id = ?",
                        result.getSignatureCount(), result.getCredential().getCredentialId().getBase64Url(), challenge.userId());
            }
            trust.consume(challenge.id());
        } catch (RegistrationFailedException | AssertionFailedException | IOException | IllegalArgumentException ex) {
            trust.fail(challenge);
        }
    }

    @Override
    public Set<PublicKeyCredentialDescriptor> getCredentialIdsForUsername(String username) {
        return db.queryForList("select credential_id from etac_passkeys where user_id = ?", String.class, UUID.fromString(username))
                .stream().map(id -> PublicKeyCredentialDescriptor.builder().id(bytes(id)).build()).collect(Collectors.toSet());
    }

    @Override
    public Optional<ByteArray> getUserHandleForUsername(String username) {
        return Optional.of(handle(UUID.fromString(username)));
    }

    @Override
    public Optional<String> getUsernameForUserHandle(ByteArray userHandle) {
        try {
            return Optional.of(UUID.fromString(new String(userHandle.getBytes(), StandardCharsets.UTF_8)).toString());
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<RegisteredCredential> lookup(ByteArray credentialId, ByteArray userHandle) {
        return lookupAll(credentialId).stream().filter(c -> c.getUserHandle().equals(userHandle)).findFirst();
    }

    @Override
    public Set<RegisteredCredential> lookupAll(ByteArray credentialId) {
        return Set.copyOf(db.query("select user_id, public_key, signature_count from etac_passkeys where credential_id = ?",
                (rs, row) -> RegisteredCredential.builder().credentialId(credentialId)
                        .userHandle(handle(rs.getObject(1, UUID.class))).publicKeyCose(bytes(rs.getString(2)))
                        .signatureCount(rs.getLong(3)).build(), credentialId.getBase64Url()));
    }

    private static ByteArray handle(UUID id) { return new ByteArray(id.toString().getBytes(StandardCharsets.UTF_8)); }
    private static ByteArray bytes(String value) { return new ByteArray(Base64.getUrlDecoder().decode(value)); }
}
