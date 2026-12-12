package com.custoking.ims.operationsservice.application.orderworkflow.template;

import com.custoking.ims.operationsservice.application.orderworkflow.rules.StepDataRules;
import com.custoking.ims.operationsservice.application.orderworkflow.rules.WorkflowRuleViolation;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class BeltFollowUpPolicyTest {
    private final WorkflowTemplate base = new ClasspathWorkflowTemplates().get(WorkflowTemplates.GENERAL_ITEM);

    @Test void onlyBeltsUseTheFiveSpecificProductionChecks() {
        var belt = EffectiveWorkflowTemplate.resolve(base,"BELTS").step(7).orElseThrow();
        assertEquals(List.of("BUCKLE DESIGN PRINTED","NIWAR PRINTED","BUCKLE READY FOR STITCHING","STITCHING COMPLETED","PACKED"),
                belt.checklists().get("beltFollowUpChecks").items());
        assertFalse(belt.checklists().containsKey("followUpChecks"));
        assertEquals("beltFollowUpChecks",belt.gates().stream().filter(g->g.type()==GateType.ALL_CHECKED).findFirst().orElseThrow().checklist());
        assertTrue(belt.blocks().stream().anyMatch(b->"beltFollowUpChecks".equals(b.checklist())));
        for(String category:List.of("TIES","FLUTE_BOARDS","CERTIFICATES","REPORT_CARDS","BROCHURES","STANDEES","OTHER")) {
            assertEquals(base.step(7),EffectiveWorkflowTemplate.resolve(base,category).step(7),category);
        }
        assertTrue(base.step(7).orElseThrow().checklists().containsKey("followUpChecks"));
    }

    @Test void historicalGenericTicksCannotAttestNewBeltWork() {
        var step = EffectiveWorkflowTemplate.resolve(base,"BELTS").step(7).orElseThrow();
        var old = Map.<String,Object>of("followUpChecks",List.of(0,1,2,3));
        assertThrows(WorkflowRuleViolation.class,()->StepDataRules.merge(step,old,Map.of("followUpChecks",List.of(0))));
        var updated=StepDataRules.merge(step,old,Map.of("beltFollowUpChecks",List.of(0,4)));
        assertEquals(List.of(0,1,2,3),updated.get("followUpChecks"));
        assertEquals(java.util.Set.of(0,4),StepDataRules.ticked(updated,"beltFollowUpChecks"));
    }
}
