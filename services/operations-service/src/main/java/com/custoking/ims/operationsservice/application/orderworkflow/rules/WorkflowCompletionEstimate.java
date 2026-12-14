package com.custoking.ims.operationsservice.application.orderworkflow.rules;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/** The full workflow estimate from original placement, using effective stage timers in execution order. */
public final class WorkflowCompletionEstimate {
    private WorkflowCompletionEstimate() { }

    /** No-timer stages add no time; an entirely untimed path has no estimate. */
    public static LocalDate date(Instant placedAt, Iterable<Sla> stageSlas, ZoneId zone) {
        Instant completion = placedAt;
        boolean timed = false;
        for (Sla sla : stageSlas) {
            if (sla != null) {
                completion = sla.deadline(completion, zone);
                timed = true;
            }
        }
        return timed ? completion.atZone(zone).toLocalDate() : null;
    }
}
