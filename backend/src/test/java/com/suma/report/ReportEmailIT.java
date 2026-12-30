package com.suma.report;

import com.suma.support.IntegrationTest;
import com.suma.user.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReportEmailIT extends IntegrationTest {
    @Autowired ReportEmailService reportEmail;

    @Test
    void manualReportEmailUsesConfiguredMultipleRecipients() throws Exception {
        User admin = createUser("ADMIN");
        Session session = login(admin.getUsername());
        mvc.perform(put("/api/v1/settings/report-email").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("recipients", "first@example.com, second@example.com",
                                "frequency", "OFF", "hourUtc", 8, "reportType", "team"))).header("Authorization", "Bearer " + session.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recipients").value("first@example.com, second@example.com"))
                .andExpect(jsonPath("$.reportType").value("team"));

        int before = jdbc.queryForObject("select count(*) from email_outbox where related_type = 'OPERATIONAL_REPORT'", Integer.class);
        mvc.perform(post("/api/v1/reports/daily/email").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("from", "2026-12-01", "to", "2026-12-01", "recipients", "")))
                        .header("Authorization", "Bearer " + session.token()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.queued").value(2));
        int after = jdbc.queryForObject("select count(*) from email_outbox where related_type = 'OPERATIONAL_REPORT'", Integer.class);
        assertThat(after - before).isEqualTo(2);
    }

    @Test
    void scheduledReportQueuesOnceForItsCompletedDailyPeriod() throws Exception {
        User admin = createUser("ADMIN");
        Session session = login(admin.getUsername());
        LocalDate runDay = LocalDate.now(ZoneOffset.UTC).plusDays(ThreadLocalRandom.current().nextInt(1000, 3000));
        mvc.perform(put("/api/v1/settings/report-email").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("recipients", "daily@example.com", "frequency", "DAILY",
                                "hourUtc", 8, "reportType", "team")))
                        .header("Authorization", "Bearer " + session.token()))
                .andExpect(status().isOk());

        clock.set(runDay.atTime(9, 0).toInstant(ZoneOffset.UTC));
        assertThat(reportEmail.runScheduled()).isEqualTo(1);
        assertThat(reportEmail.runScheduled()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from report_email_runs where report_type = 'team' and frequency = 'DAILY' and period_start = ?",
                Integer.class, runDay.minusDays(1))).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from email_outbox where related_type = 'OPERATIONAL_REPORT' and related_id like 'team:%'",
                Integer.class)).isPositive();
    }
}
