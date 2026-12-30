package com.suma.workforce;

import com.suma.support.IntegrationTest;
import com.suma.user.User;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class WorkforcePlanningIT extends IntegrationTest {
    @Test
    void createsEmployeePopulatedDraftAndRejectsStaleCellEdits() throws Exception {
        User admin = createUser("ADMIN");
        User employee = createUser("L1");
        UUID projectId = projectWithMember(employee, null, false);
        Session session = login(admin.getUsername());

        var created = mvc.perform(auth(post("/api/v1/workforce/rosters")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("""
                                {"projectId":"%s","name":"December roster","startDate":"2026-12-01",
                                 "endDate":"2026-12-03","timezone":"Asia/Kolkata","creationMethod":"BLANK"}
                                """.formatted(projectId)), session))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.timezone").value("Asia/Kolkata"))
                .andReturn();
        UUID rosterId = UUID.fromString(json(created).get("id").asText());
        var entries = mvc.perform(auth(get("/api/v1/workforce/rosters/{id}/entries", rosterId), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andReturn();
        UUID entryId = UUID.fromString(json(entries).get(0).get("id").asText());

        mvc.perform(auth(put("/api/v1/workforce/rosters/{id}/cells", rosterId)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("""
                                {"entryId":"%s","expectedVersion":0,"shift":"M"}
                                """.formatted(entryId)), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shift").value("M"))
                .andExpect(jsonPath("$.version").value(1));
        mvc.perform(auth(put("/api/v1/workforce/rosters/{id}/cells", rosterId)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("""
                                {"entryId":"%s","expectedVersion":0,"shift":"G"}
                                """.formatted(entryId)), session))
                .andExpect(status().isConflict());
    }

    @Test
    void deletesOnlyTheSelectedDraftAndItsEntries() throws Exception {
        User admin = createUser("ADMIN");
        User employee = createUser("L1");
        UUID projectId = projectWithMember(employee, null, false);
        Session session = login(admin.getUsername());
        String request = """
                {"projectId":"%s","name":"%s","startDate":"2026-12-01","endDate":"2026-12-01",
                 "timezone":"Asia/Kolkata","creationMethod":"BLANK"}
                """;
        var first = mvc.perform(auth(post("/api/v1/workforce/rosters").contentType("application/json")
                        .content(request.formatted(projectId, "Draft to delete")), session))
                .andExpect(status().isCreated()).andReturn();
        var second = mvc.perform(auth(post("/api/v1/workforce/rosters").contentType("application/json")
                        .content(request.formatted(projectId, "Draft to keep")), session))
                .andExpect(status().isCreated()).andReturn();
        UUID deletedId = UUID.fromString(json(first).get("id").asText());

        mvc.perform(auth(delete("/api/v1/workforce/rosters/{id}", deletedId), login(employee.getUsername())))
                .andExpect(status().isForbidden());
        mvc.perform(auth(delete("/api/v1/workforce/rosters/{id}", deletedId), session))
                .andExpect(status().isNoContent());
        mvc.perform(auth(get("/api/v1/workforce/rosters/{id}", deletedId), session))
                .andExpect(status().isNotFound());
        org.junit.jupiter.api.Assertions.assertEquals(0, jdbc.queryForObject(
                "select count(*) from workforce_roster_entries where roster_id = ?", Integer.class, deletedId));
        mvc.perform(auth(get("/api/v1/workforce/projects/{id}/rosters", projectId), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(json(second).get("id").asText()));
    }

    @Test
    void renamesShiftCodesAcrossRosterEntriesAndProtectsAssignedCodesFromDeletion() throws Exception {
        User admin = createUser("ADMIN");
        User employee = createUser("L1");
        UUID projectId = projectWithMember(employee, null, false);
        Session session = login(admin.getUsername());
        for (String code : java.util.List.of("SHIFTTEST", "SHIFTUNUSED")) {
            mvc.perform(auth(put("/api/v1/workforce/shift-types")
                            .contentType("application/json")
                            .content("""
                                    {"code":"%s","startTime":"06:00","endTime":"15:00","active":true}
                                    """.formatted(code)), session))
                    .andExpect(status().isOk());
        }
        var roster = mvc.perform(auth(post("/api/v1/workforce/rosters")
                        .contentType("application/json")
                        .content("""
                                {"projectId":"%s","name":"Shift code test","startDate":"2026-12-01",
                                 "endDate":"2026-12-01","timezone":"Asia/Kolkata","creationMethod":"BLANK"}
                                """.formatted(projectId)), session))
                .andExpect(status().isCreated()).andReturn();
        UUID rosterId = UUID.fromString(json(roster).get("id").asText());
        var entries = mvc.perform(auth(get("/api/v1/workforce/rosters/{id}/entries", rosterId), session))
                .andExpect(status().isOk()).andReturn();
        String entryId = json(entries).get(0).get("id").asText();
        mvc.perform(auth(put("/api/v1/workforce/rosters/{id}/cells", rosterId)
                        .contentType("application/json")
                        .content("""
                                {"entryId":"%s","expectedVersion":0,"shift":"SHIFTTEST"}
                                """.formatted(entryId)), session))
                .andExpect(status().isOk());
        mvc.perform(auth(put("/api/v1/workforce/shift-types/SHIFTTEST")
                        .contentType("application/json")
                        .content("""
                                {"code":"MORNING","startTime":"06:00","endTime":"15:00","active":true}
                                """), session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("MORNING"));
        mvc.perform(auth(get("/api/v1/workforce/rosters/{id}/entries", rosterId), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].shift").value("MORNING"))
                .andExpect(jsonPath("$[0].version").value(2));
        mvc.perform(auth(delete("/api/v1/workforce/shift-types/MORNING"), session))
                .andExpect(status().isConflict());
        mvc.perform(auth(delete("/api/v1/workforce/shift-types/SHIFTTEST"), session))
                .andExpect(status().isNotFound());
        mvc.perform(auth(delete("/api/v1/workforce/shift-types/SHIFTUNUSED"), session))
                .andExpect(status().isNoContent());
    }


    @Test
    void automaticGenerationFillsConfiguredCoverageAndReportsNoShortage() throws Exception {
        User admin = createUser("ADMIN");
        User employee = createUser("L1");
        UUID projectId = projectWithMember(employee, null, false);
        Session session = login(admin.getUsername());
        var created = mvc.perform(auth(post("/api/v1/workforce/rosters")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("""
                                {"projectId":"%s","name":"Coverage roster","startDate":"2026-12-01",
                                 "endDate":"2026-12-03","timezone":"Asia/Kolkata","creationMethod":"BLANK"}
                                """.formatted(projectId)), session))
                .andExpect(status().isCreated()).andReturn();
        UUID rosterId = UUID.fromString(json(created).get("id").asText());
        jdbc.update("""
                insert into workforce_project_shift_requirements (project_id, shift_code, min_staff)
                values (?, 'M', 1)
                """, projectId);

        mvc.perform(auth(post("/api/v1/workforce/rosters/{id}/generate", rosterId), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assigned").value(3))
                .andExpect(jsonPath("$.shortages").isEmpty());
        mvc.perform(auth(get("/api/v1/workforce/rosters/{id}/entries", rosterId), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].shift").value("M"));
    }

    @Test
    void generationUsesWeeklyOffFallbackAndCreditsExistingAssignmentsOnRetry() throws Exception {
        User admin = createUser("ADMIN");
        User available = createUser("L1");
        User firstWeeklyOff = createUser("L1");
        User secondWeeklyOff = createUser("L1");
        User onLeave = createUser("L1");
        UUID projectId = projectWithMember(available, null, false);
        for (User employee : java.util.List.of(firstWeeklyOff, secondWeeklyOff, onLeave)) {
            jdbc.update("insert into project_members (project_id, user_id, designation) values (?, ?, 'MEMBER')",
                    projectId, employee.getId());
        }
        jdbc.update("insert into user_weekly_offs (user_id, day_of_week) values (?, 6), (?, 6)",
                firstWeeklyOff.getId(), secondWeeklyOff.getId());
        jdbc.update("""
                insert into workforce_employee_leaves (user_id, start_date, end_date, leave_type, status, reason)
                values (?, date '2026-12-05', date '2026-12-05', 'PLANNED', 'APPROVED', 'Approved day off')
                """, onLeave.getId());
        jdbc.update("""
                insert into workforce_project_shift_requirements (project_id, shift_code, min_staff)
                select ?, code, 1 from workforce_shift_types where code in ('E', 'G', 'M', 'N')
                """, projectId);

        Session session = login(admin.getUsername());
        var created = mvc.perform(auth(post("/api/v1/workforce/rosters")
                        .contentType("application/json")
                        .content("""
                                {"projectId":"%s","name":"Weekend coverage","startDate":"2026-12-05",
                                 "endDate":"2026-12-05","timezone":"Asia/Kolkata","creationMethod":"BLANK"}
                                """.formatted(projectId)), session))
                .andExpect(status().isCreated()).andReturn();
        UUID rosterId = UUID.fromString(json(created).get("id").asText());

        mvc.perform(auth(post("/api/v1/workforce/rosters/{id}/generate", rosterId), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assigned").value(3))
                .andExpect(jsonPath("$.warningAssignments").value(2))
                .andExpect(jsonPath("$.shortages.length()").value(1))
                .andExpect(jsonPath("$.shortages[0]").value("2026-12-05 N: 0/1 assigned; no eligible employee"));
        mvc.perform(auth(get("/api/v1/workforce/rosters/{id}/validation", rosterId), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.employeeCode == '%s')].shift", available.getEmployeeCode())
                        .value(org.hamcrest.Matchers.contains("E")))
                .andExpect(jsonPath("$[?(@.result == 'WEEKLY_OFF_CONFLICT')]")
                        .value(org.hamcrest.Matchers.hasSize(2)));
        mvc.perform(auth(post("/api/v1/workforce/rosters/{id}/generate", rosterId), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assigned").value(0))
                .andExpect(jsonPath("$.shortages.length()").value(1))
                .andExpect(jsonPath("$.shortages[0]").value("2026-12-05 N: 0/1 assigned; no eligible employee"));
    }

    @Test
    void importsValidatesAndPublishesUsingErpProjectMembership() throws Exception {
        User admin = createUser("ADMIN");
        User employee = createUser("L1");
        UUID projectId = projectWithMember(employee, null, false);
        Session session = login(admin.getUsername());
        MockMultipartFile file = csv("employee_id,date,shift\n" + employee.getEmployeeCode() + ",2026-12-01,M\n");

        var imported = mvc.perform(auth(multipart("/api/v1/workforce/rosters/import")
                        .file(file).param("projectId", projectId.toString()).param("period", "2026-12"), session))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.issues[0].result").value("VERIFIED"))
                .andReturn();
        UUID rosterId = UUID.fromString(json(imported).get("id").asText());

        mvc.perform(auth(get("/api/v1/workforce/rosters/{id}/entries", rosterId), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].employeeCode").value(employee.getEmployeeCode()));
        mvc.perform(auth(post("/api/v1/workforce/rosters/{id}/publish", rosterId), session))
                .andExpect(status().isNoContent());
        mvc.perform(auth(delete("/api/v1/workforce/rosters/{id}", rosterId), session))
                .andExpect(status().isConflict());
        mvc.perform(auth(get("/api/v1/workforce/projects/{id}/rosters", projectId), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("PUBLISHED"));

        Session employeeSession = login(employee.getUsername());
        var ownRoster = mvc.perform(auth(get("/api/v1/workforce/my-roster"), employeeSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].entry.employeeCode").value(employee.getEmployeeCode()))
                .andReturn();
        UUID entryId = UUID.fromString(json(ownRoster).get(0).get("entry").get("id").asText());
        var request = mvc.perform(auth(post("/api/v1/workforce/requests")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("""
                                {"rosterId":"%s","entryId":"%s","requestType":"CORRECTION",
                                 "requestedShift":"G","reason":"Requested correction"}
                                """.formatted(rosterId, entryId)), employeeSession))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();
        UUID requestId = UUID.fromString(json(request).get("id").asText());
        mvc.perform(auth(post("/api/v1/workforce/requests/{id}/approve", requestId)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Verified against project plan\"}"), session))
                .andExpect(status().isNoContent());
        mvc.perform(auth(get("/api/v1/workforce/rosters/{id}/entries", rosterId), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].shift").value("G"));
    }

    @Test
    void allowsSchedulingWarningsButRequiresAnAssignmentForEveryCell() throws Exception {
        User admin = createUser("ADMIN");
        User employee = createUser("L1");
        UUID projectId = projectWithMember(employee, null, false);
        Session session = login(admin.getUsername());
        jdbc.update("insert into user_weekly_offs (user_id, day_of_week) values (?, 3)", employee.getId());

        var created = mvc.perform(auth(post("/api/v1/workforce/rosters")
                        .contentType("application/json")
                        .content("""
                                {"projectId":"%s","name":"Conflict warnings","startDate":"2026-12-01",
                                 "endDate":"2026-12-03","timezone":"Asia/Kolkata","creationMethod":"BLANK"}
                                """.formatted(projectId)), session))
                .andExpect(status().isCreated()).andReturn();
        UUID rosterId = UUID.fromString(json(created).get("id").asText());
        jdbc.update("""
                update workforce_roster_entries
                set shift_code = case work_date when date '2026-12-01' then 'N' when date '2026-12-02' then 'M' end
                where roster_id = ?
                """, rosterId);

        var validation = mvc.perform(auth(get("/api/v1/workforce/rosters/{id}/validation", rosterId), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].result").value("SHIFT_OVERLAP"))
                .andExpect(jsonPath("$[0].severity").value("WARNING"))
                .andExpect(jsonPath("$[1].result").value("WEEKLY_OFF_CONFLICT"))
                .andExpect(jsonPath("$[1].severity").value("WARNING"))
                .andExpect(jsonPath("$[2].result").value("UNASSIGNED"))
                .andExpect(jsonPath("$[2].severity").value("ERROR"))
                .andReturn();
        mvc.perform(auth(post("/api/v1/workforce/rosters/{id}/submit", rosterId), session))
                .andExpect(status().isConflict());

        mvc.perform(auth(put("/api/v1/workforce/rosters/{id}/cells", rosterId)
                        .contentType("application/json")
                        .content("""
                                {"entryId":"%s","expectedVersion":0,"shift":"WO"}
                                """.formatted(json(validation).get(2).get("id").asText())), session))
                .andExpect(status().isOk());
        mvc.perform(auth(post("/api/v1/workforce/rosters/{id}/submit", rosterId), session))
                .andExpect(status().isNoContent());
        mvc.perform(auth(post("/api/v1/workforce/rosters/{id}/approve", rosterId)
                        .contentType("application/json")
                        .content("{\"reason\":\"Reviewed scheduling warnings\"}"), session))
                .andExpect(status().isNoContent());
        mvc.perform(auth(post("/api/v1/workforce/rosters/{id}/publish", rosterId), session))
                .andExpect(status().isNoContent());
    }

    @Test
    void reportsUnknownEmployeesAndDuplicateWorkdaysInsteadOfPublishing() throws Exception {
        User admin = createUser("ADMIN");
        User employee = createUser("L1");
        UUID projectId = projectWithMember(employee, null, false);
        Session session = login(admin.getUsername());
        MockMultipartFile file = csv("""
                employee_id,date,shift
                %s,2026-12-01,M
                %s,2026-12-01,G
                UNKNOWN,2026-12-01,M
                """.formatted(employee.getEmployeeCode(), employee.getEmployeeCode()).trim() + "\n");

        var imported = mvc.perform(auth(multipart("/api/v1/workforce/rosters/import")
                        .file(file).param("projectId", projectId.toString()).param("period", "2026-12"), session))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.issues[0].result").value("DUPLICATE_DAY"))
                .andExpect(jsonPath("$.issues[1].result").value("DUPLICATE_DAY"))
                .andExpect(jsonPath("$.issues[2].result").value("UNKNOWN_EMPLOYEE"))
                .andReturn();
        UUID rosterId = UUID.fromString(json(imported).get("id").asText());
        mvc.perform(auth(post("/api/v1/workforce/rosters/{id}/publish", rosterId), session))
                .andExpect(status().isConflict());
    }

    @Test
    void enforcesExistingProjectScopeAndWritePermissions() throws Exception {
        User member = createUser("L1");
        User outsider = createUser("L1");
        UUID projectId = projectWithMember(member, null, false);
        Session memberSession = login(member.getUsername());
        Session outsiderSession = login(outsider.getUsername());
        MockMultipartFile file = csv("employee_id,date,shift\n" + member.getEmployeeCode() + ",2026-12-01,M\n");

        mvc.perform(auth(get("/api/v1/workforce/projects/{id}/rosters", projectId), outsiderSession))
                .andExpect(status().isForbidden());
        mvc.perform(auth(multipart("/api/v1/workforce/rosters/import")
                        .file(file).param("projectId", projectId.toString()).param("period", "2026-12"), memberSession))
                .andExpect(status().isForbidden());
    }

    private MockMultipartFile csv(String content) {
        return new MockMultipartFile("file", "roster.csv", "text/csv", content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
