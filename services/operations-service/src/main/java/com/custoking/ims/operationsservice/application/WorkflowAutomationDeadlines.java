package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.persistence.*;
import com.custoking.ims.operationsservice.outbox.OutboxWriter;
import com.custoking.ims.operationsservice.infrastructure.CatalogOrderGateway;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.*;
import java.util.*;

/** Bounded durable owner queue. A date expires at next midnight in the pinned workflow timezone. */
@Service
public class WorkflowAutomationDeadlines {
    private final WorkflowAutomationDeadlineRepository queue;private final OrderWorkflowRepository orders;private final OrderAutomationPolicy policy;
    private final OutboxWriter outbox;private final TransactionTemplate tx,outside;private final Clock clock;
    public WorkflowAutomationDeadlines(WorkflowAutomationDeadlineRepository queue,OrderWorkflowRepository orders,OrderAutomationPolicy policy,OutboxWriter outbox,PlatformTransactionManager manager,Clock clock){
        this.queue=queue;this.orders=orders;this.policy=policy;this.outbox=outbox;this.clock=clock;
        tx=new TransactionTemplate(manager);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        outside=new TransactionTemplate(manager);outside.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
    }
    private ProductionExecutionService production;
    @org.springframework.beans.factory.annotation.Autowired public void configureProduction(ProductionExecutionService production){this.production=production;}
    public void refresh(String order){if(production!=null&&production.exists(order)){production.refreshAutomation(order,null,null);return;}tx.executeWithoutResult(x->{orders.applyBypassScope();queue.refresh(order);});}
    public void refresh(String order,long sourceVersion,Instant changedAt){
        if(sourceVersion<0||changedAt==null||changedAt.isAfter(clock.instant().plusSeconds(60)))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,"A nonnegative sourceVersion and original changedAt are required");
        if(production!=null&&production.exists(order)){production.refreshAutomation(order,sourceVersion,changedAt);return;}
        tx.executeWithoutResult(x->{
            orders.applyBypassScope();queue.refresh(order,sourceVersion,changedAt);
            // Do not acknowledge a durable source hint before placement has installed its candidate.
            if(!queue.exists(order))throw OrderWorkflowAccess.notFound();
        });
    }
    public int drain(int limit){return outside.execute(ignored->{
        int count=0;long until=System.nanoTime()+Duration.ofSeconds(20).toNanos();
        for(int i=0;i<Math.min(20,Math.max(0,limit))&&System.nanoTime()<until;i++){
            var next=tx.execute(x->{orders.applyBypassScope();return queue.claim();});if(next==null||next.isEmpty())break;var claim=next.get();
            try{resolve(claim);count++;}catch(RuntimeException unavailable){tx.executeWithoutResult(x->{orders.applyBypassScope();queue.retry(claim);});}
        }
        return count+(production==null?0:production.drainAutomation(limit));
    });}
    private void resolve(WorkflowAutomationDeadlineRepository.Claim claim){
        var snapshot=policy.load(claim.order());CatalogOrderGateway.WhatsappContext context;
        try{context=policy.context(snapshot);}catch(CatalogOrderGateway.OrderClosedException closed){context=null;}
        var authoritative=context;LocalDate date=context==null?null:OrderAutomationPolicy.completion(snapshot,context);
        var t=snapshot.tracker();var zone=ZoneId.of(t.timeZone());var due=date==null?null:date.plusDays(1).atStartOfDay(zone).toInstant();
        boolean open=context!=null&&!OrderAutomationPolicy.TERMINAL.contains(context.status().toUpperCase(Locale.ROOT))&&"IN_PROGRESS".equals(t.instanceStatus());
        Instant now=clock.instant();
        tx.executeWithoutResult(x->{
            orders.applyBypassScope();
            // Order first, queue second: same lock order as workflow-change capture.
            if(!snapshot.equals(policy.snapshot(claim.order())))throw new IllegalStateException("Workflow estimate changed during resolution");
            if(!queue.current(claim))return;
            if(open&&due!=null&&!now.isBefore(due)){
                boolean same=Objects.equals(date,claim.date())&&Objects.equals(t.timeZone(),claim.zone());
                // Never reset intended delivery time on a retry/outage. A late owner change becomes due at
                // its captured change time; an ordinary future date becomes due at its original midnight.
                Instant occurred=same||!claim.changed().isAfter(due)?due:claim.changed();
                UUID event=UUID.randomUUID();
                var sourceVersion=queue.occurrence(claim,event,date,t.timeZone(),occurred);
                if(sourceVersion.isPresent()&&(claim.initialized()||claim.allowInitial())){
                    Map<String,Object> payload=new LinkedHashMap<>();payload.put("eventId",event.toString());payload.put("eventType","ESTIMATED_COMPLETION_OVERDUE");
                    payload.put("orderId",t.orderId());payload.put("schoolId",t.schoolId());payload.put("categoryCode",t.categoryCode());payload.put("orderNumber",t.orderNumber()==null?t.orderId():t.orderNumber());
                    payload.put("schoolName",authoritative.schoolName());payload.put("itemLabel",t.itemNoun());payload.put("occurredAt",occurred.toString());payload.put("sourceVersion",sourceVersion.get());payload.put("completionDate",date.toString());payload.put("timeZone",t.timeZone());
                    outbox.append("order.automation.v1","OrderAutomation:"+event,"CatalogOrder",t.orderId(),t.schoolId(),payload);
                }
            }
            Instant next=open?now.plus(Duration.ofMinutes(5)):now.plus(Duration.ofDays(1));
            if(open&&due!=null&&due.isAfter(now)&&due.isBefore(next))next=due;
            queue.finish(claim,date,t.timeZone(),due,next);
        });
    }
}
