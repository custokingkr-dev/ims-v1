package com.custoking.ims.operationsservice.application.orderworkflow.configuration;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowMigrationPlanner.Plan;
import java.time.OffsetDateTime;
import java.util.*;

public final class WorkflowMigrationModel {
    private WorkflowMigrationModel() { }
    public record OrderPreview(String orderId,long schoolId,UUID sourceRevisionId,String sourceName,long trackerVersion,
                               String fingerprint,List<Long> assetIds,Plan plan,List<CallbackMapping> callbacks,StatusProjection projection){
        public OrderPreview{assetIds=List.copyOf(assetIds);callbacks=callbacks==null?List.of():List.copyOf(callbacks);}
    }
    public record CallbackMapping(long callId,String contact,String stageKey,Integer fromStep,String fromTitle,Integer toStep,String toTitle,String dueAt) { }
    public record StatusProjection(String definitionId,String stepCode,String stepTitle,int stepOrder,int totalSteps,int completedSteps) { }
    public record Preview(UUID id,UUID targetRevisionId,String targetHash,long actorId,OffsetDateTime createdAt,
                          OffsetDateTime expiresAt,List<OrderPreview> orders){public Preview{orders=List.copyOf(orders);}}
    public record OrderReceipt(String orderId,long instanceId,UUID sourceRevisionId,UUID targetRevisionId,long trackerVersion,
                               int stageCount,String beforeFingerprint,String afterFingerprint) { }
    public record Receipt(UUID previewId,long actorId,OffsetDateTime appliedAt,List<OrderReceipt> orders){public Receipt{orders=List.copyOf(orders);}}
    public record ReceiptState(UUID previewId,String status,Receipt receipt) { }
    public record History(UUID previewId,UUID sourceRevisionId,UUID targetRevisionId,long actorId,OffsetDateTime at,
                          Map<String,Object> snapshot,Plan plan) { }
    public record Candidate(String orderId,String orderNumber,long schoolId,String schoolName,UUID revisionId,
                            int currentStep,String currentTitle,long trackerVersion) { }
    public record Candidates(List<Candidate> orders,long total,int offset,int limit){public Candidates{orders=List.copyOf(orders);}}
}
