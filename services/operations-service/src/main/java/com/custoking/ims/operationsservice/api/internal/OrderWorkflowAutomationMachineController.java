package com.custoking.ims.operationsservice.api.internal;

import com.custoking.ims.operationsservice.application.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.util.UUID;

/** Cloud Run IAM and signed Catalogue writes and Platform policy reads use separate exact caller registries. */
@RestController
@RequestMapping("/api/v1/internal/order-workflows")
public class OrderWorkflowAutomationMachineController {
    private final WorkflowDesignWrites designs;private final OrderAutomationPolicy policy;private final WorkflowAutomationDeadlines deadlines;
    public OrderWorkflowAutomationMachineController(WorkflowDesignWrites designs,OrderAutomationPolicy policy,WorkflowAutomationDeadlines deadlines){this.designs=designs;this.policy=policy;this.deadlines=deadlines;}
    public record ReserveRequest(Long userId,String role,UUID workflowRevision,UUID lineKey) { public ReserveRequest(Long userId,String role,UUID workflowRevision){this(userId,role,workflowRevision,null);} }
    public record FinishRequest(String state,Long generation,UUID lineKey) { public FinishRequest(String state,Long generation){this(state,generation,null);} }
    public record PolicyRequest(Instant occurredAt,String eventType,Long schoolId) { }
    public record RefreshRequest(Long sourceVersion,Instant changedAt) { }
    @PutMapping("/{orderId}/design-writes/{requestId}")
    public OrderWorkflowService.DesignFileAccess reserve(@PathVariable String orderId,@PathVariable UUID requestId,@RequestBody ReserveRequest request){
        if(request==null||request.userId()==null)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"userId is required");
        return request.lineKey()==null?designs.reserve(orderId,requestId,request.userId(),request.role(),request.workflowRevision()):designs.reserve(orderId,requestId,request.userId(),request.role(),request.workflowRevision(),request.lineKey());
    }
    @PostMapping("/{orderId}/design-writes/{requestId}/finish")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void finish(@PathVariable String orderId,@PathVariable UUID requestId,@RequestBody FinishRequest request){
        if(request==null||request.state()==null||request.generation()==null)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"state and generation are required");
        if(request.lineKey()==null)designs.finish(orderId,requestId,request.state(),request.generation());else designs.finish(orderId,requestId,request.state(),request.generation(),request.lineKey());
    }
    @PostMapping("/{orderId}/automation-policy")
    public OrderAutomationPolicy.Policy policy(@PathVariable String orderId,@RequestBody PolicyRequest request){
        if(request==null||request.schoolId()==null)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"schoolId is required");
        return policy.resolve(orderId,request.occurredAt(),request.eventType(),request.schoolId());
    }
    @PostMapping("/{orderId}/automation-refresh")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void refresh(@PathVariable String orderId,@RequestBody(required=false) RefreshRequest request){
        if(request==null){deadlines.refresh(orderId);return;}
        if(request.sourceVersion()==null||request.changedAt()==null)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"sourceVersion and changedAt are required together");
        deadlines.refresh(orderId,request.sourceVersion(),request.changedAt());
    }
}
