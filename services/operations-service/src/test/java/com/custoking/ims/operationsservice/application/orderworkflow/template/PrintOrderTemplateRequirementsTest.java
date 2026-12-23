package com.custoking.ims.operationsservice.application.orderworkflow.template;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PrintOrderTemplateRequirementsTest {
    private final WorkflowTemplates templates = new ClasspathWorkflowTemplates();

    @Test void flierIntakeAddsSavedDetailsWithoutTheNowRemovedPdfPolicy() {
        StepSpec intake = templates.get(WorkflowTemplates.FLIER).step(1).orElseThrow();
        assertTrue(intake.hasBlock(BlockType.ITEM_QUANTITIES));
        assertFalse(intake.hasBlock(BlockType.ORDER_PDF_LINK));
        assertFalse(intake.fields().containsKey("orderPdfLink"));
        assertTrue(intake.gates().stream().noneMatch(g -> g.fields() != null && g.fields().contains("orderPdfLink")));
    }

    @Test void flexIntakeAndPlanningUseSavedDetailsWithoutThePdfOrRetiredFolder() {
        WorkflowTemplate flex = templates.get(WorkflowTemplates.FLEX);
        StepSpec intake = flex.step(1).orElseThrow();
        assertTrue(intake.hasBlock(BlockType.ITEM_QUANTITIES));
        assertFalse(intake.hasBlock(BlockType.ORDER_PDF_LINK));
        assertFalse(intake.fields().containsKey("orderPdfLink"));
        assertTrue(intake.hasBlock(BlockType.INTRO_MESSAGE));
        assertTrue(intake.gates().stream().noneMatch(g -> g.fields() != null && g.fields().contains("orderPdfLink")));
        StepSpec planning = flex.step(5).orElseThrow();
        assertFalse(planning.hasBlock(BlockType.ORDER_FOLDER));
        assertEquals(1, planning.blocks().stream().filter(b -> b.type() == BlockType.ITEM_QUANTITIES).count());
        assertTrue(planning.hasBlock(BlockType.VENDOR_SELECTION));
        assertTrue(planning.fields().containsKey("targetCompletion"));
    }
}
