package com.suma.project;

import com.fasterxml.jackson.databind.JsonNode;
import com.suma.support.IntegrationTest;
import com.suma.user.User;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ProjectIntelligenceBudgetIT extends IntegrationTest {
    @Test
    void createsImmutableProjectScopedVersionsAndAuditsWithoutBudgetValues() throws Exception {
        User admin = createUser("ADMIN");
        UUID project = projectWithMember(createUser("L1"), null, false);
        UUID otherProject = projectWithMember(createUser("L1"), null, false);
        Session session = login(admin.getUsername());

        JsonNode first = json(mvc.perform(auth(post("/api/v1/projects/" + project + "/intelligence/budget"), session)
                        .contentType(MediaType.APPLICATION_JSON).content(budgetJson(987654321)))
                .andExpect(status().isCreated()).andReturn());
        assertThat(first.get("version").asInt()).isEqualTo(1);
        assertThat(first.get("budget").get("revenue").asInt()).isEqualTo(987654321);

        JsonNode second = json(mvc.perform(auth(post("/api/v1/projects/" + project + "/intelligence/budget"), session)
                        .contentType(MediaType.APPLICATION_JSON).content(budgetJson(123456)))
                .andExpect(status().isCreated()).andReturn());
        assertThat(second.get("version").asInt()).isEqualTo(2);

        JsonNode workspace = json(mvc.perform(auth(get("/api/v1/projects/" + project + "/intelligence/budget"), session))
                .andExpect(status().isOk()).andReturn());
        assertThat(workspace.get("current").get("version").asInt()).isEqualTo(2);
        assertThat(workspace.get("history")).hasSize(2);

        JsonNode oldVersion = json(mvc.perform(auth(get("/api/v1/projects/" + project + "/intelligence/budget/versions/1"), session))
                .andExpect(status().isOk()).andReturn());
        assertThat(oldVersion.get("budget").get("revenue").asInt()).isEqualTo(987654321);

        JsonNode otherWorkspace = json(mvc.perform(auth(get("/api/v1/projects/" + otherProject + "/intelligence/budget"), session))
                .andExpect(status().isOk()).andReturn());
        assertThat(otherWorkspace.get("current")).isNull();
        assertThat(otherWorkspace.get("history")).isEmpty();

        String auditDetails = jdbc.queryForObject("""
                select string_agg(details, ' ')
                from audit_logs
                where action = 'PROJECT_INTELLIGENCE_BUDGET_SAVED' and entity_id = ?
                """, String.class, project.toString());
        assertThat(auditDetails).contains("Saved project budget version");
        assertThat(auditDetails).doesNotContain("987654321", "123456");
    }

    @Test
    void enforcesProjectScopeWritePermissionAndBudgetValidation() throws Exception {
        User member = createUser("L1");
        User outside = createUser("L1");
        UUID project = projectWithMember(member, null, false);
        UUID hiddenProject = projectWithMember(createUser("L1"), null, false);

        Session memberSession = login(member.getUsername());
        mvc.perform(auth(get("/api/v1/projects/" + project + "/intelligence/budget"), memberSession))
                .andExpect(status().isOk());
        mvc.perform(auth(post("/api/v1/projects/" + project + "/intelligence/budget"), memberSession)
                        .contentType(MediaType.APPLICATION_JSON).content(budgetJson(1000)))
                .andExpect(status().isForbidden());
        mvc.perform(auth(get("/api/v1/projects/" + hiddenProject + "/intelligence/budget"), memberSession))
                .andExpect(status().isNotFound());

        Session outsideSession = login(outside.getUsername());
        mvc.perform(auth(get("/api/v1/projects/" + project + "/intelligence/budget"), outsideSession))
                .andExpect(status().isNotFound());

        Session adminSession = login(createUser("ADMIN").getUsername());
        mvc.perform(auth(post("/api/v1/projects/" + project + "/intelligence/budget"), adminSession)
                        .contentType(MediaType.APPLICATION_JSON).content(budgetJson(-1)))
                .andExpect(status().isBadRequest());
    }

    private String budgetJson(long revenue) {
        return """
                {
                  "lines": [{
                    "id": "line-1",
                    "label": "Engineering",
                    "quantity": 1,
                    "rate": 100,
                    "actual": 90,
                    "included": true
                  }],
                  "revenue": %d,
                  "months": 12,
                  "reserve": 5,
                  "awards": [60000, 5000, 7500, 15000, 5000]
                }
                """.formatted(revenue);
    }
}
