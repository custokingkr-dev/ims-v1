package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowRuntimeResolver;
import com.custoking.ims.operationsservice.application.orderworkflow.rules.*;
import com.custoking.ims.operationsservice.infrastructure.*;
import com.custoking.ims.operationsservice.persistence.*;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.support.*;
import java.time.*;
import java.util.*;

/** Current order authority for Telegram. WhatsApp consent is deliberately not part of identity eligibility. */
@Service
public class OrderAutomationPolicy {
    public record Recipient(String key,String role,Long userId,boolean identityEligible) { }
    public record Policy(String orderId,long schoolId,String categoryCode,String orderNumber,String schoolName,String itemLabel,
            String status,String completionDate,String timeZone,List<Recipient> recipients) { }
    record Snapshot(OrderWorkflowRepository.TrackerRow tracker,List<OrderWorkflowRepository.StepRow> steps,List<Sla> slas,Long operator) { }
    static final Set<String> TERMINAL=Set.of("DRAFT","CANCELLED","DELIVERED","FULFILLED","REJECTED","RETURNED","COMPLETED","MISSING");
    static final Set<String> TRIGGERS=Set.of("ORDER_PLACED","ORDER_COMPLETED","OPERATIONS_IMAGE_UPLOADED","ESTIMATED_COMPLETION_OVERDUE");
    private final OrderWorkflowRepository orders;private final WorkflowRuntimeResolver runtime;private final CatalogOrderGateway catalog;
    private final OperatorDirectoryClient directory;private final TransactionTemplate tx;private final Clock clock;
    public OrderAutomationPolicy(OrderWorkflowRepository orders,WorkflowRuntimeResolver runtime,CatalogOrderGateway catalog,
            OperatorDirectoryClient directory,TransactionTemplate tx,Clock clock){
        this.orders=orders;this.runtime=runtime;this.catalog=catalog;this.directory=directory;this.tx=tx;this.clock=clock;
    }
    Snapshot snapshot(String order){
        orders.applyBypassScope();var t=orders.findByOrder(order,true).orElseThrow(OrderWorkflowAccess::notFound);
        var resolution=runtime.inspect(t);var path=resolution.template().pathFor(t.customised());var rows=orders.steps(t.instanceId());
        var slots=runtime.slots(resolution,t.schoolId());
        List<Sla> slas=new ArrayList<>();for(var step:path)slas.add(slots.stream().filter(s->s.step()==step.order()).findFirst().orElseThrow().effective().orElse(null));
        Set<Integer> applicable=new HashSet<>();path.forEach(s->applicable.add(s.order()));
        Long operator=rows.stream().filter(s->applicable.contains(s.stepOrder())&&"ACTIVE".equals(s.status())).findFirst()
            .or(()->rows.stream().filter(s->applicable.contains(s.stepOrder())&&"COMPLETED".equals(s.status())).max(Comparator.comparingInt(OrderWorkflowRepository.StepRow::stepOrder)))
            .map(OrderWorkflowRepository.StepRow::assigneeUserId).orElse(null);
        return new Snapshot(t,List.copyOf(rows),Collections.unmodifiableList(slas),operator);
    }
    Snapshot load(String order){return tx.execute(x->snapshot(order));}
    private Optional<Snapshot> findWorkflow(String order){return tx.execute(x->{
        orders.applyBypassScope();return orders.findByOrder(order,true).isPresent()?Optional.of(snapshot(order)):Optional.empty();
    });}
    CatalogOrderGateway.WhatsappContext context(Snapshot s){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Automation peers must run outside SQL transactions");
        var context=catalog.whatsappContext(s.tracker().orderId());
        if(context==null||!s.tracker().orderId().equals(context.orderId())||context.schoolId()!=s.tracker().schoolId()||context.status()==null||context.status().isBlank())
            throw new IllegalStateException("Authoritative order context unavailable");
        return context;
    }
    static LocalDate completion(Snapshot s,CatalogOrderGateway.WhatsappContext context){
        return context.requiredByDate()==null?WorkflowCompletionEstimate.date(s.tracker().placedAt().toInstant(),s.slas(),ZoneId.of(s.tracker().timeZone())):LocalDate.parse(context.requiredByDate());
    }
    private ProductionExecutionService production;
    @org.springframework.beans.factory.annotation.Autowired public void configureProduction(ProductionExecutionService production){this.production=production;}
    public Policy resolve(String order,Instant occurredAt,String eventType,long school){
        if(production!=null&&production.exists(order))return production.automationPolicy(order,occurredAt,eventType,school);
        if(occurredAt==null||eventType==null||!TRIGGERS.contains(eventType)||school<=0)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"occurredAt, eventType and schoolId are required");
        var workflow=findWorkflow(order);
        if(workflow.isEmpty())return withoutWorkflow(order,eventType,school);
        var before=workflow.get();var t=before.tracker();if(t.schoolId()!=school)throw OrderWorkflowAccess.notFound();
        CatalogOrderGateway.WhatsappContext context;
        try{context=context(before);}catch(CatalogOrderGateway.OrderClosedException missing){return result(before,null,null,"SUPPRESSED",List.of());}
        LocalDate completion=completion(before,context);
        String status=context.status().toUpperCase(Locale.ROOT);
        boolean closed=TERMINAL.contains(status)||!"IN_PROGRESS".equals(t.instanceStatus());
        boolean completed=Set.of("DELIVERED","FULFILLED","COMPLETED").contains(status)||"COMPLETED".equals(t.instanceStatus());
        boolean suppressed="ORDER_COMPLETED".equals(eventType)?!completed||Set.of("DRAFT","CANCELLED","REJECTED","RETURNED","MISSING").contains(status):closed;
        if("ESTIMATED_COMPLETION_OVERDUE".equals(eventType))suppressed|=completion==null||clock.instant().isBefore(completion.plusDays(1).atStartOfDay(ZoneId.of(t.timeZone())).toInstant());
        List<Recipient> recipients=suppressed?List.of():recipients(t.schoolId(),t.categoryCode(),before.operator());
        var after=load(order);
        if(!before.equals(after))throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Order changed while resolving automation policy; retry");
        return result(before,context,completion,suppressed?"SUPPRESSED":status,List.copyOf(recipients));
    }
    private Policy withoutWorkflow(String order,String eventType,long school){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Automation peers must run outside SQL transactions");
        var context=catalog.whatsappContext(order);
        if(context==null||!order.equals(context.orderId())||context.status()==null||context.status().isBlank()
                ||context.categoryCode()==null||!context.categoryCode().matches("[A-Z0-9_-]{1,60}")
                ||context.sourceVersion()==null||context.sourceVersion()<0||context.operatorUserId()!=null&&context.operatorUserId()<=0)
            throw new IllegalStateException("Authoritative non-workflow order context unavailable");
        if(context.schoolId()!=school)throw OrderWorkflowAccess.notFound();
        String status=context.status().toUpperCase(Locale.ROOT);
        boolean suppressed=switch(eventType){
            case "ORDER_PLACED" -> TERMINAL.contains(status);
            case "ORDER_COMPLETED" -> !Set.of("DELIVERED","FULFILLED","COMPLETED").contains(status);
            default -> true; // No workflow means no authoritative workflow timer or production-design authority.
        };
        LocalDate completion=context.requiredByDate()==null?null:LocalDate.parse(context.requiredByDate());
        if(context.timeZone()!=null)ZoneId.of(context.timeZone());
        List<Recipient> recipients=suppressed?List.of():recipients(school,context.categoryCode(),context.operatorUserId());
        // A concurrent source edit or newly installed workflow requires a fresh owner resolution.
        var after=catalog.whatsappContext(order);
        if(!context.equals(after)||findWorkflow(order).isPresent())
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Order changed while resolving automation policy; retry");
        return new Policy(order,school,context.categoryCode(),context.orderNumber()==null||context.orderNumber().isBlank()?order:context.orderNumber(),
                context.schoolName(),context.itemLabel(),suppressed?"SUPPRESSED":status,completion==null?null:completion.toString(),context.timeZone(),recipients);
    }
    private List<Recipient> recipients(long school,String category,Long operator){
        var contacts=directory.whatsappRecipients(school,category,operator);
        List<Recipient> recipients=new ArrayList<>();recipients.add(new Recipient("SCHOOL","SCHOOL",null,true));
        if(operator!=null)recipients.add(new Recipient("OPERATOR:"+operator,"OPERATOR",operator,contacts.stream().anyMatch(c->c.userId()==operator&&"OPERATIONS".equals(c.role()))));
        contacts.stream().filter(c->"OPERATOR_SUPERADMIN".equals(c.role())).forEach(c->recipients.add(new Recipient("OPERATOR_SUPERADMIN:"+c.userId(),"OPERATOR_SUPERADMIN",c.userId(),true)));
        return List.copyOf(recipients);
    }
    private static Policy result(Snapshot s,CatalogOrderGateway.WhatsappContext context,LocalDate completion,String status,List<Recipient> recipients){
        var t=s.tracker();return new Policy(t.orderId(),t.schoolId(),t.categoryCode(),t.orderNumber()==null?t.orderId():t.orderNumber(),context==null?t.schoolName():context.schoolName(),t.itemNoun(),status,completion==null?null:completion.toString(),t.timeZone(),recipients);
    }
}
