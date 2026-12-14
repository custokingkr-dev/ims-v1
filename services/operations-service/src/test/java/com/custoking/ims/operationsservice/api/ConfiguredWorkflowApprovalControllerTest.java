package com.custoking.ims.operationsservice.api;
import com.custoking.ims.operationsservice.application.OrderWorkflowService;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;
class ConfiguredWorkflowApprovalControllerTest {
    final OrderWorkflowService service=mock(OrderWorkflowService.class);final OrderWorkflowController api=new OrderWorkflowController(service,"token");
    @Test void configuredApprovalForwardsVersionAndComment(){
        api.approveStage("token","CK-1",2,new OrderWorkflowController.StageApprovalRequest("Reviewed",7L));verify(service).approveStage("CK-1",2,7,"Reviewed");
        api.requestStageChanges("token","CK-1",2,new OrderWorkflowController.StepReopenRequest("Recheck",8L));verify(service).requestStageChanges("CK-1",2,8,"Recheck");
    }
    @Test void tokenAndVersionAreRequiredBeforeTheOwnerIsCalled(){
        assertEquals(401,assertThrows(ResponseStatusException.class,()->api.approveStage("wrong","CK-1",2,new OrderWorkflowController.StageApprovalRequest(null,7L))).getStatusCode().value());
        assertEquals(400,assertThrows(ResponseStatusException.class,()->api.approveStage("token","CK-1",2,new OrderWorkflowController.StageApprovalRequest(null,null))).getStatusCode().value());verifyNoInteractions(service);
    }
}
