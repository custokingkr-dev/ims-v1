package com.custoking.ims.operationsservice.application.whatsapp;

import org.junit.jupiter.api.Test;
import java.util.LinkedHashMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class CompletionDateTest {
    @Test void theSchoolRequiredDateIsTheFallbackBeforePlanning() {
        assertEquals("2026-12-15",CompletionDate.resolve(Map.of(),"2026-12-15"));
    }
    @Test void aFirstPlanningTargetReplacesTheRequiredDate() {
        assertEquals("2026-12-18",CompletionDate.resolve(Map.of(2,Map.of("targetCompletion","2026-12-18")),"2026-12-15"));
    }
    @Test void aRevisionWinsEvenWhenALaterStageHasAPlanningTarget() {
        assertEquals("2026-12-20",CompletionDate.resolve(Map.of(3,Map.of("revisedCompletion","2026-12-20"),
                8,Map.of("targetCompletion","2026-12-25")),"2026-12-15"));
    }
    @Test void stageOrderWinsOverMapInsertionOrderAndCalendarRecency() {
        Map<Integer,Map<String,Object>> data=new LinkedHashMap<>();
        data.put(8,Map.of("revisedCompletion","2026-12-19"));
        data.put(3,Map.of("revisedCompletion","2026-12-25"));
        assertEquals("2026-12-19",CompletionDate.resolve(data,"2026-12-15"));
    }
    @Test void absentBlankAndUnrenderableValuesFallBackLikeTheOrderTile() {
        assertEquals("2026-12-18",CompletionDate.resolve(Map.of(3,Map.of("revisedCompletion",""),
                4,Map.of("revisedCompletion","2026-13-10"),2,Map.of("targetCompletion","2026-12-18")),"2026-12-15"));
        assertNull(CompletionDate.resolve(Map.of(),null));
    }
    @Test void savedDateStringsAreNotShiftedThroughATimeZone() {
        assertEquals("2027-01-01",CompletionDate.resolve(Map.of(2,Map.of("targetCompletion","2027-01-01")),null));
    }
    @Test void legacyCalendarLabelsAreNotSilentlyReinterpreted() {
        // Current model.formatDay validates shape/month and displays saved day labels literally.
        // New writes are separately validated by StepDataRules; do not reinterpret old saved data here.
        assertEquals("2026-02-31",CompletionDate.resolve(Map.of(2,Map.of("targetCompletion","2026-02-31")),null));
    }
}
