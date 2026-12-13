package com.custoking.ims.operationsservice.application.orderworkflow;

import com.custoking.ims.operationsservice.application.orderworkflow.timing.WorkflowTimingScope;
import com.custoking.ims.operationsservice.application.orderworkflow.template.WorkflowTemplates;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class WorkflowTimingScopeTest {
    @Test void scopesDistinguishCategoriesAndBothNotebookVariants() {
        var belt=WorkflowTimingScope.of(WorkflowTemplates.GENERAL_ITEM,"BELTS",null);
        var tie=WorkflowTimingScope.of(WorkflowTemplates.GENERAL_ITEM,"TIES",null);
        var custom=WorkflowTimingScope.of(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",true);
        var plain=WorkflowTimingScope.of(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",false);
        assertTrue(belt.scoped());assertNotEquals(belt,tie);assertNotEquals(custom,plain);
        assertEquals("STANDARD",belt.variant());assertEquals("CUSTOMISED",custom.variant());assertEquals("NON_CUSTOMISED",plain.variant());
    }
    @Test void onlyDefinitionOnlyRequestsAreLegacyAndOrderFactsDeriveTheCorrectVariant() {
        assertFalse(WorkflowTimingScope.of(WorkflowTemplates.NOTEBOOK,null,null).scoped());
        assertEquals(WorkflowTimingScope.of(WorkflowTemplates.GENERAL_ITEM,"BELTS",null),WorkflowTimingScope.forOrder(WorkflowTemplates.GENERAL_ITEM,"BELTS",true));
        assertEquals(WorkflowTimingScope.of(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",false),WorkflowTimingScope.forOrder(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",false));
    }
    @Test void ambiguousOrMalformedScopesNeverFallBackToEditingSharedDefaults() {
        assertThrows(ResponseStatusException.class,()->WorkflowTimingScope.of(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",null));
        assertThrows(ResponseStatusException.class,()->WorkflowTimingScope.of(WorkflowTemplates.GENERAL_ITEM,"BELTS",false));
        assertThrows(ResponseStatusException.class,()->WorkflowTimingScope.of(WorkflowTemplates.NOTEBOOK,null,true));
        assertThrows(ResponseStatusException.class,()->WorkflowTimingScope.of(WorkflowTemplates.GENERAL_ITEM," ",null));
        assertThrows(ResponseStatusException.class,()->WorkflowTimingScope.of(WorkflowTemplates.GENERAL_ITEM,"BELTS;DELETE",null));
    }
}
