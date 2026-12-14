package com.custoking.ims.operationsservice.api;
import com.custoking.ims.operationsservice.application.WorkflowConfigurationService;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;
class WorkflowConfigurationControllerTest {
    final WorkflowConfigurationService service=mock(WorkflowConfigurationService.class);
    final WorkflowConfigurationController api=new WorkflowConfigurationController(service,"secret");
    @Test void tokenAndScopeAreCheckedBeforeAnyServiceRead(){
        assertEquals(401,assertThrows(ResponseStatusException.class,()->api.list("wrong","GENERAL_ITEM_ORDER_WORKFLOW","NEW_CATEGORY",null)).getStatusCode().value());
        assertEquals(400,assertThrows(ResponseStatusException.class,()->api.list("secret","NOTEBOOK_ORDER_TRACKER","NOTEBOOKS",null)).getStatusCode().value());verifyNoInteractions(service);
    }
    @Test void missingExpectedVersionCannotPublish(){
        assertEquals(400,assertThrows(ResponseStatusException.class,()->api.publish("secret",UUID.randomUUID(),new WorkflowConfigurationController.PublishRequest(null,null))).getStatusCode().value());verifyNoInteractions(service);
    }
    @Test void publicationForwardsExplicitAssignmentAndDraftVersion(){
        var id=UUID.randomUUID();var assignment=UUID.randomUUID();api.publish("secret",id,new WorkflowConfigurationController.PublishRequest(3L,assignment));verify(service).publish(id,3,assignment);
    }
}
