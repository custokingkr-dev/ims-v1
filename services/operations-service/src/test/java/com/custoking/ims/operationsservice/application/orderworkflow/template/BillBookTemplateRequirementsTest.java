package com.custoking.ims.operationsservice.application.orderworkflow.template;

import org.junit.jupiter.api.Test;
import com.custoking.ims.operationsservice.application.orderworkflow.rules.StepDataRules;
import com.custoking.ims.operationsservice.application.orderworkflow.rules.WorkflowRuleViolation;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class BillBookTemplateRequirementsTest {
    private final WorkflowTemplates templates = new ClasspathWorkflowTemplates();
    private StepSpec bill(String code) { return templates.get("BILL_BOOK_ORDER_WORKFLOW").stepByCode(code).orElseThrow(); }

    @Test void orderDetailsUsesTheSavedSpecificationsWithoutASchoolPdfGate() {
        StepSpec step = bill("ORDER_DETAILS");
        assertTrue(step.hasBlock(BlockType.ITEM_QUANTITIES));
        assertFalse(step.hasBlock(BlockType.ORDER_PDF_LINK));
        assertFalse(step.fields().containsKey("orderPdfLink"));
        assertTrue(step.gates().stream().noneMatch(g -> g.fields() != null && g.fields().contains("orderPdfLink")));
        assertTrue(step.hasBlock(BlockType.INTRO_MESSAGE));
    }

    @Test void productionPlanningUsesTheSameSpecificationsAndKeepsItsVendorAndDateControls() {
        StepSpec step = bill("PRODUCTION_PLANNING");
        assertFalse(step.hasBlock(BlockType.ORDER_FOLDER));
        assertEquals(1, step.blocks().stream().filter(b -> b.type() == BlockType.ITEM_QUANTITIES).count());
        assertTrue(step.hasBlock(BlockType.VENDOR_SELECTION));
        assertTrue(step.fields().containsKey("targetCompletion"));
    }

    @Test void prePrintChecklistNamesAllEightRequiredBillBookChecks() {
        StepSpec step = bill("PRE_PRINT_QUALITY_CHECK");
        assertEquals(List.of("Verified the size of bill books", "Verified the number of copies of bill books",
                "Verified the color of first page and copy pages", "Verified the print color on bill books first page and copy pages",
                "Verified the numbering on bill books", "Verified the slips required in each page",
                "Verified the perforation", "Verified the design file"), step.checklists().get("billBookQcChecks").items());
        assertTrue(step.hasGate(GateType.ALL_CHECKED));
        assertTrue(step.fields().containsKey("qcNotes"));
    }

    @Test void noWorkflowRetainsTheSchoolOrderPdfRequirement() {
        for (String id : List.of("NOTEBOOK_ORDER_TRACKER", "FLIER_ORDER_WORKFLOW", "FLEX_ORDER_WORKFLOW", "BILL_BOOK_ORDER_WORKFLOW", "GENERAL_ITEM_ORDER_WORKFLOW")) {
            StepSpec step = templates.get(id).stepByCode("ORDER_DETAILS").orElseThrow();
            assertFalse(step.hasBlock(BlockType.ORDER_PDF_LINK), id);
            assertTrue(step.hasBlock(BlockType.LATEST_DESIGN), id);
            assertFalse(step.gates().stream().anyMatch(g -> g.fields() != null && g.fields().contains("orderPdfLink")), id);
        }
    }

    @Test void oldChecklistFieldCannotOverwriteNewCheckMeaningsAfterAClientRefreshesItsRowVersion() {
        StepSpec step = bill("PRE_PRINT_QUALITY_CHECK");
        Map<String, Object> saved = Map.of("qcChecks", List.of(0, 1, 2), "billBookQcChecks", List.of(0, 1, 7));
        var refused = assertThrows(WorkflowRuleViolation.class,
                () -> StepDataRules.merge(step, saved, Map.of("qcChecks", List.of(0, 1, 2))));
        assertEquals(400, refused.httpStatus());
        assertTrue(refused.getMessage().contains("Reload this browser page"));
        Map<String, Object> edited = StepDataRules.merge(step, saved, Map.of("billBookQcChecks", List.of(0, 1, 7)));
        assertEquals(List.of(0, 1, 2), edited.get("qcChecks"), "Historical evidence stays unchanged");
        assertEquals(Set.of(0, 1, 7), StepDataRules.ticked(edited, "billBookQcChecks"));
    }

    @Test void followUpUsesTheFourRequestedProductionChecksAndOptionalPerItemComments() {
        var step = bill("PRODUCTION_FOLLOW_UP");
        assertTrue(step.checklists().containsKey("billBookFollowUpChecks"));
        assertEquals(List.of("PAPER PROCURED", "PAPER SENT FOR PRINTING", "COMPLETION OF PRINTING", "BINDING COMPLETED"),
                step.checklists().get("billBookFollowUpChecks").items());
        var block = step.blocks().stream().filter(b -> b.type() == BlockType.CHECKLIST).findFirst().orElseThrow();
        assertEquals(List.of("paperProcurementComment", "printingDispatchComment", "printingCompletionComment", "bindingCompletionComment"), block.fields());
        assertFalse(step.checklists().containsKey("followUpChecks"));
        assertTrue(block.fields().stream().allMatch(key -> step.fields().get(key).kind() == FieldKind.WORDS));
    }

    @Test void finalApprovalNamesAllFourSpecificBillBookChecks() {
        var step = bill("FINAL_APPROVAL");
        assertTrue(step.checklists().containsKey("billBookFinalChecks"));
        assertEquals(List.of("Verified the order of first page and copy pages", "Verified the numbering in bill books",
                "Verified the size of bill books", "Verified the Perforation"), step.checklists().get("billBookFinalChecks").items());
        assertFalse(step.checklists().containsKey("finalChecks"));assertTrue(step.hasGate(GateType.SIGNED_OFF));
        assertTrue(step.fields().containsKey("finalValidationNotes"));
    }

    @Test void newFinalEvidenceInvalidatesOldSignOffAndCannotBeAttestedThroughOldIndexes() {
        var step = bill("FINAL_APPROVAL");
        var saved = Map.<String,Object>of("finalChecks",List.of(0),"billBookFinalChecks",List.of(),
                "signOff",StepDataRules.signOff(100,java.time.Instant.parse("2026-12-12T10:00:00Z")));
        var edited = StepDataRules.merge(step,saved,Map.of("billBookFinalChecks",List.of(0)));
        assertFalse(StepDataRules.signedOff(edited));assertEquals(List.of(0),edited.get("finalChecks"));
        assertThrows(WorkflowRuleViolation.class,()->StepDataRules.merge(step,saved,Map.of("finalChecks",List.of(0))));
    }
}
