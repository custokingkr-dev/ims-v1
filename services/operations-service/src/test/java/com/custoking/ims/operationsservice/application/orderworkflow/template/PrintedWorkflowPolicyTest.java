package com.custoking.ims.operationsservice.application.orderworkflow.template;

import com.custoking.ims.operationsservice.application.orderworkflow.rules.StepDataRules;
import com.custoking.ims.operationsservice.application.orderworkflow.rules.WorkflowRuleViolation;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class PrintedWorkflowPolicyTest {
    private final WorkflowTemplates templates = new ClasspathWorkflowTemplates();
    private StepSpec step(String definition,String category,int order) {
        return templates.find(definition,category).orElseThrow().step(order).orElseThrow();
    }

    @Test void flexChecksHaveSeparateMeaningsAndKeepTheExistingLinkGate() {
        var cdr=step(WorkflowTemplates.FLEX,"FLEX",3);
        assertEquals(List.of("Design is in same dimensions as order details","Fonts clearly visible","Artwork is in coreldraw file"),
                cdr.checklists().get("flexCdrChecks").items());
        assertTrue(cdr.hasGate(GateType.FIELDS_PRESENT));
        assertFalse(cdr.checklists().containsKey("cdrChecks"));
        var qc=step(WorkflowTemplates.FLEX,"FLEX",6);
        assertEquals(List.of("Checked the size of the flex","Verified the quantity of the flex","Verified the design file","CHECKED THE REQUIREMENTS OF RIBITS"),
                qc.checklists().get("flexQcChecks").items());
        var follow=step(WorkflowTemplates.FLEX,"FLEX",7);
        assertEquals("Checked the required ribits",follow.checklists().get("flexFollowUpChecks").items().get(2));
        for(var spec:List.of(cdr,qc,follow)) {
            String key=spec.checklists().keySet().iterator().next();
            assertTrue(spec.blocks().stream().anyMatch(b->key.equals(b.checklist())));
            assertTrue(spec.gates().stream().anyMatch(g->g.type()==GateType.ALL_CHECKED&&key.equals(g.checklist())));
        }
    }

    @Test void onlyTheTwoRequestedGeneralCategoriesReplaceTheirFinishingMeaning() {
        var base=templates.get(WorkflowTemplates.GENERAL_ITEM).step(7).orElseThrow();
        var flute=step(WorkflowTemplates.GENERAL_ITEM,"FLUTE_BOARDS",7);
        var standee=step(WorkflowTemplates.GENERAL_ITEM,"STANDEES",7);
        assertEquals("Cutting completed",flute.checklists().get("fluteBoardFollowUpChecks").items().get(2));
        assertEquals("Pasting completed",standee.checklists().get("standeeFollowUpChecks").items().get(2));
        for(String category:List.of("CERTIFICATES","REPORT_CARDS","BROCHURES","TIES","OTHER")) {
            assertEquals(base,step(WorkflowTemplates.GENERAL_ITEM,category,7),category);
        }
        assertEquals(5,step(WorkflowTemplates.GENERAL_ITEM,"BELTS",7).checklists().get("beltFollowUpChecks").size());
    }

    @Test void everyManagedIntakeUsesSavedDetailsAndNotebookAlsoRetiresPdf() {
        for(String category:List.of("FLIERS","FLEX","BILLBOOKS","CERTIFICATES","FLUTE_BOARDS","REPORT_CARDS","BROCHURES","BELTS","STANDEES","TIES")) {
            String def=switch(category) {
                case "FLIERS"->WorkflowTemplates.FLIER;case "FLEX"->WorkflowTemplates.FLEX;
                case "BILLBOOKS"->WorkflowTemplates.BILL_BOOK;default->WorkflowTemplates.GENERAL_ITEM;
            };
            var intake=step(def,category,1);
            assertAll(category,
                    ()->assertTrue(intake.hasBlock(BlockType.ITEM_QUANTITIES)),
                    ()->assertFalse(intake.hasBlock(BlockType.ORDER_PDF_LINK)),
                    ()->assertFalse(intake.fields().containsKey("orderPdfLink")),
                    ()->assertTrue(intake.gates().stream().noneMatch(g->g.fields()!=null&&g.fields().contains("orderPdfLink"))),
                    ()->assertFalse(step(def,category,5).hasBlock(BlockType.ORDER_FOLDER)));
        }
        var notebook=step(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",1);
        assertFalse(notebook.hasBlock(BlockType.ORDER_PDF_LINK));assertFalse(notebook.fields().containsKey("orderPdfLink"));
    }

    @Test void oldIndexesCannotBeWrittenAsTheReplacementChecks() {
        for(var variant:List.of(
                new String[]{WorkflowTemplates.FLEX,"FLEX","3","cdrChecks","flexCdrChecks"},
                new String[]{WorkflowTemplates.FLEX,"FLEX","6","qcChecks","flexQcChecks"},
                new String[]{WorkflowTemplates.FLEX,"FLEX","7","followUpChecks","flexFollowUpChecks"},
                new String[]{WorkflowTemplates.GENERAL_ITEM,"FLUTE_BOARDS","7","followUpChecks","fluteBoardFollowUpChecks"},
                new String[]{WorkflowTemplates.GENERAL_ITEM,"STANDEES","7","followUpChecks","standeeFollowUpChecks"})) {
            var spec=step(variant[0],variant[1],Integer.parseInt(variant[2]));
            var old=Map.<String,Object>of(variant[3],List.of(0,1,2));
            assertThrows(WorkflowRuleViolation.class,()->StepDataRules.merge(spec,old,Map.of(variant[3],List.of(0))));
            var saved=StepDataRules.merge(spec,old,Map.of(variant[4],List.of(0)));
            assertEquals(List.of(0,1,2),saved.get(variant[3]));
        }
    }

    @Test void schoolPdfIsRetiredForEveryWorkflowAndLatestUploadIsShownInIntake() {
        for (String definition : WorkflowTemplates.DEFINITION_IDS) {
            for (boolean customised : List.of(true, false)) {
                var template = templates.find(definition, definition.equals(WorkflowTemplates.NOTEBOOK) ? "NOTEBOOKS" : null,
                        customised, false).orElseThrow();
                var intake = template.step(1).orElseThrow();
                assertFalse(intake.fields().containsKey("orderPdfLink"), definition);
                assertTrue(intake.blocks().stream().anyMatch(b -> b.type().name().equals("LATEST_DESIGN")), definition);
                for (var step : template.steps()) {
                    assertFalse(step.hasBlock(BlockType.ORDER_PDF_LINK), definition);
                    assertFalse(step.hasBlock(BlockType.ORDER_FOLDER), definition);
                    assertTrue(step.gates().stream().noneMatch(g -> g.fields() != null && g.fields().contains("orderPdfLink")), definition);
                }
            }
        }
    }

    @Test void retiredPdfDataIsPreservedAsHistoryButCannotBeChanged() {
        var intake = step(WorkflowTemplates.NOTEBOOK, "NOTEBOOKS", 1);
        var saved = Map.<String,Object>of("orderPdfLink", "https://example.invalid/historical.pdf");
        var next = StepDataRules.merge(intake, saved, Map.of("introChecks", List.of(0)));
        assertEquals(saved.get("orderPdfLink"), next.get("orderPdfLink"));
        assertThrows(WorkflowRuleViolation.class, () -> StepDataRules.merge(intake, saved,
                Map.of("orderPdfLink", "https://example.invalid/replacement.pdf")));
    }
}
