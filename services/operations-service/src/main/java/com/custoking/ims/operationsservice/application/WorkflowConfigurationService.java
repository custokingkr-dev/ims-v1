package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.*;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import com.custoking.ims.operationsservice.infrastructure.CatalogOrderGateway;
import com.custoking.ims.operationsservice.persistence.WorkflowConfigurationRepository;
import com.custoking.ims.operationsservice.security.TenantContext;
import com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;

/** Setup authority and peer preflight surround owner-local transactions; publishing never calls a peer under a lock. */
@Service
public class WorkflowConfigurationService {
    private final WorkflowConfigurationRepository repo;private final CatalogOrderGateway catalog;private final TransactionTemplate tx;
    private final WorkflowConfigurationCompiler compiler=new WorkflowConfigurationCompiler();
    public WorkflowConfigurationService(WorkflowConfigurationRepository repo,CatalogOrderGateway catalog,TransactionTemplate tx){this.repo=repo;this.catalog=catalog;this.tx=tx;}
    public Palette palette(Scope scope,Protection protection){
        OrderWorkflowAccess.requireSetup();var policy=new WorkflowConfigurationPolicy();var seed=compiler.seed(scope,protection);
        return new Palette(scope,compiler.seed(scope).stages(),policy.required(scope,protection,seed.stages()).stream().map(code->"sys:"+code).toList(),List.of("ASSIGNED_OPERATOR","OPERATOR_SUPERADMIN","SUPERADMIN"),30,50,100);
    }
    public List<DraftView> list(Scope s){OrderWorkflowAccess.requireSetup();return tx.execute(x->repo.list(s));}
    public DraftView get(UUID id){OrderWorkflowAccess.requireSetup();return tx.execute(x->repo.get(id,false));}
    public DraftView create(Scope s,String name,UUID copyRevisionId,boolean minimum){
        return create(s,name,copyRevisionId,minimum,UUID.randomUUID());
    }
    public DraftView create(Scope s,String name,UUID copyRevisionId,boolean minimum,UUID operationId){
        OrderWorkflowAccess.requireSetup();if(operationId==null)throw WorkflowConfigurationModel.bad("Creation operation ID is required");
        var request=new LinkedHashMap<String,Object>();request.put("scope",s);request.put("name",name);request.put("copyRevisionId",copyRevisionId);request.put("minimum",minimum);String hash=WorkflowConfigurationCompiler.fingerprint(request);
        var existing=tx.execute(x->repo.creation(operationId,actor(),hash));if(existing!=null)return existing;
        OrderWorkflowAccess.requireSetup();var capability=capability(s);Protection protection=Protection.FULL;
        if(minimum){if(capability.workflowDefinition()!=null || !new WorkflowConfigurationPolicy().minimumAllowed(s))throw WorkflowConfigurationModel.bad("Minimum workflow is available only for an unconfigured generic category");protection=Protection.MINIMUM;}
        Document document=compiler.seed(s,protection);
        if(copyRevisionId!=null){var source=tx.execute(x->repo.revision(copyRevisionId));if(!source.scope().definitionId().equals(s.definitionId()))throw WorkflowConfigurationModel.bad("Copy a workflow of the same domain family");
            if(source.protection()==Protection.MINIMUM){
                if(!new WorkflowConfigurationPolicy().minimumAllowed(s)||capability.workflowDefinition()!=null&&!source.scope().equals(s))throw WorkflowConfigurationModel.bad("A minimum revision can be copied within its existing scope or to an eligible unconfigured category");
                protection=Protection.MINIMUM;
            }
            document=source.compiled().document();
            // A copy into a category not priced by quotation leaves the Quotation & Billing stage behind and keeps the rest;
            // otherwise the compiler would refuse the whole copy before the operator could remove it.
            if(!WorkflowConfigurationPolicy.quotationStageAllowed(s))document=new Document(document.name(),document.introMessage(),
                    document.stages().stream().filter(stage->!stage.key().equals("sys:"+WorkflowConfigurationPolicy.QUOTATION_STAGE)).toList());}
        if(name!=null)document=new Document(name,document.introMessage(),document.stages());
        var valid=compiler.compile(s,document,protection);var chosen=protection;
        return tx.execute(x->repo.createOnce(operationId,s,valid.document(),chosen,actor(),hash));
    }
    public DraftView save(UUID id,long version,Document d){OrderWorkflowAccess.requireSetup();return tx.execute(x->repo.save(id,version,d,actor()));}
    public Compiled preview(UUID id,Document d){OrderWorkflowAccess.requireSetup();return tx.execute(x->{var draft=repo.get(id,false);return compiler.compile(draft.scope(),d==null?draft.document():d,draft.protection());});}
    public List<RevisionView> versions(UUID id){OrderWorkflowAccess.requireSetup();return tx.execute(x->{repo.get(id,false);return repo.versions(id);});}
    public RevisionView revision(UUID id){OrderWorkflowAccess.requireSetup();return tx.execute(x->repo.revision(id));}
    public List<TimingRevision> timingRevisions(Scope scope){OrderWorkflowAccess.requireSetup();return tx.execute(x->repo.timingRevisions(scope));}
    public TimingProfile timingProfile(Scope scope,UUID revision,Long school){OrderWorkflowAccess.requireSetup();return tx.execute(x->timingProfileInTransaction(scope,revision,school));}
    private TimingProfile timingProfileInTransaction(Scope scope,UUID id,Long school){
        if(school!=null&&school<=0)throw WorkflowConfigurationModel.bad("Choose a school");
        var revision=repo.revision(id);var timing=repo.timings();timing.ensure(scope,revision,actor());long version=timing.readVersion(scope,revision);
        var slots=timing.slots(scope,revision,school);var byStep=new HashMap<Integer,com.custoking.ims.operationsservice.persistence.WorkflowTimingRepository.Slot>();var defaults=new HashMap<Integer,Optional<Sla>>();
        slots.forEach(slot->{byStep.put(slot.step(),slot);defaults.put(slot.step(),slot.defaultSla());});
        var stages=revision.compiled().template().pathFor(!Boolean.FALSE.equals(scope.customised())).stream().map(step->{var slot=byStep.get(step.order());return new TimingStage(revision.compiled().stageKeys().get(step.order()),step.order(),step.code(),step.title(),slot.defaultSla().orElse(null),slot.overridden(),slot.override().orElse(null),slot.effective().orElse(null));}).toList();
        var choice=repo.timingRevisions(scope).stream().filter(r->r.revisionId().equals(id)).findFirst().orElse(new TimingRevision(id,revision.compiled().document().name(),revision.revisionNumber(),revision.builtin(),false,false,0));
        return new TimingProfile(scope,choice,version,school,revision.compiled().template().withDefaultSlas(defaults),stages);
    }
    public TimingProfile setTimingDefault(Scope scope,UUID revision,String key,long expected,Sla sla,Long school){
        OrderWorkflowAccess.requireSetup();return tx.execute(x->{var target=repo.revision(revision);repo.timings().setDefault(scope,target,key,expected,sla,actor());return timingProfileInTransaction(scope,revision,school);});
    }
    public TimingProfile setTimingSchool(Scope scope,UUID revision,long school,String key,long expected,Sla sla){
        OrderWorkflowAccess.requireSetup();return tx.execute(x->{var target=repo.revision(revision);repo.timings().setSchool(scope,target,school,key,expected,sla,actor());return timingProfileInTransaction(scope,revision,school);});
    }
    public TimingProfile clearTimingSchool(Scope scope,UUID revision,long school,String key,long expected){
        OrderWorkflowAccess.requireSetup();return tx.execute(x->{var target=repo.revision(revision);repo.timings().clearSchool(scope,target,school,key,expected,actor());return timingProfileInTransaction(scope,revision,school);});
    }
    public RevisionView publish(UUID id,long expected,UUID assignment){
        OrderWorkflowAccess.requireSetup();
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Publication peer preflight requires no ambient transaction");
        var draft=tx.execute(x->repo.get(id,false));var capability=capability(draft.scope());
        String identity=tx.execute(x->repo.databaseIdentity());
        if(capability.protocolVersion()!=1 || !Objects.equals(identity,capability.databaseIdentity()))throw unavailable("Catalogue placement protocol is unavailable or uses a different database");
        return tx.execute(x->repo.publish(id,expected,assignment,actor(),compiler));
    }
    private CatalogOrderGateway.WorkflowCapability capability(Scope scope){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Catalogue preflight requires no ambient transaction");
        CatalogOrderGateway.WorkflowCapability result;
        try{result=catalog.workflowConfiguration(scope.categoryCode());}catch(IllegalStateException e){throw unavailable("Catalogue workflow capability is unavailable; retry after it recovers");}
        if(result==null || !scope.categoryCode().equals(result.categoryCode()))throw unavailable("Invalid catalogue workflow capability");
        if(result.workflowDefinition()!=null && !result.workflowDefinition().equals(scope.definitionId()))throw WorkflowConfigurationRepository.conflict("Catalogue category now uses a different workflow family");
        return result;
    }
    private static long actor(){return TenantContext.get().userId();}
    private static ResponseStatusException unavailable(String message){return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,message);}
}
