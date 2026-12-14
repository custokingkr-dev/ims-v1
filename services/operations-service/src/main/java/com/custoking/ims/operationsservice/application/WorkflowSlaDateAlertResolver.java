package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.application.orderworkflow.rules.WorkflowCompletionEstimate;
import com.custoking.ims.operationsservice.application.whatsapp.OrderDateAlertEvent;
import com.custoking.ims.operationsservice.infrastructure.CatalogOrderGateway;
import com.custoking.ims.operationsservice.persistence.*;
import com.custoking.ims.operationsservice.persistence.WorkflowSlaDateChangeRepository.Claim;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.*;
import java.util.Objects;

/** Bounded catalogue resolution; neither a connection nor an owner lock spans a peer request. */
@Service
public class WorkflowSlaDateAlertResolver {
    private static final java.util.Set<String> CLOSED_CATALOGUE_STATES=java.util.Set.of("DRAFT","CANCELLED","DELIVERED","FULFILLED","REJECTED","RETURNED","COMPLETED","MISSING");
    private final WorkflowSlaDateChangeRepository changes;
    private final OrderDateAlertRepository alerts;
    private final OrderWorkflowRepository orders;
    private final CatalogOrderGateway catalog;
    private final TransactionTemplate tx,outside;
    public WorkflowSlaDateAlertResolver(WorkflowSlaDateChangeRepository changes,OrderDateAlertRepository alerts,OrderWorkflowRepository orders,CatalogOrderGateway catalog,PlatformTransactionManager manager){
        this.changes=changes;this.alerts=alerts;this.orders=orders;this.catalog=catalog;
        tx=new TransactionTemplate(manager);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        outside=new TransactionTemplate(manager);outside.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
    }
    public int resolve(int limit){
        Integer resolved=outside.execute(ignored->{
            int count=0;long until=System.nanoTime()+Duration.ofSeconds(20).toNanos();
            for(int i=0;i<Math.max(0,Math.min(10,limit))&&System.nanoTime()<until;i++){
                var next=tx.execute(x->{orders.applyBypassScope();return changes.claim();});
                if(next==null||next.isEmpty())break;
                var claim=next.get();
                try{resolve(claim);count++;}
                catch(RuntimeException unavailable){tx.executeWithoutResult(x->{orders.applyBypassScope();changes.retry(claim);});}
            }
            return count;
        });
        return resolved==null?0:resolved;
    }
    private void resolve(Claim claim){
        LocalDate before=WorkflowCompletionEstimate.date(claim.placedAt(),claim.before(),claim.zone());
        LocalDate after=WorkflowCompletionEstimate.date(claim.placedAt(),claim.after(),claim.zone());
        String reason=null;
        if(Objects.equals(before,after))reason="ESTIMATE_UNCHANGED";
        else{
            CatalogOrderGateway.WhatsappContext context=null;
            try{context=catalog.whatsappContext(claim.orderId());}
            catch(CatalogOrderGateway.OrderClosedException closed){reason="ORDER_CLOSED";}
            if(reason==null){
                if(context==null||!claim.orderId().equals(context.orderId())||context.schoolId()!=claim.schoolId()||context.status()==null||context.status().isBlank())
                    throw new IllegalStateException("Authoritative catalogue order context is unavailable");
                if(context.requiredByDate()!=null){
                    // Invalid/empty data is unavailable evidence, never an absent required date.
                    LocalDate.parse(context.requiredByDate());reason="REQUIRED_DATE_SET";
                }
                if(CLOSED_CATALOGUE_STATES.contains(context.status().toUpperCase(java.util.Locale.ROOT)))reason="ORDER_CLOSED";
            }
        }
        String outcome=reason;
        tx.executeWithoutResult(x->{
            orders.applyBypassScope();
            if(!changes.current(claim))return;
            var tracker=orders.findByOrder(claim.orderId(),true);
            if(tracker.isEmpty()||tracker.get().instanceId()!=claim.instanceId()||!"IN_PROGRESS".equals(tracker.get().instanceStatus())){
                changes.finish(claim,"SKIPPED","ORDER_CLOSED");return;
            }
            if(outcome!=null){changes.finish(claim,"SKIPPED",outcome);return;}
            alerts.recordTiming(claim.instanceId(),new OrderDateAlertEvent(claim.eventId(),claim.orderId(),claim.schoolId(),claim.categoryCode(),claim.step(),claim.title(),claim.id(),
                    before==null?null:before.toString(),after==null?null:after.toString(),claim.actor(),claim.occurredAt()));
            changes.finish(claim,"RESOLVED",null);
        });
    }
}
