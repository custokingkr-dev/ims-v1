package com.custoking.ims.operationsservice.api;
import com.custoking.ims.operationsservice.application.WorkflowMigrationService;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class WorkflowMigrationControllerTest {
    final WorkflowMigrationService service=mock(WorkflowMigrationService.class);
    final WorkflowMigrationController api=new WorkflowMigrationController(service,"token");
    @Test void previewApplyAndReceiptAreServerOwnedIds(){
        UUID revision=UUID.randomUUID(),preview=UUID.randomUUID();api.preview("token",new WorkflowMigrationController.PreviewRequest(revision,List.of("ORDER-1")));verify(service).preview(revision,List.of("ORDER-1"));
        api.apply("token",preview);verify(service).apply(preview);api.receipt("token",preview);verify(service).receipt(preview);api.candidates("token",revision,25);verify(service).candidates(revision,25);
    }
    @Test void aWrongTokenAndMissingTargetNeverReachTheOwner(){
        assertEquals(401,assertThrows(ResponseStatusException.class,()->api.apply("wrong",UUID.randomUUID())).getStatusCode().value());
        assertEquals(400,assertThrows(ResponseStatusException.class,()->api.preview("token",new WorkflowMigrationController.PreviewRequest(null,List.of("ORDER-1")))).getStatusCode().value());verifyNoInteractions(service);
    }
    @Test void anUnappliedPreviewHasAnExplicitPendingReceiptState(){
        UUID preview=UUID.randomUUID();var state=api.receipt("token",preview);assertEquals(preview,state.previewId());assertEquals("PENDING",state.status());assertNull(state.receipt());
    }
}
