package com.custoking.ims.operationsservice.api;

import com.custoking.ims.operationsservice.application.WorkflowConfigurationService;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import com.custoking.ims.operationsservice.application.orderworkflow.rules.WorkflowRuleViolation;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import static com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.bad;

@RestController
@RequestMapping("/api/v1/workflows/configurations")
public class WorkflowConfigurationController {
    private final WorkflowConfigurationService service;private final String token;
    public WorkflowConfigurationController(WorkflowConfigurationService service,@Value("${workflow.read-token:}")String token){this.service=service;this.token=token==null?"":token.trim();}
    public record CreateRequest(Scope scope,String name,UUID copyRevisionId,Boolean minimum) { }
    public record SaveRequest(Long expectedDraftVersion,Document document) { }
    public record PublishRequest(Long expectedDraftVersion,UUID expectedAssignmentRevisionId) { }
    @GetMapping public List<DraftView> list(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,
            @RequestParam String definitionId,@RequestParam String categoryCode,@RequestParam(required=false)Boolean customised){
        check(token);return service.list(new Scope(definitionId,categoryCode,customised));
    }
    @PostMapping public DraftView create(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,@RequestBody CreateRequest body){
        check(token);if(body==null||body.scope()==null)throw bad("Workflow scope is required");return service.create(body.scope(),body.name(),body.copyRevisionId(),Boolean.TRUE.equals(body.minimum()));
    }
    @GetMapping("/{id}") public DraftView get(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,@PathVariable UUID id){check(token);return service.get(id);}
    @PutMapping("/{id}") public DraftView save(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,@PathVariable UUID id,@RequestBody SaveRequest body){check(token);if(body==null)throw bad("Draft is required");return service.save(id,version(body.expectedDraftVersion()),body.document());}
    @PostMapping("/{id}/preview") public Compiled preview(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,@PathVariable UUID id,@RequestBody(required=false)Document body){check(token);return service.preview(id,body);}
    @PostMapping("/{id}/publish") public RevisionView publish(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,@PathVariable UUID id,@RequestBody PublishRequest body){check(token);if(body==null)throw bad("Publication version is required");return service.publish(id,version(body.expectedDraftVersion()),body.expectedAssignmentRevisionId());}
    @GetMapping("/{id}/versions") public List<RevisionView> versions(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,@PathVariable UUID id){check(token);return service.versions(id);}
    @GetMapping("/revisions/{id}") public RevisionView revision(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,@PathVariable UUID id){check(token);return service.revision(id);}
    @ExceptionHandler(WorkflowRuleViolation.class) public ResponseEntity<Map<String,Object>> rule(WorkflowRuleViolation e){return ResponseEntity.status(e.httpStatus()).body(Map.of("code",e.code(),"message",e.getMessage()));}
    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class) public ResponseEntity<Map<String,String>> unreadable(){return ResponseEntity.badRequest().body(Map.of("message","The workflow document is not valid JSON of the expected shape"));}
    private static long version(Long value){if(value==null||value<0)throw bad("expectedDraftVersion is required");return value;}
    private void check(String supplied){if(token.isEmpty()||supplied==null||!MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),supplied.getBytes(StandardCharsets.UTF_8)))throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Invalid workflow service token");}
}
