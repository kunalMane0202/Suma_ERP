package com.workforce;

import org.junit.jupiter.api.Test;

import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PlannerServiceTest {
    @Test
    void overnightShiftDurationWrapsToFollowingDay() {
        var shift = new PlannerDtos.ShiftView("N", "Night", LocalTime.of(22, 0),
                LocalTime.of(7, 0), "#000000", null, true, false);

        assertEquals(9.0, PlannerService.shiftDurationHours(shift));
    }

    @Test
    void nonWorkingShiftHasNoScheduledHours() {
        var shift = new PlannerDtos.ShiftView("WO", "Weekly Off", null, null,
                "#000000", null, true, false);

        assertEquals(0.0, PlannerService.shiftDurationHours(shift));
    }

    @Test
    void csvExportQuotesFieldsAndNeutralizesFormulaCells() {
        assertEquals("\"'=1+1\"", PlannerService.csvValue("=1+1"));
        assertEquals("\"A\"\"B\"", PlannerService.csvValue("A\"B"));
    }
}
