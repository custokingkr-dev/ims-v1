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
    public record CreateRequest(Scope scope,String name,UUID copyRevisionId,Boolean minimum,UUID operationId) { }
    public record SaveRequest(Long expectedDraftVersion,Document document) { }
    public record PublishRequest(Long expectedDraftVersion,UUID expectedAssignmentRevisionId) { }
    @GetMapping("/palette") public Palette palette(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,@RequestParam String definitionId,@RequestParam String categoryCode,@RequestParam(required=false)Boolean customised,@RequestParam(defaultValue="FULL")Protection protection){
        requireToken(token, "workflow:read");return service.palette(new Scope(definitionId,categoryCode,customised),protection);
    }
    public record TimingChange(Scope scope,String stageKey,Long expectedProfileVersion,Integer value,String unit) { }
    public record TimingReset(Scope scope,String stageKey,Long expectedProfileVersion) { }
    @GetMapping("/timing-revisions") public List<TimingRevision> timingRevisions(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,
            @RequestParam String definitionId,@RequestParam String categoryCode,@RequestParam(required=false)Boolean customised){
        requireToken(token, "workflow:read");return service.timingRevisions(new Scope(definitionId,categoryCode,customised));
    }
    @GetMapping("/timing-profiles/{revisionId}") public TimingProfile timingProfile(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,
            @PathVariable UUID revisionId,@RequestParam String definitionId,@RequestParam String categoryCode,@RequestParam(required=false)Boolean customised,@RequestParam(required=false)Long schoolId){
        requireToken(token, "workflow:read");return service.timingProfile(new Scope(definitionId,categoryCode,customised),revisionId,schoolId);
    }
    @PutMapping("/timing-profiles/{revisionId}/defaults") public TimingProfile setTimingDefault(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,
            @PathVariable UUID revisionId,@RequestParam(required=false)Long schoolId,@RequestBody TimingChange body){
        requireToken(token, "workflow:write");timingBody(body);return service.setTimingDefault(body.scope(),revisionId,timingKey(body.stageKey()),profileVersion(body.expectedProfileVersion()),sla(body),schoolId);
    }
    @PutMapping("/timing-profiles/{revisionId}/schools/{schoolId}") public TimingProfile setTimingSchool(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,
            @PathVariable UUID revisionId,@PathVariable long schoolId,@RequestBody TimingChange body){
        requireToken(token, "workflow:write");timingBody(body);return service.setTimingSchool(body.scope(),revisionId,schoolId,timingKey(body.stageKey()),profileVersion(body.expectedProfileVersion()),sla(body));
    }
    @PostMapping("/timing-profiles/{revisionId}/schools/{schoolId}/reset") public TimingProfile clearTimingSchool(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,
            @PathVariable UUID revisionId,@PathVariable long schoolId,@RequestBody TimingReset body){
        requireToken(token, "workflow:write");if(body==null||body.scope()==null)throw bad("Timing scope is required");return service.clearTimingSchool(body.scope(),revisionId,schoolId,timingKey(body.stageKey()),profileVersion(body.expectedProfileVersion()));
    }
    @GetMapping public List<DraftView> list(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,
            @RequestParam String definitionId,@RequestParam String categoryCode,@RequestParam(required=false)Boolean customised){
        requireToken(token, "workflow:read");return service.list(new Scope(definitionId,categoryCode,customised));
    }
    @PostMapping public DraftView create(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,@RequestBody CreateRequest body){
        requireToken(token, "workflow:write");if(body==null||body.scope()==null)throw bad("Workflow scope is required");return service.create(body.scope(),body.name(),body.copyRevisionId(),Boolean.TRUE.equals(body.minimum()),body.operationId());
    }
    @GetMapping("/{id}") public DraftView get(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,@PathVariable UUID id){requireToken(token, "workflow:read");return service.get(id);}
    @PutMapping("/{id}") public DraftView save(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,@PathVariable UUID id,@RequestBody SaveRequest body){requireToken(token, "workflow:write");if(body==null)throw bad("Draft is required");return service.save(id,version(body.expectedDraftVersion()),body.document());}
    @PostMapping("/{id}/preview") public Compiled preview(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,@PathVariable UUID id,@RequestBody(required=false)Document body){requireToken(token, "workflow:write");return service.preview(id,body);}
    @PostMapping("/{id}/publish") public RevisionView publish(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,@PathVariable UUID id,@RequestBody PublishRequest body){requireToken(token, "workflow:write");if(body==null)throw bad("Publication version is required");return service.publish(id,version(body.expectedDraftVersion()),body.expectedAssignmentRevisionId());}
    @GetMapping("/{id}/versions") public List<RevisionView> versions(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,@PathVariable UUID id){requireToken(token, "workflow:read");return service.versions(id);}
    @GetMapping("/revisions/{id}") public RevisionView revision(@RequestHeader(value="X-Workflow-Service-Token",required=false)String token,@PathVariable UUID id){requireToken(token, "workflow:read");return service.revision(id);}
    @ExceptionHandler(WorkflowRuleViolation.class) public ResponseEntity<Map<String,Object>> rule(WorkflowRuleViolation e){return ResponseEntity.status(e.httpStatus()).body(Map.of("code",e.code(),"message",e.getMessage()));}
    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class) public ResponseEntity<Map<String,String>> unreadable(){return ResponseEntity.badRequest().body(Map.of("message","The workflow document is not valid JSON of the expected shape"));}
    private static long version(Long value){if(value==null||value<0)throw bad("expectedDraftVersion is required");return value;}
    private static long profileVersion(Long value){if(value==null||value<0)throw bad("expectedProfileVersion is required");return value;}
    private static String timingKey(String key){if(key==null||key.isBlank()||key.length()>150)throw bad("A stable stage key is required");return key;}
    private static void timingBody(TimingChange body){if(body==null||body.scope()==null)throw bad("Timing scope is required");}
    private static com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla sla(TimingChange body){
        if(body.value()==null&&(body.unit()==null||body.unit().isBlank()))return null;
        if(body.value()==null||body.unit()==null)throw bad("Provide both timer value and unit");
        try{return new com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla(body.value(),com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla.Unit.valueOf(body.unit()));}
        catch(IllegalArgumentException e){throw bad("Timer must use 1 to 10000 HOURS or WORKING_DAYS");}
    }
    private void requireToken(String supplied,String requiredScope){if(requiredScope==null||requiredScope.isBlank())throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Missing internal route scope");if(token.isEmpty()||supplied==null||!MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),supplied.getBytes(StandardCharsets.UTF_8)))throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Invalid workflow service token");}
}
