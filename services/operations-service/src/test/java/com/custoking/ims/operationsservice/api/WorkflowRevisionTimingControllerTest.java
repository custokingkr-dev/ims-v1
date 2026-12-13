package com.custoking.ims.operationsservice.api;
import com.custoking.ims.operationsservice.application.WorkflowConfigurationService;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.util.UUID;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;
class WorkflowRevisionTimingControllerTest {
    final WorkflowConfigurationService service=mock(WorkflowConfigurationService.class);final WorkflowConfigurationController api=new WorkflowConfigurationController(service,"token");
    final Scope scope=new Scope("GENERAL_ITEM_ORDER_WORKFLOW","TEST_CATEGORY",null);final UUID revision=UUID.randomUUID();
    @Test void stableStageAndProfileVersionAreForwardedForEachMutation(){
        var body=new WorkflowConfigurationController.TimingChange(scope,"sys:ORDER_DETAILS",2L,7,"HOURS");api.setTimingDefault("token",revision,7L,body);verify(service).setTimingDefault(scope,revision,"sys:ORDER_DETAILS",2,Sla.hours(7),7L);
        api.setTimingSchool("token",revision,7,body);verify(service).setTimingSchool(scope,revision,7,"sys:ORDER_DETAILS",2,Sla.hours(7));
        api.clearTimingSchool("token",revision,7,new WorkflowConfigurationController.TimingReset(scope,"sys:ORDER_DETAILS",2L));verify(service).clearTimingSchool(scope,revision,7,"sys:ORDER_DETAILS",2);
    }
    @Test void aMissingVersionAndWrongTokenCannotReachTheTimingOwner(){
        assertEquals(400,assertThrows(ResponseStatusException.class,()->api.setTimingDefault("token",revision,null,new WorkflowConfigurationController.TimingChange(scope,"sys:ORDER_DETAILS",null,7,"HOURS"))).getStatusCode().value());
        assertEquals(401,assertThrows(ResponseStatusException.class,()->api.timingRevisions("wrong",scope.definitionId(),scope.categoryCode(),null)).getStatusCode().value());verifyNoInteractions(service);
    }
}
