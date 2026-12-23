package com.custoking.ims.operationsservice.application.orderworkflow.template;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ChecklistCommentTemplateTest {
    private static final String TEMPLATE = """
            {"definitionId":"COMMENT_WORKFLOW","title":"Comment example","introMessage":"My name is {Name}.","steps":[{
              "order":1,"code":"ORDER_DETAILS","title":"Order details","description":"Record work and an optional comment.","phase":"PRODUCTION","icon":"PhoneCall",
              "customisedOnly":false,"superadminCompletes":false,"tabs":["WORK","CHECKLIST"],
              "fields":{"comment":{"kind":"WORDS","label":"Comment","max":100}},
              "checklists":{"checks":{"items":["PAPER PROCURED"],"source":"note"}},
              "blocks":[{"type":"CHECKLIST","checklist":"checks","fields":["comment"],"save":"Save comments"}],
              "gates":[{"type":"ALL_CHECKED","checklist":"checks"}]
            }]}
            """;

    @Test void aChecklistCanDeclareOneOptionalCommentFieldPerItem() {
        var step=WorkflowTemplateLoader.parse(TEMPLATE,"COMMENT_WORKFLOW.json").steps().getFirst();
        assertEquals(List.of("comment"),step.blocks().getFirst().fields());
        assertEquals("Save comments",step.blocks().getFirst().save());
    }

    @Test void aCommentMappingCannotBeShorterThanTheChecklistOrAliasTwoItems() {
        String two=TEMPLATE.replace("[\"PAPER PROCURED\"]","[\"PAPER PROCURED\",\"PAPER SENT\"]");
        var shortMapping=assertThrows(InvalidTemplateException.class,()->WorkflowTemplateLoader.parse(two,"COMMENT_WORKFLOW.json"));
        assertTrue(String.join(" ",shortMapping.problems()).contains("one comment field per checklist item"));
        var aliased=assertThrows(InvalidTemplateException.class,()->WorkflowTemplateLoader.parse(two.replace("[\"comment\"]","[\"comment\",\"comment\"]"),"COMMENT_WORKFLOW.json"));
        assertTrue(String.join(" ",aliased.problems()).contains("different comment field"));
    }
}
