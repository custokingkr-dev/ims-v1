package com.custoking.ims.operationsservice.application.orderworkflow.rules;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class WorkflowCompletionEstimateTest {
    private static final ZoneId SCHOOL = ZoneId.of("Asia/Kolkata");

    @Test void chainsMixedUnitsInStageExecutionOrderAcrossAWeekend() {
        Instant friday = Instant.parse("2026-10-23T09:30:00Z"); // Friday 15:00 school time.
        assertEquals(LocalDate.of(2026, 10, 27), WorkflowCompletionEstimate.date(friday, List.of(Sla.hours(48), Sla.workingDays(1)), SCHOOL));
        assertEquals(LocalDate.of(2026, 10, 28), WorkflowCompletionEstimate.date(friday, List.of(Sla.workingDays(1), Sla.hours(48)), SCHOOL));
    }

    @Test void skipsNoTimerStagesWithoutInventingAnEntirelyUntimedEstimate() {
        Instant placed = Instant.parse("2026-10-19T04:00:00Z");
        assertNull(WorkflowCompletionEstimate.date(placed, List.of(), SCHOOL));
        assertNull(WorkflowCompletionEstimate.date(placed, Arrays.asList(null, null), SCHOOL));
        assertEquals(LocalDate.of(2026, 10, 20), WorkflowCompletionEstimate.date(placed, Arrays.asList(null, Sla.hours(24), null), SCHOOL));
    }

    @Test void returnsTheSchoolCalendarDateAtTheFinalDeadline() {
        Instant placed = Instant.parse("2026-10-19T18:00:00Z");
        assertEquals(LocalDate.of(2026, 10, 20), WorkflowCompletionEstimate.date(placed, List.of(Sla.hours(1)), SCHOOL));
        assertEquals(LocalDate.of(2026, 10, 19), WorkflowCompletionEstimate.date(placed, List.of(Sla.hours(1)), ZoneId.of("UTC")));
    }
}
