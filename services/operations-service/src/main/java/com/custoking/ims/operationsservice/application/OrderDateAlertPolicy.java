package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.application.whatsapp.OrderDateAlertEvent;
import com.custoking.ims.operationsservice.application.whatsapp.WhatsappNumbers;
import com.custoking.ims.operationsservice.application.orderworkflow.template.WorkflowTemplates;
import com.custoking.ims.operationsservice.infrastructure.CatalogOrderGateway;
import com.custoking.ims.operationsservice.infrastructure.OperatorDirectoryClient;
import com.custoking.ims.operationsservice.infrastructure.OperatorDirectoryClient.WhatsappContact;
import com.custoking.ims.operationsservice.persistence.OrderDateAlertRepository;
import com.custoking.ims.operationsservice.persistence.OrderWhatsappConsentRepository;
import com.custoking.ims.operationsservice.persistence.OrderWhatsappConsentRepository.Identity;
import com.custoking.ims.operationsservice.persistence.OrderWorkflowRepository;
import com.custoking.ims.operationsservice.persistence.OrderWorkflowRepository.TrackerRow;
import com.custoking.ims.operationsservice.persistence.OrderWorkflowRepository.StepRow;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;

/** Machine-only policy. Logical identities are frozen once; destinations and eligibility are always rechecked. */
@Service
public class OrderDateAlertPolicy {
    public record Recipient(String key,String role,Long userId,String phone,boolean enabled,long contactVersion,String reason,boolean identityEligible) { }
    public record Policy(UUID eventId,String orderId,long schoolId,String orderNumber,String schoolName,String actorName,
                         List<Recipient> recipients,String disposition) { }
    private record Snapshot(TrackerRow tracker,List<StepRow> steps,OrderDateAlertEvent event,Long operator) { }
    private final TransactionTemplate tx;
    private final OrderWorkflowRepository workflows;
    private final OrderDateAlertRepository alerts;
    private final OrderWhatsappConsentRepository consents;
    private final CatalogOrderGateway catalog;
    private final OperatorDirectoryClient directory;
    private final WorkflowTemplates templates;
    private final StaffNames names;
    private com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowRuntimeResolver runtime;
    @org.springframework.beans.factory.annotation.Autowired
    public void configureRuntime(com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowRuntimeResolver runtime){this.runtime=runtime;}
    public OrderDateAlertPolicy(TransactionTemplate tx,OrderWorkflowRepository workflows,OrderDateAlertRepository alerts,
                                OrderWhatsappConsentRepository consents,CatalogOrderGateway catalog,OperatorDirectoryClient directory,
                                WorkflowTemplates templates,StaffNames names) {
        this.tx=tx;this.workflows=workflows;this.alerts=alerts;this.consents=consents;this.catalog=catalog;this.directory=directory;this.templates=templates;this.names=names;
    }
    private ProductionExecutionService production;
    @org.springframework.beans.factory.annotation.Autowired public void configureProduction(ProductionExecutionService production){this.production=production;}
    public Policy resolve(String order,UUID eventId) {
        if(production!=null&&production.exists(order))return production.datePolicy(order,eventId);
        if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Policy peers must run outside a transaction");
        Snapshot snapshot=tx.execute(status->snapshot(order,eventId));
        CatalogOrderGateway.WhatsappContext context;
        try {context=catalog.whatsappContext(order);}
        catch(CatalogOrderGateway.OrderClosedException closed) {return suppressed(snapshot);}
        if(context==null || !order.equals(context.orderId()) || context.schoolId()!=snapshot.tracker().schoolId())
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Order context unavailable");
        if("CANCELLED".equalsIgnoreCase(context.status()) || "DRAFT".equalsIgnoreCase(context.status())) return suppressed(snapshot);
        List<WhatsappContact> contacts=directory.whatsappRecipients(context.schoolId(),snapshot.tracker().categoryCode(),snapshot.operator());
        List<Identity> proposed=new ArrayList<>();proposed.add(new Identity("SCHOOL","SCHOOL",null));
        proposed.add(new Identity(snapshot.operator()==null?"OPERATOR:UNASSIGNED":"OPERATOR:"+snapshot.operator(),"OPERATOR",snapshot.operator()));
        for(WhatsappContact contact:contacts) if("OPERATOR_SUPERADMIN".equals(contact.role()))
            proposed.add(new Identity("OPERATOR_SUPERADMIN:"+contact.userId(),"OPERATOR_SUPERADMIN",contact.userId()));
        String actor=names.lookup(List.of(snapshot.event().actorId())).getOrDefault(snapshot.event().actorId(),"Staff #"+snapshot.event().actorId());
        return tx.execute(status->{
            Snapshot current=snapshot(order,eventId);
            if(!current.tracker().equals(snapshot.tracker()) || !current.steps().equals(snapshot.steps()))
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Order changed while checking recipients; retry");
            var t=current.tracker();
            String raw=t.schoolContactPhone()==null || t.schoolContactPhone().isBlank()?context.contactPhone():t.schoolContactPhone();
            String schoolPhone=WhatsappNumbers.canonical(raw);
            var consent=consents.find(t.instanceId());
            boolean schoolEnabled=consent.enabled() && schoolPhone!=null && Objects.equals(consent.phoneHash(),WhatsappNumbers.hash(schoolPhone));
            List<Identity> fixed=consents.freeze(eventId,t.schoolId(),proposed);
            List<Recipient> recipients=new ArrayList<>();
            for(Identity identity:fixed) {
                if("SCHOOL".equals(identity.role())) {
                    recipients.add(new Recipient(identity.key(),identity.role(),null,schoolPhone,schoolEnabled,consent.version(),reason(raw,schoolPhone,schoolEnabled),true));
                    continue;
                }
                WhatsappContact contact=contacts.stream().filter(c->Objects.equals(identity.userId(),c.userId())
                        && ("OPERATOR".equals(identity.role())?"OPERATIONS".equals(c.role()) && Objects.equals(current.operator(),c.userId()):"OPERATOR_SUPERADMIN".equals(c.role())))
                        .findFirst().orElse(null);
                if(contact==null) recipients.add(new Recipient(identity.key(),identity.role(),identity.userId(),null,false,0,
                        identity.userId()==null?"UNASSIGNED":"NO_LONGER_ELIGIBLE",false));
                else {
                    String phone=WhatsappNumbers.canonical(contact.phone());
                    recipients.add(new Recipient(identity.key(),identity.role(),identity.userId(),phone,contact.enabled() && phone!=null,contact.version(),reason(contact.phone(),phone,contact.enabled()),true));
                }
            }
            return new Policy(eventId,order,t.schoolId(),t.orderNumber()==null?order:t.orderNumber(),context.schoolName(),actor,List.copyOf(recipients),"ACTIVE");
        });
    }
    private Snapshot snapshot(String order,UUID event) {
        workflows.applyBypassScope();
        var facts=alerts.find(order,event).orElseThrow(OrderWorkflowAccess::notFound);
        var tracker=workflows.findByOrder(order,true).orElseThrow(OrderWorkflowAccess::notFound);
        if(facts.schoolId()!=tracker.schoolId()) throw OrderWorkflowAccess.notFound();
        List<StepRow> steps=workflows.steps(tracker.instanceId());
        var template=runtime==null?templates.find(tracker.definitionId(),tracker.categoryCode()).orElseThrow(OrderWorkflowAccess::notFound):runtime.inspect(tracker).template();
        var path=template.pathFor(tracker.customised());
        Set<Integer> applicable=new HashSet<>();path.forEach(s->applicable.add(s.order()));
        Long operator=steps.stream().filter(s->applicable.contains(s.stepOrder()) && "ACTIVE".equals(s.status())).findFirst()
                .or(()->steps.stream().filter(s->applicable.contains(s.stepOrder()) && "COMPLETED".equals(s.status())).max(Comparator.comparingInt(StepRow::stepOrder)))
                .map(StepRow::assigneeUserId).orElse(null);
        return new Snapshot(tracker,steps,facts,operator);
    }
    private static String reason(String raw,String phone,boolean enabled) {
        if(raw==null || raw.isBlank()) return "MISSING_PHONE";
        if(phone==null) return "INVALID_PHONE";
        return enabled?null:"CONSENT_REQUIRED";
    }
    private static Policy suppressed(Snapshot snapshot) {
        var t=snapshot.tracker();return new Policy(snapshot.event().eventId(),t.orderId(),t.schoolId(),t.orderNumber(),t.schoolName(),null,List.of(),"SUPPRESSED");
    }
}
