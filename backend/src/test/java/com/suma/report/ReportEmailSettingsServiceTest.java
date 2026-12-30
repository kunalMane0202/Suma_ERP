package com.suma.report;

import com.suma.common.ApiException;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ReportEmailSettingsServiceTest {
    @Test
    void parsesMultipleRecipientsAndRemovesDuplicates() {
        assertEquals(List.of("reports@example.com", "team@example.com"),
                ReportEmailSettingsService.parseRecipients("reports@example.com; team@example.com\nREPORTS@example.com"));
    }

    @Test
    void rejectsInvalidAddressesAndMoreThanTwentyRecipients() {
        assertThrows(ApiException.class, () -> ReportEmailSettingsService.parseRecipients("not-an-email"));
        List<String> addresses = new ArrayList<>();
        for (int i = 0; i < 21; i++) addresses.add("user" + i + "@example.com");
        assertThrows(ApiException.class, () -> ReportEmailSettingsService.parseRecipients(String.join(",", addresses)));
    }

    @Test
    void scheduledPeriodsUsePreviousCompleteCalendarRanges() {
        LocalDate today = LocalDate.of(2026, 12, 2);

        assertEquals(new ReportEmailService.Period(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 1)),
                ReportEmailService.periodFor("DAILY", today));
        assertEquals(new ReportEmailService.Period(LocalDate.of(2026, 11, 23), LocalDate.of(2026, 11, 29), LocalDate.of(2026, 11, 23)),
                ReportEmailService.periodFor("WEEKLY", today));
        assertEquals(new ReportEmailService.Period(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 1)),
                ReportEmailService.periodFor("MONTHLY", today));
    }
}
