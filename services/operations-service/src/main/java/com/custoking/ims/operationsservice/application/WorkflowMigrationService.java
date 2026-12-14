package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.*;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowMigrationModel.*;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowMigrationPlanner.*;
import com.custoking.ims.operationsservice.application.orderworkflow.rules.StepDataRules;
import com.custoking.ims.operationsservice.application.orderworkflow.template.GateType;
import com.custoking.ims.operationsservice.infrastructure.CatalogOrderGateway;
import com.custoking.ims.operationsservice.persistence.*;
import com.custoking.ims.operationsservice.persistence.OrderWorkflowRepository.TrackerRow;
import com.custoking.ims.operationsservice.persistence.OrderWorkflowRepository.StepRow;
import com.custoking.ims.operationsservice.security.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.bad;
import static com.custoking.ims.operationsservice.persistence.WorkflowConfigurationRepository.*;

/** Explicit, bounded migration. Peer evidence is obtained before the owner transaction; no distributed atomicity is implied. */
@Service
public class WorkflowMigrationService {
    private final WorkflowMigrationRepository repo;private final WorkflowConfigurationRepository configs;private final OrderWorkflowRepository orders;
    private final WorkflowRuntimeResolver runtime;private final CatalogOrderGateway catalog;private final TrackerStatusOutbox statuses;private final TransactionTemplate tx;
    private final WorkflowMigrationPlanner planner=new WorkflowMigrationPlanner();private final OrderWorkflowAccess access;
    public WorkflowMigrationService(WorkflowMigrationRepository repo,WorkflowConfigurationRepository configs,OrderWorkflowRepository orders,
            WorkflowRuntimeResolver runtime,CatalogOrderGateway catalog,TrackerStatusOutbox statuses,TransactionTemplate tx){
        this.repo=repo;this.configs=configs;this.orders=orders;this.runtime=runtime;this.catalog=catalog;this.statuses=statuses;this.tx=tx;access=new OrderWorkflowAccess(orders);
    }
    public Candidates candidates(UUID target,int offset){OrderWorkflowAccess.requireSetup();if(offset<0)throw bad("Offset must not be negative");return tx.execute(x->{var revision=target(target);return repo.candidates(revision.scope(),target,offset);});}
    public Preview preview(UUID target,List<String> orderIds){
        OrderWorkflowAccess.requireSetup();var ids=selection(orderIds);var assets=evidence(ids);
        return tx.execute(x->{var revision=target(target);configs.lockScope(revision.scope());var result=new ArrayList<OrderPreview>();
            for(String id:ids)result.add(capture(id,revision,assets.get(id)).preview());
            var now=repo.now();var preview=new Preview(UUID.randomUUID(),target,revision.contentHash(),actor(),now,now.plusMinutes(15),result);repo.save(preview);return preview;
        });
    }
    public Receipt receipt(UUID id){OrderWorkflowAccess.requireSetup();return tx.execute(x->{configs.aware();repo.preview(id,actor());return repo.receipt(id,actor());});}
    public Receipt apply(UUID id){
        OrderWorkflowAccess.requireSetup();var preview=tx.execute(x->{configs.aware();return repo.preview(id,actor());});var existing=receipt(id);if(existing!=null)return existing;
        var assets=evidence(preview.orders().stream().map(OrderPreview::orderId).toList());
        var receipt=tx.execute(x->{var target=target(preview.targetRevisionId());configs.lockScope(target.scope());var done=repo.receipt(id,actor());if(done!=null)return done;
            if(repo.expired(id))throw conflict("Migration preview expired; refresh the preview");
            if(!preview.targetHash().equals(target.contentHash()))throw conflict("Target workflow changed; refresh the preview");
            var captured=new ArrayList<Captured>();for(var before:preview.orders()){
                var current=capture(before.orderId(),target,assets.get(before.orderId()));
                if(!before.fingerprint().equals(current.preview().fingerprint())||!current.preview().plan().blockers().isEmpty())throw conflict("Order "+before.orderId()+" changed or is blocked; refresh the migration preview");captured.add(current);
            }
            // Capturing can wait behind ordinary order edits. Consent must still be current once every lock is held.
            if(repo.expired(id))throw conflict("Migration preview expired; refresh the preview");
            var results=new ArrayList<OrderReceipt>();for(var item:captured){
                var t=item.tracker();var plan=rebind(item,target);var snapshot=repo.snapshot(t);
                repo.install(t,item.resolution().revision(),target,item.resolution().initialRevisionId(),plan,id,actor(),snapshot);
                long version=orders.bumpInstanceVersion(t.instanceId());
                int active=plan.stages().stream().filter(s->s.row().status().equals("ACTIVE")).findFirst().orElseThrow().row().stepOrder();
                orders.recordAction(t.instanceId(),t.schoolId(),active,"WORKFLOW_MIGRATED","{\"previewId\":\""+id+"\",\"sourceRevisionId\":\""+item.resolution().revision().id()+"\",\"targetRevisionId\":\""+target.id()+"\"}");
                String code=target.compiled().template().steps().stream().filter(s->s.order()==active).findFirst().orElseThrow().code();statuses.record(t.orderId(),t.schoolId(),code,version);
                results.add(new OrderReceipt(t.orderId(),t.instanceId(),item.resolution().revision().id(),target.id(),version,plan.stages().size(),item.preview().fingerprint(),WorkflowConfigurationCompiler.fingerprint(repo.snapshot(t))));
            }
            var result=new Receipt(id,actor(),repo.now(),results);repo.save(result);return result;
        });
        receipt.orders().forEach(order->statuses.attempt(order.orderId()));return receipt;
    }
    public List<History> history(String id){return tx.execute(x->{orders.configurationAware();var allowed=access.require(id,false);return repo.history(allowed.instanceId());});}
    private record Captured(TrackerRow tracker,WorkflowRuntimeResolver.Resolution resolution,List<StepRow> rows,OrderPreview preview) { }
    private record Evidence(String orderId,long schoolId,String status,String requiredByDate,List<Long> assetIds) { }
    private static final Set<String> CLOSED_CATALOGUE_STATES=Set.of("DRAFT","CANCELLED","DELIVERED","FULFILLED","REJECTED","RETURNED","COMPLETED","MISSING");
    private Captured capture(String id,RevisionView target,Evidence evidence){
        var assets=evidence.assetIds();
        orders.configurationAware();var tracker=orders.findByOrder(id,true).orElseThrow(WorkflowConfigurationRepository::missing);if(tracker.schoolId()!=evidence.schoolId()||!id.equals(evidence.orderId()))throw conflict("Catalogue order identity changed; refresh the preview");var resolved=runtime.inspect(tracker);var rows=orders.steps(tracker.instanceId());
        var callbacks=repo.callbacks(tracker.instanceId());var callbackKeys=new HashSet<String>();for(var call:callbacks){Object key=call.get("origin_stage_key");
            if(key instanceof String text)callbackKeys.add(text);else if(call.get("step_order") instanceof Number step){String fallback=resolved.revision().compiled().stageKeys().get(step.intValue());callbackKeys.add(fallback==null?"UNKNOWN_CALLBACK_STAGE":fallback);}}
        var approvals=validApprovals(tracker,resolved.revision(),rows,assets);
        var source=new Source(resolved.scope(),CLOSED_CATALOGUE_STATES.contains(evidence.status())?"CLOSED":tracker.instanceStatus(),resolved.revision().id(),resolved.revision().compiled(),rows,callbackKeys,approvals);
        var plan=planner.plan(source,target.scope(),target.id(),target.compiled());var facts=new LinkedHashMap<String,Object>();
        facts.put("snapshot",repo.snapshot(tracker));facts.put("sourceHash",resolved.revision().contentHash());facts.put("sourceRevision",resolved.revision().id());facts.put("targetHash",target.contentHash());
        facts.put("epoch",repo.epoch(tracker.instanceId()));facts.put("callbacks",callbacks);facts.put("assets",assets);
        facts.put("sourceTimings",configs.timings().slots(resolved.scope(),resolved.revision(),tracker.schoolId()));facts.put("sourceTimingVersion",configs.timings().versionIfPresent(resolved.scope(),resolved.revision()));
        facts.put("targetTimings",configs.timings().slots(target.scope(),target,tracker.schoolId()));facts.put("targetTimingVersion",configs.timings().version(target.scope(),target));facts.put("catalogueEvidence",evidence);
        var mappings=new ArrayList<CallbackMapping>();for(var call:callbacks){
            String key=call.get("origin_stage_key") instanceof String value?value:resolved.revision().compiled().stageKeys().get(((Number)call.get("step_order")).intValue());
            var before=resolved.revision().compiled().document().stages().stream().filter(stage->stage.key().equals(key)).findFirst().orElse(null);
            var after=target.compiled().document().stages().stream().filter(stage->stage.key().equals(key)).findFirst().orElse(null);
            mappings.add(new CallbackMapping(((Number)call.get("id")).longValue(),String.valueOf(call.get("contacted")),key,before==null?null:before.spec().order(),before==null?String.valueOf(call.get("origin_title")):before.spec().title(),after==null?null:after.spec().order(),after==null?null:after.spec().title(),call.get("next_follow_up_at")==null?null:call.get("next_follow_up_at").toString()));
        }
        var active=plan.stages().stream().filter(stage->stage.row().status().equals("ACTIVE")).findFirst().orElse(null);
        var activeSpec=active==null?null:target.compiled().template().steps().stream().filter(stage->stage.order()==active.row().stepOrder()).findFirst().orElse(null);
        var projection=activeSpec==null?null:new StatusProjection(target.scope().definitionId(),activeSpec.code(),activeSpec.title(),activeSpec.order(),plan.stages().size(),(int)plan.stages().stream().filter(stage->stage.row().status().equals("COMPLETED")).count());
        var preview=new OrderPreview(id,tracker.schoolId(),resolved.revision().id(),resolved.revision().compiled().document().name(),tracker.version(),WorkflowConfigurationCompiler.fingerprint(facts),assets,plan,mappings,projection);
        return new Captured(tracker,resolved,rows,preview);
    }
    private Set<String> validApprovals(TrackerRow tracker,RevisionView revision,List<StepRow> rows,List<Long> assets){
        var valid=new HashSet<String>();String cdr=cdr(rows);for(var row:rows){var spec=revision.compiled().template().steps().stream().filter(s->s.order()==row.stepOrder()).findFirst().orElseThrow();
            if(spec.signOff()==null||spec.signOff().approverRole()==null||StepDataRules.signOffOf(row.data()).isEmpty())continue;
            if(!spec.signOff().approverRole().equals(ConfiguredApprovalProof.text(row.data(),"approverRole"))||spec.signOff().commentRequired()&&blank(ConfiguredApprovalProof.text(row.data(),"comment")))continue;
            if(!row.status().equals("COMPLETED")&&spec.hasGate(GateType.DESIGN_FILES_PRESENT)&&!Objects.equals(assets,ConfiguredApprovalProof.assets(row.data())))continue;
            String key=revision.compiled().stageKeys().get(row.stepOrder()),rule=revision.compiled().ruleHashes().get(key);
            var facts=row.status().equals("COMPLETED")?WorkflowApprovalFingerprint.historical(tracker,revision.id(),key,rule,row.data()):WorkflowApprovalFingerprint.facts(tracker,revision.id(),key,rule,row.data(),cdr,assets,spec);
            if(facts.isEmpty())continue;String hash=WorkflowConfigurationCompiler.fingerprint(facts);
            if(ConfiguredApprovalProof.matches(row.data(),revision.id(),key,rule,hash))valid.add(key);
        }return valid;
    }
    private Plan rebind(Captured item,RevisionView target){
        var plan=item.preview().plan();var mapped=new ArrayList<MappedStage>();String cdr=cdr(plan.stages().stream().map(MappedStage::row).toList());
        for(var stage:plan.stages()){
            var row=stage.row();int position=row.stepOrder();var spec=target.compiled().template().steps().stream().filter(s->s.order()==position).findFirst().orElseThrow();
            if(stage.approvalRetained()&&spec.signOff()!=null&&spec.signOff().approverRole()!=null){
                String rule=target.compiled().ruleHashes().get(stage.stageKey());boolean usesAssets=spec.hasGate(GateType.DESIGN_FILES_PRESENT);var assets=usesAssets?(row.status().equals("COMPLETED")?ConfiguredApprovalProof.assets(row.data()):item.preview().assetIds()):null;
                var evidence=row.status().equals("COMPLETED")?WorkflowApprovalFingerprint.rebind(ConfiguredApprovalProof.evidence(row.data()),target.id(),stage.stageKey(),rule,row.data()):WorkflowApprovalFingerprint.facts(item.tracker(),target.id(),stage.stageKey(),rule,row.data(),cdr,assets,spec);
                String hash=WorkflowConfigurationCompiler.fingerprint(evidence);
                var data=ConfiguredApprovalProof.attach(row.data(),target.id(),stage.stageKey(),rule,hash,spec.signOff().approverRole(),ConfiguredApprovalProof.text(row.data(),"comment"),assets,evidence);
                var proof=new LinkedHashMap<>(ConfiguredApprovalProof.record(data));proof.putIfAbsent("originRevisionId",item.resolution().revision().id().toString());proof.putIfAbsent("originRuleHash",ConfiguredApprovalProof.text(row.data(),"ruleHash"));
                data.put(StepDataRules.SIGN_OFF_KEY,proof);row=new StepRow(row.stepOrder(),row.status(),row.assigneeUserId(),row.assignedAt(),row.startedAt(),row.dueAt(),row.completedAt(),row.completedBy(),data,row.dataSavedAt(),row.dataSavedBy(),row.version());
            }
            mapped.add(new MappedStage(stage.stageKey(),stage.fromStep(),row,stage.approvalRetained(),stage.approvalInvalidated(),stage.unmetRequirements()));
        }return new Plan(plan.sourceRevisionId(),plan.targetRevisionId(),plan.activeStageKey(),mapped,plan.changes(),plan.blockers());
    }
    private Map<String,Evidence> evidence(List<String> ids){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Migration evidence preflight requires no ambient transaction");
        var result=new LinkedHashMap<String,Evidence>();for(String id:ids){
            record Need(long schoolId,boolean design) { }
            var need=tx.execute(x->{orders.configurationAware();var tracker=orders.findByOrder(id,false).orElseThrow(WorkflowConfigurationRepository::missing);return new Need(tracker.schoolId(),runtime.inspect(tracker).template().pathFor(tracker.customised()).stream().anyMatch(stage->stage.hasGate(GateType.DESIGN_FILES_PRESENT)));});
            try{
                var context=catalog.whatsappContext(id); // Existing signed operational read; no provider is contacted.
                if(context==null||!id.equals(context.orderId())||context.schoolId()!=need.schoolId()||context.status()==null||context.status().isBlank())throw new IllegalStateException("Invalid catalogue identity or state");
                var assets=need.design()&&!CLOSED_CATALOGUE_STATES.contains(context.status())?catalog.draftImages(id).stream().map(CatalogOrderGateway.DraftImage::id).distinct().sorted().toList():List.<Long>of();
                result.put(id,new Evidence(id,context.schoolId(),context.status(),context.requiredByDate(),assets));
            }catch(CatalogOrderGateway.OrderClosedException closed){result.put(id,new Evidence(id,need.schoolId(),"MISSING",null,List.of()));}
            catch(IllegalStateException unavailable){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Catalogue order evidence unavailable; retry the migration preview");}
        }return result;
    }
    private RevisionView target(UUID id){var target=configs.revision(id);if(target.builtin())throw bad("Choose a published configured workflow");return target;}
    private static List<String> selection(List<String> ids){
        if(ids==null||ids.isEmpty()||ids.size()>25||new HashSet<>(ids).size()!=ids.size()||ids.stream().anyMatch(s->s==null||s.isBlank()||s.length()>200))throw bad("Choose between 1 and 25 distinct orders");return ids.stream().sorted().toList();
    }
    private static String cdr(List<StepRow> rows){return rows.stream().sorted(Comparator.comparingInt(StepRow::stepOrder)).map(r->r.data().get("cdrLink")).filter(String.class::isInstance).map(String.class::cast).findFirst().orElse(null);}
    private static boolean blank(String value){return value==null||value.isBlank();}
    private static long actor(){return TenantContext.get().userId();}
}
