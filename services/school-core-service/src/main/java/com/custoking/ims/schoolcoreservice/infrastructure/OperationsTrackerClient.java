package com.custoking.ims.schoolcoreservice.infrastructure;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Calls the order workflow engine's internal routes in operations-service ({@code /api/v1/internal/order-workflows},
 * design §3.5). Operations' Cloud Run IAM and MachineCallerFilter admit only school-core's service account, proven by the
 * identity token {@link PeerHttp} adds. Every failure surfaces as {@link IllegalStateException}.
 */
@Component
public class OperationsTrackerClient implements TrackerGateway {
    static final String CREATE_PATH = "/api/v1/internal/order-workflows";
    static final String PRODUCTION_CREATE_PATH = CREATE_PATH + "/production-orders";
    static final String DESIGN_FILE_ACCESS_PATH = "/api/v1/internal/order-workflows/{order}/design-file-access";
    static final String DESIGN_WRITE_PATH = "/api/v1/internal/order-workflows/{order}/design-writes/{request}";
    private static final ParameterizedTypeReference<Map<String, Object>> BODY = new ParameterizedTypeReference<>() { };

    private final PeerHttp http;

    @Autowired
    public OperationsTrackerClient(
            @Value("${catalog.tracker.base-url:}") String baseUrl,
            @Value("${catalog.tracker.cloud-run-auth:auto}") String cloudRunAuthMode,
            @Value("${catalog.tracker.connect-timeout-ms:3000}") int connectTimeoutMs,
            @Value("${catalog.tracker.read-timeout-ms:5000}") int readTimeoutMs) {
        this(new PeerHttp(baseUrl, cloudRunAuthMode, connectTimeoutMs, readTimeoutMs));
    }

    OperationsTrackerClient(PeerHttp http) {
        this.http = http;
    }

    @Override
    public void create(NewTracker tracker) {
        requireConfigured();
        try {
            // An older peer must refuse before mutation; it must never reinterpret marked facts as a legacy tracker.
            boolean billing = Boolean.TRUE.equals(tracker.productionFacts().get("orderDetailsBilling"));
            String path = !billing && "AWARDS_V1".equals(tracker.productionProfile()) ? PRODUCTION_CREATE_PATH : CREATE_PATH;
            http.client.method(billing ? HttpMethod.PUT : HttpMethod.POST).uri(path).contentType(MediaType.APPLICATION_JSON)
                    .headers(http::authorize).body(body(tracker)).retrieve().toBodilessEntity();
        } catch (RestClientResponseException answered) {
            // Kept as the queued order's last error: a 403 points at the caller allow-list or invoker grant, a 5xx at the engine.
            throw new IllegalStateException("order workflow engine answered HTTP " + answered.getStatusCode().value(), answered);
        } catch (RestClientException failure) {
            throw new IllegalStateException("order workflow engine is unavailable", failure);
        }
    }

