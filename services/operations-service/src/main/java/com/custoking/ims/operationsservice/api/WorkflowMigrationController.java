package com.custoking.ims.operationsservice.api;

import com.custoking.ims.operationsservice.application.WorkflowMigrationService;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowMigrationModel.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import static com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.bad;

@RestController
@RequestMapping("/api/v1/workflows")
public class WorkflowMigrationController {
    private final WorkflowMigrationService service;private final String token;
    public WorkflowMigrationController(WorkflowMigrationService service,@Value("${workflow.read-token:}")String token){this.service=service;this.token=token==null?"":token.trim();}
    public record PreviewRequest(UUID targetRevisionId,List<String> orderIds) { }
    @GetMapping("/configurations/migrations/candidates") public Candidates candidates(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,@RequestParam UUID targetRevisionId,@RequestParam(defaultValue="0")int offset){requireToken(token, "workflow:read");return service.candidates(targetRevisionId,offset);}
    @PostMapping("/configurations/migrations/previews") public Preview preview(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,@RequestBody PreviewRequest body){
        requireToken(token, "workflow:write");if(body==null||body.targetRevisionId()==null)throw bad("Choose a published target workflow");return service.preview(body.targetRevisionId(),body.orderIds());
    }
    @PostMapping("/configurations/migrations/previews/{id}/apply") public Receipt apply(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,@PathVariable UUID id){requireToken(token, "workflow:write");return service.apply(id);}
    @GetMapping("/configurations/migrations/previews/{id}/receipt") public ReceiptState receipt(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,@PathVariable UUID id){requireToken(token, "workflow:read");var receipt=service.receipt(id);return new ReceiptState(id,receipt==null?"PENDING":"APPLIED",receipt);}
    @GetMapping("/item-orders/{orderId}/revision-history") public List<History> history(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,@PathVariable String orderId){requireToken(token, "workflow:read");return service.history(orderId);}
    private void requireToken(String supplied,String requiredScope){if(requiredScope==null||requiredScope.isBlank())throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Missing internal route scope");if(token.isEmpty()||supplied==null||!MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),supplied.getBytes(StandardCharsets.UTF_8)))throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Invalid workflow service token");}
}
