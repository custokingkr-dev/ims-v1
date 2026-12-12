package com.custoking.ims.operationsservice.application.orderworkflow.template;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NotebookPathPolicyTest {
    private final WorkflowTemplate notebook = new ClasspathWorkflowTemplates().get(WorkflowTemplates.NOTEBOOK);

    @Test void nonCustomizedNotebooksMoveFromPlanningDirectlyToProductionFollowUp() {
        assertEquals(List.of(1, 5, 10, 11, 12), notebook.pathFor(false).stream().map(StepSpec::order).toList());
        assertEquals(12, notebook.pathFor(true).size(), "Customized notebook production keeps every stage");
    }

    @Test void nonCustomizedPlanningRequiresOnlyBinderAndTheThreeSpecificChecks() {
        var variant = EffectiveWorkflowTemplate.resolve(notebook, "NOTEBOOKS", false, false);
        var planning = variant.step(5).orElseThrow();
        assertEquals(List.of("BINDERS"), planning.blocks().stream().filter(b -> b.type() == BlockType.VENDOR_SELECTION).findFirst().orElseThrow().categories());
        assertEquals(List.of("BINDERS"), planning.gates().stream().filter(g -> g.type() == GateType.VENDORS_SELECTED).findFirst().orElseThrow().categories());
        assertEquals(List.of("NOTEBOOK ORDER SHARED WITH BINDER", "CHECKED AVAILABILITY OF NOTEBOOKS", "CHECKED AVAILABILITY OF PAPER"),
                planning.checklists().get("nonCustomPlanningChecks").items());
        assertFalse(planning.checklists().containsKey("planningChecks"), "Old indexes cannot attest replacement requirements");
        var followUp = variant.step(10).orElseThrow();
        assertEquals(List.of("FOLDING OF TITLE", "RULED PAPER RECEIVED", "PAPER COUNTING", "PAPER FILLING", "PINNING", "CUTTING", "PACKING"),
                followUp.checklists().get("nonCustomProductionChecks").items());
        assertFalse(followUp.checklists().containsKey("productionChecks"));
    }

    @Test void customizedAndHistoricalClosedPathsRetainTheirOriginalContent() {
        var customized = EffectiveWorkflowTemplate.resolve(notebook, "NOTEBOOKS", true, false);
        assertEquals(12, customized.pathFor(true).size());
        assertTrue(customized.step(5).orElseThrow().checklists().containsKey("planningChecks"));
        var historical = EffectiveWorkflowTemplate.resolve(notebook, "NOTEBOOKS", false, true);
        assertEquals(List.of(1, 5, 6, 7, 8, 9, 10, 11, 12), historical.pathFor(false).stream().map(StepSpec::order).toList());
        assertTrue(historical.step(5).orElseThrow().checklists().containsKey("planningChecks"));
        assertEquals(8, historical.step(10).orElseThrow().checklists().get("productionChecks").size());
        assertEquals(5, notebook.pathFor(false).size(), "Resolving a legacy order must not mutate the shared base");
    }
}