    /** The create body: today's notebook fields plus the definition, item, number and any imported progress (design §3.5). */
    static Map<String, Object> body(NewTracker tracker) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("orderId", tracker.orderId());
        body.put("schoolId", tracker.schoolId());
        body.put("customised", tracker.customised());
        body.put("orderedCount", tracker.orderedCount());
        body.put("placedAt", tracker.placedAt().toString());
        body.put("timeZone", tracker.timeZone());
        body.put("placedBy", tracker.placedBy());
        body.put("assigneeUserId", tracker.assigneeUserId());
        body.put("schoolName", tracker.schoolName());
        body.put("definitionId", tracker.definitionId());
        body.put("categoryCode", tracker.categoryCode());
        body.put("itemCode", tracker.itemCode());
        body.put("itemNoun", tracker.itemNoun());
        body.put("orderNumber", tracker.orderNumber());
        body.put("designGeneration", tracker.designGeneration());
        body.put("productionProfile", tracker.productionProfile());
        body.put("productionFacts", tracker.productionFacts());
        List<Map<String, Object>> imported = tracker.importedProgress().stream().map(step -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("stepCode", step.stepCode());
            row.put("sourceStageCode", step.sourceStageCode());
            row.put("stepOrder", step.stepOrder());
            row.put("status", step.status());
            row.put("completedAt", step.completedAt() == null ? null : step.completedAt().toString());
            row.put("completedBy", step.completedBy());
            row.put("details", step.details());
            row.put("note", step.note());
            return row;
        }).toList();
        body.put("importedProgress", imported);
        return body;
    }

    /**
     * Asks the engine whether this user may change the order's design files now. The engine answers an order it holds no
     * workflow for with {@code allowed: false}, never 403 or 404, so every refusal or error fails closed. The notebook-tracker
     * alias it once fell back to (design D6) is retired: only an engine older than ed8aeba5 had the alias without this route,
     * and none can serve on the schema since workflow V22.
     */
    @Override
    public ImageAccess imageAccess(String orderId, long userId, String role) {
        return imageAccess(orderId,userId,role,null);
    }
    @Override public ImageAccess imageAccess(String orderId,long userId,String role,java.util.UUID revision){
        return imageAccess(orderId,userId,role,revision,null);
    }
    @Override public ImageAccess imageAccess(String orderId,long userId,String role,java.util.UUID revision,java.util.UUID lineKey){
        requireConfigured();
        Map<String,Object> question=new LinkedHashMap<>();question.put("userId",userId);question.put("role",role==null?"":role);
        if(revision!=null)question.put("expectedRevision",revision);
        if(lineKey!=null)question.put("lineKey",lineKey);
        try {
            Map<String, Object> answer = http.client.post().uri(DESIGN_FILE_ACCESS_PATH, orderId).contentType(MediaType.APPLICATION_JSON)
                    .headers(http::authorize).body(question).retrieve().body(BODY);
            boolean allowed = answer != null && Boolean.TRUE.equals(answer.get("allowed"));
            Object reason = answer == null ? null : answer.get("reason");
            return new ImageAccess(allowed, reason == null ? null : String.valueOf(reason));
        } catch(RestClientResponseException refused){
            int status=refused.getStatusCode().value();if(status==409||status==428)throw new RevisionRefusal(status);
            throw new IllegalStateException("order workflow engine is unavailable",refused);
        } catch (RestClientException failure) {
            throw new IllegalStateException("order workflow engine is unavailable", failure);
        }
    }

    private void requireConfigured() {
        if (!http.configured()) throw new IllegalStateException("order workflow engine is not configured");
    }

    @Override public ImageAccess reserveDesignWrite(String orderId,java.util.UUID requestId,long userId,String role,java.util.UUID revision) {
        return reserveDesignWrite(orderId,requestId,userId,role,revision,null);
    }
    @Override public ImageAccess reserveDesignWrite(String orderId,java.util.UUID requestId,long userId,String role,java.util.UUID revision,java.util.UUID lineKey) {
        requireConfigured();
        var body=new LinkedHashMap<String,Object>();body.put("userId",userId);body.put("role",role);body.put("workflowRevision",revision);
        if(lineKey!=null)body.put("lineKey",lineKey);
        try {
            var answer=http.client.put().uri(DESIGN_WRITE_PATH,orderId,requestId).contentType(MediaType.APPLICATION_JSON)
                .headers(http::authorize).body(body).retrieve().body(BODY);
            return new ImageAccess(answer!=null&&Boolean.TRUE.equals(answer.get("allowed")),answer==null?null:String.valueOf(answer.get("reason")));
        } catch(RestClientResponseException failure) {
            if(failure.getStatusCode().value()==409||failure.getStatusCode().value()==428)throw new RevisionRefusal(failure.getStatusCode().value());
            throw new IllegalStateException("order workflow design reservation is unavailable",failure);
        } catch(RestClientException failure){throw new IllegalStateException("order workflow design reservation is unavailable",failure);}
    }
    @Override public void finishDesignWrite(String orderId,java.util.UUID requestId,String state,long generation) {
        finishDesignWrite(orderId,requestId,state,generation,null);
    }
    @Override public void finishDesignWrite(String orderId,java.util.UUID requestId,String state,long generation,java.util.UUID lineKey) {
        requireConfigured();
        var body=new LinkedHashMap<String,Object>();body.put("state",state);body.put("generation",generation);if(lineKey!=null)body.put("lineKey",lineKey);
        try {http.client.post().uri(DESIGN_WRITE_PATH+"/finish",orderId,requestId).contentType(MediaType.APPLICATION_JSON)
            .headers(http::authorize).body(body).retrieve().toBodilessEntity();}
        catch(RestClientException failure){throw new IllegalStateException("order workflow design receipt is pending",failure);}
    }
    @Override public void refreshAutomation(String orderId) {
        refreshAutomation(orderId,0,java.time.Instant.now());
    }
    @Override public void refreshAutomation(String orderId,long sourceVersion,java.time.Instant changedAt) {
        requireConfigured();
        try {http.client.post().uri("/api/v1/internal/order-workflows/{order}/automation-refresh",orderId)
            .contentType(MediaType.APPLICATION_JSON).headers(http::authorize)
            .body(Map.of("sourceVersion",sourceVersion,"changedAt",changedAt.toString())).retrieve().toBodilessEntity();}
        catch(RestClientException failure){throw new IllegalStateException("automation refresh is unavailable",failure);}
    }
}
