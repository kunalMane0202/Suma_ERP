package com.suma.auth;

import com.suma.support.IntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.upokecenter.cbor.CBORObject;
import dev.samstevens.totp.code.DefaultCodeGenerator;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Duration;
import java.time.Instant;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class TrustCenterIT extends IntegrationTest {
    @Test
    void enrollmentWithholdsSessionUntilVerifiedAndTrustedDeviceCanBeRevoked() throws Exception {
        var employee = createUser("L1");
        jdbc.update("update users set etac_enrollment_required = true where id = ?", employee.getId());
        MvcResult enrollment = password(employee.getUsername()).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.method").value("ENROLL"))
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andExpect(cookie().doesNotExist("suma_rt")).andReturn();
        String id = json(enrollment).get("id").asText();
        String secret = json(enrollment).get("secret").asText();
        String qr = json(enrollment).get("enrollmentQr").asText();
        assertThat(qr).startsWith("data:image/png;base64,");
        var image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(
                Base64.getDecoder().decode(qr.substring(qr.indexOf(',') + 1))));
        int width = image.getWidth();
        int height = image.getHeight();
        var pixels = image.getRGB(0, 0, width, height, null, 0, width);
        var bitmap = new com.google.zxing.BinaryBitmap(new com.google.zxing.common.HybridBinarizer(
                new com.google.zxing.RGBLuminanceSource(width, height, pixels)));
        assertThat(new com.google.zxing.qrcode.QRCodeReader().decode(bitmap).getText())
                .isEqualTo("otpauth://totp/SUMA:" + employee.getUsername() + "?secret=" + secret + "&issuer=SUMA");
        String code = totp(secret);
        MvcResult verified = verify(id, code, true).andExpect(status().isOk())
                .andExpect(cookie().httpOnly("suma_trusted", true))
                .andExpect(jsonPath("$.recoveryCodes.length()").value(8)).andReturn();
        verify(id, code, true).andExpect(status().isUnauthorized());
        var token = json(verified);
        Session session = new Session(token.get("accessToken").asText(), verified.getResponse().getCookie("suma_rt"), token.get("user"));
        String device = json(mvc.perform(auth(get("/api/v1/trust/account"), session))
                .andExpect(status().isOk()).andReturn()).get("devices").get(0).get("id").asText();
        var cookie = verified.getResponse().getCookie("suma_trusted");
        mvc.perform(post("/api/v1/auth/login").cookie(cookie, verified.getResponse().getCookie("suma_browser")).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("username", employee.getUsername(), "password", PASSWORD))))
                .andExpect(status().isOk());
        mvc.perform(auth(delete("/api/v1/trust/devices/{id}", device), session)).andExpect(status().isNoContent());
        MvcResult newDevice = mvc.perform(post("/api/v1/auth/login").cookie(cookie, verified.getResponse().getCookie("suma_browser")).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("username", employee.getUsername(), "password", PASSWORD))))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.method").value("TOTP")).andReturn();
        String newId = json(newDevice).get("id").asText();
        verify(newId, code, false).andExpect(status().isUnauthorized());
        verify(newId, token.get("recoveryCodes").get(0).asText(), false).andExpect(status().isOk());
        var again = password(employee.getUsername()).andExpect(status().isAccepted()).andReturn();
        verify(json(again).get("id").asText(), token.get("recoveryCodes").get(0).asText(), false)
                .andExpect(status().isUnauthorized());
        mvc.perform(auth(delete("/api/v1/auth/sessions/{id}", token.get("user").get("sessionId").asText()), session))
                .andExpect(status().isNoContent());
        mvc.perform(auth(get("/api/v1/trust/account"), session)).andExpect(status().isUnauthorized());
    }

    @Test
    void challengeExpiresAndAttemptsPersist() throws Exception {
        var employee = createUser("L1");
        jdbc.update("update users set etac_enrollment_required = true where id = ?", employee.getId());
        var enrollment = password(employee.getUsername()).andExpect(status().isAccepted()).andReturn();
        String id = json(enrollment).get("id").asText();
        String secret = json(enrollment).get("secret").asText();
        for (int i = 0; i < 5; i++) verify(id, "invalid", false).andExpect(status().isUnauthorized());
        verify(id, totp(secret), false).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("select attempts from etac_challenges where id = ?", Integer.class, UUID.fromString(id))).isEqualTo(5);
        var fresh = password(employee.getUsername()).andExpect(status().isAccepted()).andReturn();
        clock.advance(Duration.ofMinutes(5));
        verify(json(fresh).get("id").asText(), totp(json(fresh).get("secret").asText()), false)
                .andExpect(status().isUnauthorized());
    }

    @Test
    void projectAuditIsScopedAndAppendOnly() throws Exception {
        var member = createUser("MANAGER");
        var outsider = createUser("MANAGER");
        UUID project = projectWithMember(member, null, false);
        UUID event = UUID.randomUUID();
        jdbc.update("insert into audit_logs (id, project_id, action, actor_id) values (?, ?, 'TICKET_CREATED', ?)",
                event, project, member.getId());
        mvc.perform(get("/api/v1/trust/projects/{id}/audit", project)).andExpect(status().isUnauthorized());
        mvc.perform(auth(get("/api/v1/trust/projects/{id}/audit", project), login(outsider.getUsername())))
                .andExpect(status().isForbidden());
        mvc.perform(auth(get("/api/v1/audit").param("actorId", member.getId().toString()), login(outsider.getUsername())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty());
        mvc.perform(auth(get("/api/v1/trust/projects/{id}/audit", project), login(member.getUsername())))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(event.toString()));
        assertThatThrownBy(() -> jdbc.update("update audit_logs set action = 'CHANGED' where id = ?", event))
                .hasMessageContaining("Audit entries are append-only");
        assertThatThrownBy(() -> jdbc.update("delete from audit_logs where id = ?", event))
                .hasMessageContaining("Audit entries are append-only");
        assertThatThrownBy(() -> jdbc.execute("truncate audit_logs"))
                .hasMessageContaining("Audit entries are append-only");
    }

    @Test
    void overnightRosterUsesProjectTimeAndOutagesAndLeaveStayOutOfScores() throws Exception {
        var admin = login(createUser("ADMIN").getUsername());
        var employee = createUser("L1");
        UUID project = projectWithMember(employee, null, false);
        jdbc.update("update projects set timezone = 'Asia/Kolkata' where id = ?", project);
        var draft = mvc.perform(auth(post("/api/v1/workforce/rosters").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("projectId", project, "name", "Overnight checks",
                                "startDate", "2026-12-05", "endDate", "2026-12-06", "timezone", "Asia/Kolkata"))), admin))
                .andExpect(status().isCreated()).andReturn();
        UUID id = UUID.fromString(json(draft).get("id").asText());
        jdbc.update("update workforce_rosters set status = 'PUBLISHED' where id = ?", id);
        jdbc.update("update workforce_roster_entries set shift_code = 'N' where roster_id = ?", id);
        jdbc.update("""
                insert into login_activity_logs (id, user_id, success, ip_address, ip_version, created_at)
                values (?, ?, true, '127.0.0.1', 4, '2026-12-06T01:00:00Z')
                """, UUID.randomUUID(), employee.getId());
        jdbc.update("""
                insert into workforce_employee_leaves(user_id,start_date,end_date,leave_type,status,reason)
                values (?, '2026-12-06', '2026-12-06', 'PLANNED', 'APPROVED', 'Approved leave')
                """, employee.getId());
        String root = "/api/v1/trust/projects/" + project;
        var roster = mvc.perform(auth(get(root + "/roster").param("from", "2026-12-05").param("to", "2026-12-06"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].outcome").value("APPROVED_LEAVE"))
                .andExpect(jsonPath("$[1].scheduledStart").value("2026-12-05T16:30:00Z"))
                .andExpect(jsonPath("$[1].observedLogin").value("2026-12-06T01:00:00Z"))
                .andExpect(jsonPath("$[1].outcome").value("LATE")).andReturn();
        mvc.perform(auth(get(root + "/scorecards").param("from", "2026-12-05").param("to", "2026-12-06"), admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].score").value(0));
        String entry = json(roster).get(1).get("entryId").asText();
        mvc.perform(auth(put(root + "/roster/" + entry).contentType(MediaType.APPLICATION_JSON)
                .content("{\"outcome\":\"OUTAGE\",\"note\":\"Verified service interruption\"}"), admin))
                .andExpect(status().isNoContent());
        mvc.perform(auth(get(root + "/scorecards").param("from", "2026-12-05").param("to", "2026-12-06"), admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].score").doesNotExist())
                .andExpect(jsonPath("$[0].metrics").isEmpty());
    }

    @Test
    void cookieRefreshRejectsUntrustedOriginAndPolicyRequiresStepUp() throws Exception {
        var admin = login(createUser("ADMIN").getUsername());
        mvc.perform(post("/api/v1/auth/refresh").cookie(admin.refresh())
                        .header("Origin", "https://untrusted.example").header("Sec-Fetch-Site", "cross-site"))
                .andExpect(status().isForbidden());
        mvc.perform(auth(put("/api/v1/trust/policy").contentType(MediaType.APPLICATION_JSON)
                .content("{\"trustDays\":30,\"retentionDays\":180,\"rosterGraceMinutes\":15}"), admin))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("MFA_STEP_UP_REQUIRED"));
    }

    @Test
    void requiredAdminPasskeyRegistersAndAuthenticatesWithVerifiedOriginAndSignature() throws Exception {
        var admin = createUser("ADMIN");
        jdbc.update("update etac_policy set require_admin_passkey = true where id = 1");
        try {
            var totp = json(password(admin.getUsername()).andExpect(status().isAccepted()).andReturn());
            var registration = json(verify(totp.get("id").asText(), totp(totp.get("secret").asText()), false)
                    .andExpect(status().isAccepted()).andExpect(jsonPath("$.method").value("PASSKEY_CREATE"))
                    .andExpect(cookie().doesNotExist("suma_rt")).andReturn());
            var keyGenerator = KeyPairGenerator.getInstance("EC");
            keyGenerator.initialize(new ECGenParameterSpec("secp256r1"));
            var keys = keyGenerator.generateKeyPair();
            var point = ((ECPublicKey) keys.getPublic()).getW();
            var cose = CBORObject.NewMap().Add(1, 2).Add(3, -7).Add(-1, 1)
                    .Add(-2, coordinate(point.getAffineX().toByteArray())).Add(-3, coordinate(point.getAffineY().toByteArray()));
            byte[] credentialId = sha256(admin.getId().toString().getBytes(StandardCharsets.UTF_8));
            byte[] coseBytes = cose.EncodeToBytes();
            byte[] authData = ByteBuffer.allocate(55 + credentialId.length + coseBytes.length)
                    .put(authData(0x45, 1)).put(new byte[16]).putShort((short) credentialId.length)
                    .put(credentialId).put(coseBytes).array();
            byte[] attestation = CBORObject.NewMap().Add("fmt", "none").Add("attStmt", CBORObject.NewMap())
                    .Add("authData", authData).EncodeToBytes();
            byte[] client = clientData(registration, "webauthn.create", "http://localhost:5173");
            var registrationResponse = Map.of("clientDataJSON", b64(client), "attestationObject", b64(attestation));
            passkey(registration, credentialId, registrationResponse).andExpect(status().isOk());
            passkey(registration, credentialId, registrationResponse).andExpect(status().isUnauthorized());

            var assertion = json(password(admin.getUsername()).andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.method").value("PASSKEY_GET")).andReturn());
            byte[] assertionData = authData(0x05, 2);
            byte[] wrongClient = clientData(assertion, "webauthn.get", "https://untrusted.example");
            passkey(assertion, credentialId, Map.of("clientDataJSON", b64(wrongClient), "authenticatorData", b64(assertionData),
                    "signature", b64(new byte[]{1, 2, 3}))).andExpect(status().isUnauthorized());
            byte[] correctClient = clientData(assertion, "webauthn.get", "http://localhost:5173");
            Signature signer = Signature.getInstance("SHA256withECDSA");
            signer.initSign(keys.getPrivate());
            signer.update(assertionData);
            signer.update(sha256(correctClient));
            passkey(assertion, credentialId, Map.of("clientDataJSON", b64(correctClient), "authenticatorData", b64(assertionData),
                    "signature", b64(signer.sign()), "userHandle", b64(admin.getId().toString().getBytes(StandardCharsets.UTF_8))))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.accessToken").isString());
        } finally {
            jdbc.update("update etac_policy set require_admin_passkey = false where id = 1");
        }
    }

    private byte[] clientData(JsonNode challenge, String type, String origin) throws Exception {
        String value = mapper.readTree(challenge.get("options").asText()).get("publicKey").get("challenge").asText();
        return mapper.writeValueAsBytes(Map.of("type", type, "challenge", value, "origin", origin, "crossOrigin", false));
    }

    private org.springframework.test.web.servlet.ResultActions passkey(JsonNode challenge, byte[] id, Map<String, String> response) throws Exception {
        String credential = mapper.writeValueAsString(Map.of("id", b64(id), "rawId", b64(id), "type", "public-key",
                "response", response, "clientExtensionResults", Map.of()));
        return mvc.perform(post("/api/v1/auth/verify").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("id", challenge.get("id").asText(), "credential", credential))));
    }

    private static byte[] authData(int flags, int counter) throws Exception {
        return ByteBuffer.allocate(37).put(sha256("localhost".getBytes(StandardCharsets.UTF_8)))
                .put((byte) flags).putInt(counter).array();
    }

    private static byte[] sha256(byte[] input) throws Exception { return MessageDigest.getInstance("SHA-256").digest(input); }
    private static String b64(byte[] bytes) { return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes); }
    private static byte[] coordinate(byte[] bytes) {
        byte[] value = new byte[32];
        bytes = Arrays.copyOfRange(bytes, Math.max(0, bytes.length - 32), bytes.length);
        System.arraycopy(bytes, 0, value, value.length - bytes.length, bytes.length);
        return value;
    }

    private org.springframework.test.web.servlet.ResultActions password(String username) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("username", username, "password", PASSWORD))));
    }

    private org.springframework.test.web.servlet.ResultActions verify(String id, String code, boolean remember) throws Exception {
        return mvc.perform(post("/api/v1/auth/verify").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("id", id, "code", code, "remember", remember))));
    }

    private String totp(String secret) throws Exception {
        return new DefaultCodeGenerator().generate(secret, Instant.now(clock).getEpochSecond() / 30);
    }
}
