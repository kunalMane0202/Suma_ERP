package com.suma.helpdesk;

import com.suma.support.IntegrationTest;
import com.suma.user.User;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HelpdeskIT extends IntegrationTest {

    @Test
    void supportRequestsArePrivateToOwnerAndAdminActionsAreAudited() throws Exception {
        User owner = createUser("L1");
        User other = createUser("L2");
        User admin = createUser("ADMIN");
        Session ownerSession = login(owner.getUsername());
        Session otherSession = login(other.getUsername());
        Session adminSession = login(admin.getUsername());
        String privateDescription = "Private support description marker 7d42";

        mvc.perform(post("/api/v1/helpdesk/requests").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":\"Login issue\",\"description\":\"" + privateDescription + "\"}"))
                .andExpect(status().isUnauthorized());
        long id = json(mvc.perform(auth(post("/api/v1/helpdesk/requests"), ownerSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":\"Login issue\",\"description\":\"" + privateDescription + "\"}"))
                .andExpect(status().isOk()).andReturn()).get("id").asLong();

        mvc.perform(auth(get("/api/v1/helpdesk/requests/me"), ownerSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].subject").value("Login issue"))
                .andExpect(jsonPath("$[0].description").doesNotExist());
        mvc.perform(auth(get("/api/v1/helpdesk/requests/me"), otherSession))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(auth(get("/api/v1/helpdesk/admin/requests"), ownerSession)).andExpect(status().isForbidden());

        mvc.perform(auth(get("/api/v1/helpdesk/admin/requests"), adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(id))
                .andExpect(jsonPath("$[0].description").value(privateDescription));
        mvc.perform(auth(put("/api/v1/helpdesk/admin/requests/" + id), adminSession)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"IN_PROGRESS\"}"))
                .andExpect(status().isOk());

        assertThat(jdbc.queryForObject("select status from erp_help_request where id = ?", String.class, id)).isEqualTo("IN_PROGRESS");
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_logs
                where entity_type = 'HelpdeskRequest' and entity_id = ?
                  and (action = 'HELP_REQUEST_CREATED' or action = 'HELP_REQUEST_STATUS_CHANGED')
                """, Integer.class, Long.toString(id))).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from audit_logs where details like ?", Integer.class, "%" + privateDescription + "%")).isZero();
    }

    @Test
    void onlyAdminsCanManageFaqsAndChatUsesPublishedExactMatches() throws Exception {
        User member = createUser("L1");
        User admin = createUser("ADMIN");
        Session memberSession = login(member.getUsername());
        Session adminSession = login(admin.getUsername());
        String question = "What is the private demo FAQ?";
        String answer = "Use the published portal guide.";

        mvc.perform(get("/api/v1/helpdesk/faqs")).andExpect(status().isUnauthorized());
        mvc.perform(auth(post("/api/v1/helpdesk/admin/faqs"), memberSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"" + question + "\",\"answer\":\"" + answer + "\",\"published\":false}"))
                .andExpect(status().isForbidden());

        long id = json(mvc.perform(auth(post("/api/v1/helpdesk/admin/faqs"), adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"" + question + "\",\"answer\":\"" + answer + "\",\"published\":false}"))
                .andExpect(status().isOk()).andReturn()).get("id").asLong();
        mvc.perform(auth(get("/api/v1/helpdesk/faqs"), memberSession))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.question == '" + question + "')]").isEmpty());
        mvc.perform(auth(post("/api/v1/helpdesk/chat"), memberSession).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"" + question + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.answer").value(org.hamcrest.Matchers.containsString("published portal FAQs")));

        mvc.perform(auth(put("/api/v1/helpdesk/admin/faqs/" + id), adminSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"" + question + "\",\"answer\":\"" + answer + "\",\"published\":true}"))
                .andExpect(status().isOk());
        mvc.perform(auth(get("/api/v1/helpdesk/faqs"), memberSession))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.question == '" + question + "')]").isNotEmpty());
        mvc.perform(auth(post("/api/v1/helpdesk/chat"), memberSession).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"WHAT IS THE PRIVATE DEMO FAQ?\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.answer").value(answer));
        mvc.perform(auth(put("/api/v1/helpdesk/admin/requests/123"), adminSession)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"invalid\"}"))
                .andExpect(status().isBadRequest());
    }
}
