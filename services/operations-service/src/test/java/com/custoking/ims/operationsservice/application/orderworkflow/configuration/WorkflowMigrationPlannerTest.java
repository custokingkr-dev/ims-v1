package com.custoking.ims.operationsservice.application.orderworkflow.configuration;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowMigrationPlanner.*;
import com.custoking.ims.operationsservice.application.orderworkflow.template.*;
import com.custoking.ims.operationsservice.persistence.OrderWorkflowRepository.StepRow;
import org.junit.jupiter.api.Test;
import java.time.OffsetDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationCompilerTest.*;

class WorkflowMigrationPlannerTest {
    final WorkflowConfigurationCompiler compiler=new WorkflowConfigurationCompiler();
    final WorkflowMigrationPlanner planner=new WorkflowMigrationPlanner();
    final Scope scope=new Scope(WorkflowTemplates.GENERAL_ITEM,"BELTS",null);
    final UUID original=UUID.randomUUID(),target=UUID.randomUUID();
    final OffsetDateTime started=OffsetDateTime.parse("2026-12-14T04:00:00Z"),due=started.plusHours(9);
    Compiled base(){return compiler.compile(scope,compiler.seed(scope));}
    Source source(Compiled compiled,int active,Map<Integer,Map<String,Object>> data,Set<String> callbacks,Set<String> approvals){
        var rows=compiled.template().steps().stream().map(s->new StepRow(s.order(),s.order()<active?"COMPLETED":s.order()==active?"ACTIVE":"LOCKED",42L,started,s.order()<=active?started:null,s.order()==active?due:null,s.order()<active?started:null,s.order()<active?42L:null,data.getOrDefault(s.order(),Map.of()),started,42L,7)).toList();
        return new Source(scope,"IN_PROGRESS",original,compiled,rows,callbacks,approvals);
    }
    Plan plan(Source source,Document doc){return planner.plan(source,scope,target,compiler.compile(scope,doc));}
    @Test void futureInsertionPreservesActiveIdentityAssignmentAndExactDates(){
        var compiled=base();var doc=compiled.document();var all=new ArrayList<>(doc.stages());var extra=compiler.newStage("Pack cartons",Phase.PRODUCTION);all.add(6,extra);
        var plan=plan(source(compiled,5,Map.of(),Set.of(),Set.of()),stages(doc,all));assertTrue(plan.blockers().isEmpty(),plan.blockers().toString());
        var current=plan.stages().stream().filter(s->s.row().status().equals("ACTIVE")).findFirst().orElseThrow();
        assertEquals(compiled.stageKeys().get(5),current.stageKey());assertEquals(42L,current.row().assigneeUserId());assertEquals(started,current.row().startedAt());assertEquals(due,current.row().dueAt());
        assertTrue(plan.changes().stream().anyMatch(c->c.stageKey().equals(extra.key())&&c.kind().equals("ADDED")));
    }
    @Test void unchangedOriginalBootstrapCanMigrateWithoutChangingCompletedMeaning(){
        var compiled=compiler.bootstrap(scope,false);var plan=plan(source(compiled,5,Map.of(),Set.of(),Set.of()),compiled.document());assertTrue(plan.blockers().isEmpty(),plan.blockers().toString());
    }
    @Test void removingActiveOrInsertingBeforeCompletedPrefixIsBlocked(){
        var compiled=base();var doc=compiled.document();var active=byCode(doc,"PRE_PRINT_QUALITY_CHECK");
        var all=new ArrayList<>(doc.stages());all.remove(active);assertTrue(plan(source(compiled,active.spec().order(),Map.of(),Set.of(),Set.of()),stages(doc,all)).blockers().stream().anyMatch(b->b.startsWith("ACTIVE_REMOVED")));
        all=new ArrayList<>(doc.stages());all.add(1,compiler.newStage("Extra intake",Phase.INTAKE));
        assertTrue(plan(source(compiled,5,Map.of(),Set.of(),Set.of()),stages(doc,all)).blockers().stream().anyMatch(b->b.startsWith("COMPLETED_PREFIX")));
    }
    @Test void completedTitleChangeAndSavedTypeChangeAreBlocked(){
        var compiled=base();var doc=compiled.document();var first=doc.stages().getFirst();
        var renamed=spec(first,change(first.spec(),"Different intake",first.spec().fields(),first.spec().checklists(),first.spec().gates()));
        assertTrue(plan(source(compiled,2,Map.of(),Set.of(),Set.of()),replace(doc,first,renamed)).blockers().stream().anyMatch(b->b.startsWith("COMPLETED_CHANGED")));
        var custom=compiler.newStage("Manual",Phase.PRODUCTION);String field="field"+UUID.randomUUID().toString().replace("-","");
        var fields=Map.of(field,new FieldSpec(FieldKind.TEXT,"Batch",null,null,100L,null,false));custom=new Stage(custom.key(),change(custom.spec(),"Manual",fields,Map.of(),List.of()),List.of(field),List.of(),Map.of(),List.of(),null);
        var all=new ArrayList<>(doc.stages());all.add(5,custom);var with=compiler.compile(scope,stages(doc,all));var old=with.document().stages().get(5);
        var changed=spec(old,change(old.spec(),"Manual",Map.of(field,new FieldSpec(FieldKind.WHOLE,"Batch",null,0L,100L,null,false)),Map.of(),List.of()));
        assertTrue(plan(source(with,6,Map.of(6,Map.of(field,"ABC")),Set.of(),Set.of()),replace(with.document(),old,changed)).blockers().stream().anyMatch(b->b.startsWith("SAVED_FIELD_INCOMPATIBLE")));
    }
    @Test void checklistTicksFollowStableIdentityAndUnchangedLabel(){
        var compiled=base();var doc=compiled.document();var old=byCode(doc,"PRE_PRINT_QUALITY_CHECK");String list=old.checklistOrder().getFirst();var check=old.spec().checklists().get(list);var labels=new ArrayList<>(check.items());Collections.swap(labels,0,1);var ids=new ArrayList<>(old.checklistItemKeys().get(list));Collections.swap(ids,0,1);
        var lists=new LinkedHashMap<>(old.spec().checklists());lists.put(list,new ChecklistSpec(labels,check.signOffItem(),check.source()));var keys=new LinkedHashMap<>(old.checklistItemKeys());keys.put(list,ids);
        var next=new Stage(old.key(),change(old.spec(),old.spec().title(),old.spec().fields(),lists,old.spec().gates()),old.fieldOrder(),old.checklistOrder(),keys,old.requiredFields(),old.approval());
        var result=plan(source(compiled,old.spec().order(),Map.of(old.spec().order(),Map.of(list,List.of(0))),Set.of(),Set.of()),replace(doc,old,next));
        assertTrue(result.blockers().isEmpty(),result.blockers().toString());assertEquals(List.of(1),result.stages().stream().filter(s->s.stageKey().equals(old.key())).findFirst().orElseThrow().row().data().get(list));
        labels.set(1,"Changed meaning");lists.put(list,new ChecklistSpec(labels,check.signOffItem(),check.source()));
        var edited=new Stage(old.key(),change(old.spec(),old.spec().title(),old.spec().fields(),lists,old.spec().gates()),old.fieldOrder(),old.checklistOrder(),keys,old.requiredFields(),old.approval());
        var changed=plan(source(compiled,old.spec().order(),Map.of(old.spec().order(),Map.of(list,List.of(0))),Set.of(),Set.of()),replace(doc,old,edited));
        assertEquals(List.of(),changed.stages().stream().filter(s->s.stageKey().equals(old.key())).findFirst().orElseThrow().row().data().get(list));
    }
    @Test void currentNewRequiredFieldStaysUnmetAndChangedApprovalIsInvalidated(){
        var compiled=base();var doc=compiled.document();var old=byCode(doc,"PRE_PRINT_QUALITY_CHECK");String field="field"+UUID.randomUUID().toString().replace("-","");var fields=new LinkedHashMap<>(old.spec().fields());fields.put(field,new FieldSpec(FieldKind.TEXT,"Batch",null,null,100L,null,false));var order=new ArrayList<>(old.fieldOrder());order.add(field);
        var changed=new Stage(old.key(),change(old.spec(),old.spec().title(),fields,old.spec().checklists(),old.spec().gates()),order,old.checklistOrder(),old.checklistItemKeys(),List.of(field),new ApprovalRule("OPERATOR_SUPERADMIN",true));
        var result=plan(source(compiled,old.spec().order(),Map.of(old.spec().order(),Map.of("signOff",Map.of("by",42,"at",started.toString()))),Set.of(),Set.of()),replace(doc,old,changed));
        assertTrue(result.blockers().isEmpty(),result.blockers().toString());var stage=result.stages().stream().filter(s->s.stageKey().equals(old.key())).findFirst().orElseThrow();assertTrue(stage.approvalInvalidated());assertFalse(stage.row().data().containsKey("signOff"));assertTrue(stage.unmetRequirements().contains(field));
    }
    @Test void removedCallbackAndClosedOrWrongScopeOrdersAreBlocked(){
        var compiled=base();var doc=compiled.document();var old=byCode(doc,"PRE_PRINT_QUALITY_CHECK");var all=new ArrayList<>(doc.stages());all.remove(old);
        assertTrue(plan(source(compiled,5,Map.of(),Set.of(old.key()),Set.of()),stages(doc,all)).blockers().stream().anyMatch(b->b.startsWith("CALLBACK_ORPHAN")));
        var src=source(compiled,5,Map.of(),Set.of(),Set.of());var closed=new Source(scope,"COMPLETED",original,compiled,src.rows(),Set.of(),Set.of());assertTrue(plan(closed,doc).blockers().contains("ORDER_CLOSED"));
        assertTrue(planner.plan(src,new Scope(WorkflowTemplates.GENERAL_ITEM,"TIES",null),target,compiled).blockers().contains("SCOPE_MISMATCH"));
    }
    @Test void removingSavedCompletionDateIsBlockedAndRemovedDataRemainsInSource(){
        var compiled=base();var doc=compiled.document();var old=byCode(doc,"PRODUCTION_FOLLOW_UP");var all=new ArrayList<>(doc.stages());all.remove(old);
        var src=source(compiled,5,Map.of(old.spec().order(),Map.of("revisedCompletion","2026-12-19")),Set.of(),Set.of());
        var result=plan(src,stages(doc,all));assertTrue(result.blockers().contains("COMPLETION_DATE_CHANGED"));assertEquals("2026-12-19",src.rows().stream().filter(r->r.stepOrder()==old.spec().order()).findFirst().orElseThrow().data().get("revisedCompletion"));
    }
    @Test void droppingPreviouslyApprovedLegacyContentInvalidatesCurrentAndBlocksCompletedApproval(){
        var compiled=base();var doc=compiled.document();var old=byCode(doc,"PRE_PRINT_QUALITY_CHECK");
        var approved=new Stage(old.key(),old.spec(),old.fieldOrder(),old.checklistOrder(),old.checklistItemKeys(),old.requiredFields(),new ApprovalRule("OPERATOR_SUPERADMIN",false));
        var with=compiler.compile(scope,replace(doc,old,approved));int position=old.spec().order();
        var saved=Map.<String,Object>of("legacyApprovedValue","must not silently disappear","signOff",Map.of("by",42,"at",started.toString()));
        var current=plan(source(with,position,Map.of(position,saved),Set.of(),Set.of(old.key())),with.document());
        var row=current.stages().stream().filter(stage->stage.stageKey().equals(old.key())).findFirst().orElseThrow();
        assertTrue(row.approvalInvalidated());assertFalse(row.approvalRetained());assertFalse(row.row().data().containsKey("signOff"));
        var completed=plan(source(with,position+1,Map.of(position,saved),Set.of(),Set.of(old.key())),with.document());
        assertTrue(completed.blockers().stream().anyMatch(reason->reason.startsWith("COMPLETED_APPROVAL_UNVERIFIED")));
    }

}
