package com.custoking.ims.operationsservice.application.orderworkflow.configuration;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import com.custoking.ims.operationsservice.application.orderworkflow.template.*;
import com.custoking.ims.operationsservice.application.orderworkflow.timing.WorkflowTimingScope;
import com.custoking.ims.operationsservice.persistence.*;
import com.custoking.ims.operationsservice.persistence.OrderWorkflowRepository.TrackerRow;
import com.custoking.ims.operationsservice.persistence.WorkflowTimingRepository.Slot;
import org.springframework.stereotype.Component;
import java.time.OffsetDateTime;
import java.util.*;

/** Requires an owner transaction and the order lock for an existing order. Bootstrap pinning changes metadata only. */
@Component
public class WorkflowRuntimeResolver {
    private final WorkflowConfigurationRepository configs;private final OrderWorkflowRepository orders;
    public WorkflowRuntimeResolver(WorkflowConfigurationRepository configs,OrderWorkflowRepository orders){this.configs=configs;this.orders=orders;}
    public record Resolution(RevisionView revision,Scope scope,UUID initialRevisionId) {
        public WorkflowTemplate template(){return revision.compiled().template();}
        public String physicalDefinitionId(){return revision.physicalDefinitionId();}
        public boolean configured(){return !revision.builtin();}
    }
    public Resolution forPlacement(Scope scope,OffsetDateTime placed){
        var revision=configs.assigned(scope,placed).orElseGet(()->configs.revision(WorkflowConfigurationPolicy.bootstrapSeed(scope,false).id()));
        return new Resolution(revision,scope,revision.id());
    }
    public Resolution resolve(TrackerRow tracker){
        orders.configurationAware();var link=orders.runtimeLink(tracker.instanceId(),true);
        Scope scope=scope(tracker);
        if(link.revisionId()==null){
            boolean legacy=WorkflowTemplates.NOTEBOOK.equals(tracker.definitionId())&&!tracker.customised()
                    &&orders.steps(tracker.instanceId()).stream().anyMatch(s->s.stepOrder()>=6&&s.stepOrder()<=9);
            var seed=WorkflowConfigurationPolicy.bootstrapSeed(scope,legacy);orders.pinRuntime(tracker.instanceId(),seed.id());
            link=orders.runtimeLink(tracker.instanceId(),false);
        }
        return new Resolution(configs.revision(link.revisionId()),scope,link.initialRevisionId());
    }
    public WorkflowTemplate templateForStatus(UUID revisionId,Scope scope,boolean legacy){
        return configs.revision(revisionId==null?WorkflowConfigurationPolicy.bootstrapSeed(scope,legacy).id():revisionId).compiled().template();
    }
    public List<Slot> slots(Resolution resolution,long school){
        if(!resolution.configured())return orders.timings().slots(new WorkflowTimingScope(resolution.scope().definitionId(),resolution.scope().categoryCode(),resolution.scope().customised()),school);
        orders.configurationTimingsAware();
        return resolution.template().steps().stream().map(s->new Slot(s.order(),Optional.ofNullable(s.defaultSla()),false,Optional.empty())).toList();
    }
    public static Scope scope(TrackerRow t){return new Scope(t.definitionId(),t.categoryCode(),WorkflowTemplates.NOTEBOOK.equals(t.definitionId())?t.customised():null);}
}
