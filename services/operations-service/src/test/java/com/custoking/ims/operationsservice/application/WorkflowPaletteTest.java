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
    @Test void paletteExposesTheActualProtectedDomainStagesAndLimits(){
        TenantContext.set(new TenantContext(1L,"osa@x","OPERATOR_SUPERADMIN",null,null,Set.of("workflow:setup")));
        var plain=service.palette(new Scope("NOTEBOOK_ORDER_TRACKER","NOTEBOOKS",false),Protection.FULL);assertEquals(5,plain.stages().size());assertEquals(30,plain.maxStages());assertEquals(50,plain.maxFields());assertEquals(100,plain.maxChecklistItems());assertTrue(plain.requiredStageKeys().contains("sys:VALIDATION_COUNT"));assertFalse(plain.stages().stream().anyMatch(s->s.spec().code().equals("DESIGNING_ACTIVITY")));
        var minimum=service.palette(new Scope("GENERAL_ITEM_ORDER_WORKFLOW","NEW_ITEM",null),Protection.MINIMUM);assertEquals(List.of("sys:ORDER_DETAILS","sys:DELIVERY_INVOICING"),minimum.requiredStageKeys());assertEquals(List.of("ASSIGNED_OPERATOR","OPERATOR_SUPERADMIN","SUPERADMIN"),minimum.approvalRoles());
    }
    @Test void rootCannotUseOperatorSetupAuthority(){
        TenantContext.set(new TenantContext(1L,"root@x","SUPERADMIN",null,null,Set.of("workflow:setup")));assertEquals(403,assertThrows(com.custoking.ims.operationsservice.application.orderworkflow.rules.WorkflowRuleViolation.class,()->service.palette(new Scope("GENERAL_ITEM_ORDER_WORKFLOW","BELTS",null),Protection.FULL)).httpStatus());
    }
}
