package com.custoking.ims.operationsservice.api;

import com.custoking.ims.operationsservice.application.ProductionExecutionService;
import com.custoking.ims.operationsservice.application.production.ProductionExecution.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.ResponseEntity;
import java.util.*;

@RestController
@RequestMapping("/api/v1/workflows")
public class ProductionExecutionController {
    private final ProductionExecutionService service;private final String token;
    public ProductionExecutionController(ProductionExecutionService service,@org.springframework.beans.factory.annotation.Value("${workflow.read-token:}") String token){this.service=service;this.token=token==null?"":token.trim();}
    @GetMapping("/production-orders") public Map<String,Object> list(@RequestHeader(value="X-Workflow-Service-Token",required=false) String suppliedToken,@RequestParam(required=false) String category,@RequestParam(required=false) String categoryCode,@RequestParam(required=false) Integer page,@RequestParam(required=false) Integer size,@RequestParam(required=false) Long schoolId,@RequestParam(required=false) String status,@RequestParam(required=false) String q,@RequestParam(defaultValue="50") int limit,@RequestParam(defaultValue="0") int offset){requireToken(suppliedToken,"notebook-tracker:read");return service.list(categoryCode==null?category:categoryCode,schoolId,status,q,size==null?limit:size,page==null?offset:Math.max(0,page)*(size==null?limit:size));}
    @GetMapping("/production-orders/{orderId}") public Map<String,Object> view(@RequestHeader(value="X-Workflow-Service-Token",required=false) String suppliedToken,@PathVariable String orderId){requireToken(suppliedToken,"notebook-tracker:read");return service.view(orderId);}
    @PostMapping("/production-orders/{orderId}/tracks/{trackKey}/stages/{stageKey}/actions") public Map<String,Object> action(@RequestHeader(value="X-Workflow-Service-Token",required=false) String suppliedToken,@PathVariable String orderId,@PathVariable String trackKey,@PathVariable String stageKey,@RequestBody Action action){requireToken(suppliedToken,"notebook-tracker:act");return service.action(orderId,trackKey,stageKey,action);}
    @GetMapping("/production-templates") public Map<String,Object> profiles(@RequestHeader(value="X-Workflow-Service-Token",required=false) String suppliedToken,@RequestParam(required=false) Long schoolId){requireToken(suppliedToken,"workflow:setup");return service.templates(schoolId);}
    @PostMapping("/production-templates/{profileKey}/preview") public Profile preview(@RequestHeader(value="X-Workflow-Service-Token",required=false) String suppliedToken,@PathVariable String profileKey,@RequestBody ProductionExecutionService.ProfileChange request){requireToken(suppliedToken,"workflow:setup");return service.preview(profileKey,request);}
    @PostMapping("/production-templates/{profileKey}/publish") public Profile publish(@RequestHeader(value="X-Workflow-Service-Token",required=false) String suppliedToken,@PathVariable String profileKey,@RequestBody ProductionExecutionService.ProfileChange request){requireToken(suppliedToken,"workflow:setup");return service.publish(profileKey,request);}
    public record MigrationPreview(Map<String,UUID> targetRevisions) { }
    @PostMapping("/production-orders/{orderId}/migration/preview") public Map<String,Object> migrationPreview(@RequestHeader(value="X-Workflow-Service-Token",required=false) String suppliedToken,@PathVariable String orderId,@RequestBody(required=false) MigrationPreview request){requireToken(suppliedToken,"workflow:setup");return service.migrationPreview(orderId,request==null?Map.of():request.targetRevisions());}
    @PostMapping("/production-orders/{orderId}/migration/apply") public Map<String,Object> migrationApply(@RequestHeader(value="X-Workflow-Service-Token",required=false) String suppliedToken,@PathVariable String orderId,@RequestBody ProductionExecutionService.MigrationChange request){requireToken(suppliedToken,"workflow:setup");return service.migrationApply(orderId,request);}
    private void requireToken(String supplied,String requiredScope){if(requiredScope==null||requiredScope.isBlank())throw new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,"Missing internal route scope");if(token.isEmpty()||supplied==null||!java.security.MessageDigest.isEqual(token.getBytes(java.nio.charset.StandardCharsets.UTF_8),supplied.getBytes(java.nio.charset.StandardCharsets.UTF_8)))throw new ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED,"Invalid workflow service token");}
    @ExceptionHandler(ResponseStatusException.class) public ResponseEntity<Map<String,String>> refused(ResponseStatusException e){return ResponseEntity.status(e.getStatusCode()).body(Map.of("message",Objects.toString(e.getReason(),"Request refused")));}
}
