package com.custoking.ims.operationsservice.application.orderworkflow.configuration;

import com.custoking.ims.operationsservice.application.WorkflowBootstrapSeeder;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import com.custoking.ims.operationsservice.application.orderworkflow.template.WorkflowTemplates;
import com.custoking.ims.operationsservice.persistence.WorkflowConfigurationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Ships the Quotation &amp; Billing stage to new orders. For each scope priced by quotation that has no assignment yet, it
 * publishes the compiled seed, which already holds the stage, as system actor 0. Orders keep the revision they are
 * pinned to, so only placements from the assignment's effective time get the stage. A scope with an operator-published
 * workflow is left alone.
 *
 * <p>One startup owner transaction per scope, through the repository publish path, with no peer call. It takes the
 * scope's publication lock before reading the assignment, so starting instances and Operator Superadmin publications
 * queue behind each other; a later instance finds the assignment and stops. Any failure propagates and fails startup,
 * like a changed bootstrap revision.
 */
@Component
@Order(WorkflowBootstrapSeeder.ORDER+1)
@ConditionalOnProperty(name="workflow.shipped-revisions.enabled",havingValue="true",matchIfMissing=true)
public class ShippedWorkflowRevisionSeeder implements ApplicationRunner {
    private static final Logger log=LoggerFactory.getLogger(ShippedWorkflowRevisionSeeder.class);
    public static final long SYSTEM_ACTOR=0;
    private static final String RELEASE="shipped-quotation-stage-v1";
    /** The categories priced by a school quotation, with both notebook variants. */
    public static final List<Scope> SCOPES=List.of(
            new Scope(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",true),new Scope(WorkflowTemplates.NOTEBOOK,"NOTEBOOKS",false),
            new Scope(WorkflowTemplates.FLIER,"FLIERS",null),new Scope(WorkflowTemplates.FLEX,"FLEX",null),
            new Scope(WorkflowTemplates.BILL_BOOK,"BILLBOOKS",null),new Scope(WorkflowTemplates.BILL_BOOK,"BILL_BOOKS",null),
            new Scope(WorkflowTemplates.GENERAL_ITEM,"STANDEES",null),new Scope(WorkflowTemplates.GENERAL_ITEM,"CERTIFICATES",null));
    private final WorkflowConfigurationRepository repo;private final TransactionTemplate tx;
    private final WorkflowConfigurationCompiler compiler=new WorkflowConfigurationCompiler();
    public ShippedWorkflowRevisionSeeder(WorkflowConfigurationRepository repo,TransactionTemplate tx){this.repo=repo;this.tx=tx;}
    @Override public void run(ApplicationArguments args){seed();}
    public void seed(){for(var scope:SCOPES)tx.executeWithoutResult(x->ship(scope));}
    /** The same on every instance, so the creation receipt makes the draft idempotent. */
    public static UUID draftId(Scope scope){return UUID.nameUUIDFromBytes((RELEASE+"|"+scope.lockKey()).getBytes(StandardCharsets.UTF_8));}
    private void ship(Scope scope){
        repo.startupOwner();repo.lockScope(scope);
        UUID id=draftId(scope);var current=repo.assigned(scope,null);
        if(current.isPresent()){
            var assigned=current.get();
            if(!id.equals(assigned.workflowId())||assigned.publishedBy()!=SYSTEM_ACTOR)
                log.info("Quotation stage not shipped for {}: an operator-published workflow is assigned",label(scope));
            return;
        }
        var draft=repo.createOnce(id,scope,compiler.seed(scope),Protection.FULL,SYSTEM_ACTOR,requestHash(scope));
        var published=repo.publish(draft.id(),draft.draftVersion(),null,SYSTEM_ACTOR,compiler);
        log.info("Quotation stage shipped for {}: revision {}",label(scope),published.id());
    }
    private static String requestHash(Scope scope){
        var request=new LinkedHashMap<String,Object>();request.put("release",RELEASE);request.put("scope",scope);
        return WorkflowConfigurationCompiler.fingerprint(request);
    }
    private static String label(Scope scope){return scope.definitionId()+"/"+scope.categoryCode()+"/"+scope.variant();}
}
