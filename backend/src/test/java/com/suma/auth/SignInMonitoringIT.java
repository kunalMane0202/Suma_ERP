package com.suma.auth;

import com.suma.support.IntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class SignInMonitoringIT extends IntegrationTest {
    private static final String SIGN_INS = "/api/v1/security/sign-ins";

    @Test
    void recordsDeviceAndEmployeeContextAndScopesHistoryAndExports() throws Exception {
        var employee = createUser("L1");
        var outsider = createUser("L1");
        var project = projectWithMember(employee, null, false);
        var failure = signIn(employee.getUsername(), "bad-password", null)
                .andExpect(status().isUnauthorized()).andReturn();
        Cookie browser = failure.getResponse().getCookie("suma_browser");
        assertThat(browser).isNotNull();
        assertThat(browser.isHttpOnly()).isTrue();
        clock.advance(java.time.Duration.ofSeconds(1));
        var success = signIn(employee.getUsername(), PASSWORD, browser).andExpect(status().isOk()).andReturn();
        var credentials = json(success);
        Session employeeSession = new Session(credentials.get("accessToken").asText(),
                success.getResponse().getCookie("suma_rt"),credentials.get("user"));
        var records = mvc.perform(auth(get(SIGN_INS).param("project",project.toString()), employeeSession))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].employeeCode").value(employee.getEmployeeCode()))
                .andExpect(jsonPath("$.content[0].email").value(employee.getEmail()))
                .andExpect(jsonPath("$.content[0].outcome").value("SUCCESS"))
                .andExpect(jsonPath("$.content[0].os").value("Windows"))
                .andExpect(jsonPath("$.content[0].browserVersion").value("130.0.0.0"))
                .andExpect(jsonPath("$.content[0].location").value("Loopback"))
                .andExpect(jsonPath("$.content[0].projects").value(org.hamcrest.Matchers.containsString("NO PUBLISHED ASSIGNMENT")))
                .andExpect(jsonPath("$.content[1].outcome").value("FAILED")).andReturn();
        var events = json(records).get("content");
        assertThat(events.get(0).get("deviceId").asText()).isEqualTo(events.get(1).get("deviceId").asText());
        assertThat(records.getResponse().getContentAsString()).doesNotContain("bad-password", browser.getValue());
        mvc.perform(auth(get(SIGN_INS + "/summary").param("project",project.toString()), employeeSession))
                .andExpect(status().isOk()).andExpect(jsonPath("$.attempts").value(2))
                .andExpect(jsonPath("$.successful").value(1)).andExpect(jsonPath("$.failed").value(1));
        Session outsiderSession = login(outsider.getUsername());
        mvc.perform(auth(get(SIGN_INS).param("employee",employee.getEmail()), outsiderSession))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get(SIGN_INS)).andExpect(status().isUnauthorized());
        mvc.perform(auth(get(SIGN_INS + "/policy"), employeeSession)).andExpect(status().isForbidden());
        var csv = mvc.perform(auth(get(SIGN_INS + "/export").param("format","csv"), employeeSession))
                .andExpect(status().isOk()).andExpect(header().string("Content-Disposition", "attachment; filename=erp-sign-ins.csv")).andReturn();
        assertThat(csv.getResponse().getContentAsString()).contains("Sign-in (IST)", employee.getEmail()).doesNotContain("bad-password");
        var excel = mvc.perform(auth(get(SIGN_INS + "/export").param("format","xlsx"), employeeSession))
                .andExpect(status().isOk()).andReturn();
        assertThat(excel.getResponse().getContentAsByteArray()).startsWith((byte) 'P',(byte) 'K');
    }

    @Test
    void recordsOtpPendingMfaPendingAndRejectedWithoutCreatingSession() throws Exception {
        var pending = createUser("L1");
        String invitation = "test-invitation-" + UUID.randomUUID();
        jdbc.update("update users set status='INACTIVE' where id=?", pending.getId());
        jdbc.update("""
                insert into password_action_tokens(id,user_id,token_hash,purpose,expires_at) values (?,?,?,'SETUP',?)
                """, UUID.randomUUID(),pending.getId(),AuthService.hash(invitation),OffsetDateTime.now(clock).plusHours(1));
        mvc.perform(post("/api/v1/auth/password/challenge").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("token",invitation))))
                .andExpect(status().isOk());
        var employee = createUser("L1");
        jdbc.update("update users set etac_enrollment_required=true where id=?",employee.getId());
        var response = signIn(employee.getUsername(),PASSWORD,null).andExpect(status().isAccepted()).andReturn();
        clock.advance(java.time.Duration.ofSeconds(1));
        mvc.perform(post("/api/v1/auth/verify").cookie(response.getResponse().getCookie("suma_browser"))
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(
                                Map.of("id",json(response).get("id").asText(),"code","bad"))))
                .andExpect(status().isUnauthorized());
        var admin = login(createUser("ADMIN").getUsername());
        mvc.perform(auth(get(SIGN_INS).param("employee",pending.getEmployeeCode()).param("status","PENDING_OTP"),admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(auth(get(SIGN_INS).param("employee",employee.getEmployeeCode()),admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].outcome").value("FAILED_MFA"))
                .andExpect(jsonPath("$.content[0].sessionId").doesNotExist())
                .andExpect(jsonPath("$.content[1].outcome").value("PENDING_MFA"));
    }

    @Test
    void registeredDeviceCanBeApprovedAndAttestedOnceAndBlockingRevokesItsSession() throws Exception {
        var employee = createUser("L1");
        var login = signIn(employee.getUsername(),PASSWORD,null).andExpect(status().isOk()).andReturn();
        var tokens = json(login);
        Session employeeSession = new Session(tokens.get("accessToken").asText(),login.getResponse().getCookie("suma_rt"),tokens.get("user"));
        var row = json(mvc.perform(auth(get(SIGN_INS),employeeSession)).andExpect(status().isOk()).andReturn()).get("content").get(0);
        String device = "/api/v1/security/sign-in-devices/" + employee.getId() + "/" + row.get("deviceId").asText();
        mvc.perform(auth(put(device + "/registration").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Support workstation\",\"hostname\":\"workstation\"}"),employeeSession))
                .andExpect(status().isNoContent());
        mvc.perform(auth(put(device + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"APPROVED\"}"),employeeSession)).andExpect(status().isForbidden());
        var admin = login(createUser("ADMIN").getUsername());
        mvc.perform(auth(put(device + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"APPROVED\"}"),admin)).andExpect(status().isNoContent());
        var claim = json(mvc.perform(auth(post(device + "/agent"),admin)).andExpect(status().isOk()).andReturn());
        String attestation = mapper.writeValueAsString(Map.of("credential",claim.get("credential").asText(),"hostname","support-pc"));
        mvc.perform(post("/api/v1/security/device-attestation").contentType(MediaType.APPLICATION_JSON).content(attestation))
                .andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/security/device-attestation").contentType(MediaType.APPLICATION_JSON).content(attestation))
                .andExpect(status().isUnauthorized());
        mvc.perform(auth(get(SIGN_INS).param("device","support-pc"),admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].hostnameSource").value("AGENT"));
        mvc.perform(auth(put(device + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"BLOCKED\"}"),admin)).andExpect(status().isNoContent());
        mvc.perform(auth(get(SIGN_INS),employeeSession)).andExpect(status().isUnauthorized());
        signIn(employee.getUsername(),PASSWORD,login.getResponse().getCookie("suma_browser")).andExpect(status().isForbidden());
        mvc.perform(auth(get(SIGN_INS).param("status","BLOCKED").param("employee",employee.getEmployeeCode()),admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].reason").value("DEVICE_BLOCKED"));
    }

    @Test
    void policyRequiresApprovalAndCanChallengeANewlyApprovedBrowser() throws Exception {
        var admin = login(createUser("ADMIN").getUsername());
        var list = json(mvc.perform(auth(get(SIGN_INS).param("status","SUCCESS"),admin))
                .andExpect(status().isOk()).andReturn()).get("content");
        var adminEvent = java.util.stream.StreamSupport.stream(list.spliterator(), false)
                .filter(event -> event.get("sessionId").asText().equals(admin.me().get("sessionId").asText()))
                .findFirst().orElseThrow();
        String policy = "/api/v1/security/sign-ins/policy";
        String options = "{\"failedLoginThreshold\":5,\"lockMinutes\":15,\"retentionDays\":30,\"newDeviceMfa\":true,\"approvalRequired\":true}";
        mvc.perform(auth(put(policy).contentType(MediaType.APPLICATION_JSON).content(options),admin))
                .andExpect(status().isBadRequest());
        approve(admin, adminEvent);
        mvc.perform(auth(put(policy).contentType(MediaType.APPLICATION_JSON).content(options),admin))
                .andExpect(status().isOk());
        try {
            var employee = createUser("L1");
            var blocked = signIn(employee.getUsername(), PASSWORD, null).andExpect(status().isForbidden()).andReturn();
            var history = json(mvc.perform(auth(get(SIGN_INS).param("employee", employee.getEmployeeCode()),admin))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].reason").value("DEVICE_APPROVAL_REQUIRED"))
                    .andReturn());
            approve(admin, history.get("content").get(0));
            signIn(employee.getUsername(), PASSWORD, blocked.getResponse().getCookie("suma_browser"))
                    .andExpect(status().isAccepted()).andExpect(jsonPath("$.method").value("ENROLL"));
            mvc.perform(auth(put(policy).contentType(MediaType.APPLICATION_JSON)
                    .content(options.replace("\"approvalRequired\":true","\"approvalRequired\":false")),admin))
                    .andExpect(status().isOk());
            signIn(employee.getUsername(), PASSWORD, null).andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.method").value("ENROLL"));
        } finally {
            mvc.perform(auth(put(policy).contentType(MediaType.APPLICATION_JSON).content("""
                    {"failedLoginThreshold":5,"lockMinutes":15,"retentionDays":30,"newDeviceMfa":false,"approvalRequired":false}
                    """),admin)).andExpect(status().isOk());
        }
    }

    private void approve(Session admin, com.fasterxml.jackson.databind.JsonNode event) throws Exception {
        mvc.perform(auth(put("/api/v1/security/sign-in-devices/{userId}/{deviceId}/status",
                        event.get("userId").asText(), event.get("deviceId").asText())
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"APPROVED\"}"),admin))
                .andExpect(status().isNoContent());
    }

    private org.springframework.test.web.servlet.ResultActions signIn(String username, String password, Cookie browser) throws Exception {
        var request = post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0) Chrome/130.0.0.0 Safari/537.36")
                .content(mapper.writeValueAsString(Map.of("username",username,"password",password)));
        if (browser != null) request.cookie(browser);
        return mvc.perform(request);
    }
}
