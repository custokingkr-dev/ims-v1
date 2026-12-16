package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.infrastructure.PlatformDateAlertClient;
import com.custoking.ims.operationsservice.persistence.OrderDateAlertRepository;
import com.custoking.ims.operationsservice.persistence.OrderWorkflowRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class OrderDateAlertRelay {
    private final OrderDateAlertRepository alerts;
    private final OrderWorkflowRepository workflows;
    private final PlatformDateAlertClient platform;
    private final TransactionTemplate step;
    private final TransactionTemplate outside;
    private WorkflowSlaDateAlertResolver slaChanges;
    @org.springframework.beans.factory.annotation.Autowired
    public void configureSlaChanges(WorkflowSlaDateAlertResolver slaChanges){this.slaChanges=slaChanges;}
    public OrderDateAlertRelay(OrderDateAlertRepository alerts,OrderWorkflowRepository workflows,PlatformDateAlertClient platform,PlatformTransactionManager manager) {
        this.alerts=alerts;this.workflows=workflows;this.platform=platform;
        step=new TransactionTemplate(manager);step.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        outside=new TransactionTemplate(manager);outside.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
    }
    private ProductionExecutionService production;
    @org.springframework.beans.factory.annotation.Autowired public void configureProduction(ProductionExecutionService production){this.production=production;}
    public int drain(int limit) {
        Integer result=outside.execute(ignored->{
            if(slaChanges!=null)slaChanges.resolve(limit);
            int delivered=0;
            for(int i=0;i<Math.max(0,Math.min(10,limit));i++) {
                var claim=step.execute(status->{workflows.applyBypassScope();return alerts.claim();});
                if(claim==null || claim.isEmpty()) break;
                boolean accepted;
                try {platform.enqueue(claim.get().event());accepted=true;}
                catch(RuntimeException unavailable) {accepted=false;}
                boolean committed=accepted;
                step.executeWithoutResult(status->{workflows.applyBypassScope();alerts.finish(claim.get(),committed);});
                if(accepted) delivered++;
            }
            return delivered+(production==null?0:production.drainDateAlerts(limit));
        });
        return result==null?0:result;
    }
}
