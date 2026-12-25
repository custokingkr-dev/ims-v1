package com.custoking.ims.operationsservice.application;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import com.custoking.ims.operationsservice.infrastructure.CatalogOrderGateway;
import com.custoking.ims.operationsservice.persistence.WorkflowConfigurationRepository;
import com.custoking.ims.operationsservice.security.TenantContext;
import org.junit.jupiter.api.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class WorkflowPaletteTest {
    final WorkflowConfigurationService service=new WorkflowConfigurationService(mock(WorkflowConfigurationRepository.class),mock(CatalogOrderGateway.class),mock(TransactionTemplate.class));
    @AfterEach void clear(){TenantContext.clear();}
    static final List<Scope> ELIGIBLE=List.of(new Scope("NOTEBOOK_ORDER_TRACKER","NOTEBOOKS",true),new Scope("NOTEBOOK_ORDER_TRACKER","NOTEBOOKS",false),
            new Scope("FLIER_ORDER_WORKFLOW","FLIERS",null),new Scope("FLEX_ORDER_WORKFLOW","FLEX",null),new Scope("BILL_BOOK_ORDER_WORKFLOW","BILLBOOKS",null),
            new Scope("BILL_BOOK_ORDER_WORKFLOW","BILL_BOOKS",null),new Scope("GENERAL_ITEM_ORDER_WORKFLOW","STANDEES",null),new Scope("GENERAL_ITEM_ORDER_WORKFLOW","CERTIFICATES",null));
    static final List<Scope> INELIGIBLE=List.of(new Scope("GENERAL_ITEM_ORDER_WORKFLOW","TIES",null),new Scope("GENERAL_ITEM_ORDER_WORKFLOW","BELTS",null),
            new Scope("GENERAL_ITEM_ORDER_WORKFLOW","FLUTE_BOARDS",null),new Scope("GENERAL_ITEM_ORDER_WORKFLOW","REPORT_CARDS",null),new Scope("GENERAL_ITEM_ORDER_WORKFLOW","BROCHURES",null),
            new Scope("GENERAL_ITEM_ORDER_WORKFLOW","NEW_ITEM",null),new Scope("FLIER_ORDER_WORKFLOW","OTHER_FLIERS",null),new Scope("NOTEBOOK_ORDER_TRACKER","DIARIES",false));
    @Test void paletteExposesTheActualProtectedDomainStagesAndLimits(){
        TenantContext.set(new TenantContext(1L,"osa@x","OPERATOR_SUPERADMIN",null,null,Set.of("workflow:setup")));
        var plain=service.palette(new Scope("NOTEBOOK_ORDER_TRACKER","NOTEBOOKS",false),Protection.FULL);assertEquals(6,plain.stages().size());assertEquals(30,plain.maxStages());assertEquals(50,plain.maxFields());assertEquals(100,plain.maxChecklistItems());assertTrue(plain.requiredStageKeys().contains("sys:VALIDATION_COUNT"));assertFalse(plain.stages().stream().anyMatch(s->s.spec().code().equals("DESIGNING_ACTIVITY")));
        var minimum=service.palette(new Scope("GENERAL_ITEM_ORDER_WORKFLOW","NEW_ITEM",null),Protection.MINIMUM);assertEquals(List.of("sys:ORDER_DETAILS","sys:DELIVERY_INVOICING"),minimum.requiredStageKeys());assertEquals(List.of("ASSIGNED_OPERATOR","OPERATOR_SUPERADMIN","SUPERADMIN"),minimum.approvalRoles());
    }
    @Test void paletteOffersQuotationOnlyInEligibleScopes(){
        TenantContext.set(new TenantContext(1L,"osa@x","OPERATOR_SUPERADMIN",null,null,Set.of("workflow:setup")));
        for(var scope:ELIGIBLE){
            var palette=service.palette(scope,Protection.FULL);
            var offered=palette.stages().stream().filter(s->s.key().equals("sys:QUOTATION_BILLING")).toList();
            assertEquals(1,offered.size(),scope.toString());var quotation=offered.getFirst();
            assertEquals("QUOTATION_BILLING",quotation.spec().code());assertFalse(palette.requiredStageKeys().contains(quotation.key()),"optional: an operator may leave it out");
            // "Restore system stage" inserts before the first stage with a greater palette order, so it lands right after its anchor.
            var anchor=palette.stages().stream().filter(s->s.spec().code().equals(Boolean.FALSE.equals(scope.customised())?"ORDER_DETAILS":"DESIGNING_ACTIVITY")).findFirst().orElseThrow();
            assertEquals(palette.stages().indexOf(anchor)+1,palette.stages().indexOf(quotation),scope.toString());
            assertEquals(anchor.spec().order(),quotation.spec().order(),scope.toString());
            assertTrue(palette.stages().get(palette.stages().indexOf(quotation)+1).spec().order()>quotation.spec().order(),scope.toString());
        }
        for(var scope:INELIGIBLE)
            assertFalse(service.palette(scope,Protection.FULL).stages().stream().anyMatch(s->s.key().equals("sys:QUOTATION_BILLING")||s.spec().code().equals("QUOTATION_BILLING")),scope.toString());
        assertFalse(service.palette(new Scope("GENERAL_ITEM_ORDER_WORKFLOW","NEW_ITEM",null),Protection.MINIMUM).stages().stream().anyMatch(s->s.spec().code().equals("QUOTATION_BILLING")));
    }
    @Test void rootCannotUseOperatorSetupAuthority(){
        TenantContext.set(new TenantContext(1L,"root@x","SUPERADMIN",null,null,Set.of("workflow:setup")));assertEquals(403,assertThrows(com.custoking.ims.operationsservice.application.orderworkflow.rules.WorkflowRuleViolation.class,()->service.palette(new Scope("GENERAL_ITEM_ORDER_WORKFLOW","BELTS",null),Protection.FULL)).httpStatus());
    }
}
