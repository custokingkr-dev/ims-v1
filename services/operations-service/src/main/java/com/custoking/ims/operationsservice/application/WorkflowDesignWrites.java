package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.infrastructure.CatalogOrderGateway;
import com.custoking.ims.operationsservice.persistence.*;
import com.custoking.ims.operationsservice.application.orderworkflow.rules.StepDataRules;
import com.custoking.ims.operationsservice.application.orderworkflow.template.WorkflowTemplates;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowRuntimeResolver;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;

/** A grant never expires by itself: only Catalogue's durable receipt can release its freeze. */
@Service
public class WorkflowDesignWrites {
    private final OrderWorkflowRepository orders;private final WorkflowDesignWriteRepository writes;
    private final OrderWorkflowService workflows;private final CatalogOrderGateway catalog;
    private final WorkflowRuntimeResolver runtime;private final TransactionTemplate tx,outside;
    public WorkflowDesignWrites(OrderWorkflowRepository orders,WorkflowDesignWriteRepository writes,OrderWorkflowService workflows,
            CatalogOrderGateway catalog,WorkflowRuntimeResolver runtime,PlatformTransactionManager manager){
        this.orders=orders;this.writes=writes;this.workflows=workflows;this.catalog=catalog;this.runtime=runtime;
        tx=new TransactionTemplate(manager);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        outside=new TransactionTemplate(manager);outside.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
    }
    private ProductionExecutionService production;
    @org.springframework.beans.factory.annotation.Autowired public void configureProduction(ProductionExecutionService production){this.production=production;}
    public OrderWorkflowService.DesignFileAccess reserve(String order,UUID request,long user,String role,UUID revision,UUID line){
        if(production!=null&&production.exists(order))return production.reserveDesign(order,request,user,role,revision,line);
        return reserve(order,request,user,role,revision);
    }
    public OrderWorkflowService.DesignFileAccess reserve(String order,UUID request,long user,String role,UUID revision){
        if(production!=null&&production.exists(order))return production.reserveDesign(order,request,user,role,revision,null);
        if(user<=0 || role==null)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"A positive userId and role are required");
        try{return tx.execute(x->{
            orders.applyBypassScope();
            var t=orders.findByOrder(order,true).orElseThrow(OrderWorkflowAccess::notFound);
            var old=writes.find(request);
            if(old.isPresent()){
                var r=old.get();
                if(!order.equals(r.orderId())||r.userId()!=user||!role.equals(r.role())||!Objects.equals(revision,r.workflowRevision()))
                    throw new ResponseStatusException(HttpStatus.CONFLICT,"Design request identity already has another payload");
                return new OrderWorkflowService.DesignFileAccess("PENDING".equals(r.state()),"PENDING".equals(r.state())?null:"This design request is already resolved");
            }
            if(writes.pending(t.instanceId()))return new OrderWorkflowService.DesignFileAccess(false,"Another design write is awaiting Catalogue receipt resolution");
            var access=workflows.designFileAccess(order,user,role,revision);
            if(access.allowed())writes.reserve(request,t,user,role,revision);
            return access;
        });}catch(org.springframework.dao.DuplicateKeyException collision){
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Design request identity already belongs to another write");
        }
    }
    public void finish(String order,UUID request,String state,long generation,UUID line){
        if(production!=null&&production.exists(order)){production.finishDesign(order,request,state,generation,line);return;}
        finish(order,request,state,generation);
    }
    public void finish(String order,UUID request,String state,long generation){
        if(production!=null&&production.exists(order)){production.finishDesign(order,request,state,generation,null);return;}
        if(!Set.of("COMMITTED","ABORTED").contains(state)||generation<0)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"A resolved state and nonnegative generation are required");
        tx.executeWithoutResult(x->{
            orders.applyBypassScope();var t=orders.findByOrder(order,true).orElseThrow(OrderWorkflowAccess::notFound);
            var r=writes.find(request).filter(receipt->order.equals(receipt.orderId())).orElseThrow(OrderWorkflowAccess::notFound);
            if(!"PENDING".equals(r.state())){
                if(!state.equals(r.state())||!Objects.equals(generation,r.generation()))throw new ResponseStatusException(HttpStatus.CONFLICT,"Design receipt is already resolved differently");
                return;
            }
            writes.allowFinish();
            if("COMMITTED".equals(state)&&writes.advanceGeneration(t.instanceId(),generation)){
                var template=runtime.inspect(t).template();
                for(var row:orders.steps(t.instanceId())){
                    var spec=template.step(row.stepOrder()).orElse(null);
                    if(spec!=null&&(StepDataRules.signedOff(row.data())||row.data().containsKey(StepDataRules.REVIEW_REQUEST_KEY)))
                        orders.replaceStepData(t.instanceId(),row.stepOrder(),StepDataRules.clearSignOff(spec,row.data()));
                }
                orders.withdrawDesignApproval(t.instanceId(),r.userId());
                writes.touchSteps(t.instanceId());
                orders.recordAction(t.instanceId(),t.schoolId(),template.pathFor(t.customised()).getFirst().order(),"DESIGN_REVISION_COMMITTED","Catalogue design generation "+generation);
            }
            writes.finish(r,state,generation);
        });
    }
    public int reconcile(int limit){return outside.execute(ignored->{
        int count=0;
        for(int i=0;i<Math.min(10,Math.max(0,limit));i++){
            var next=tx.execute(x->{orders.applyBypassScope();return writes.claim();});if(next==null||next.isEmpty())break;
            var r=next.get();
            try{var resolved=catalog.resolveDesignWrite(r.orderId(),r.requestId());finish(r.orderId(),r.requestId(),resolved.state(),resolved.generation());count++;}
            catch(RuntimeException unavailable){tx.executeWithoutResult(x->{orders.applyBypassScope();writes.retry(r);});}
        }
        return count+(production==null?0:production.reconcileDesigns(limit));
    });}
}
