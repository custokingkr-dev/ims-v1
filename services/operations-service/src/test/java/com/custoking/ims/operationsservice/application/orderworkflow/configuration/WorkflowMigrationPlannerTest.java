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

    @Test void migrationComparesBlockDrivenCapabilitiesEvenForEarlierPublishedDocuments(){
        var compiled=base();var old=compiled.document().stages().getFirst();var blocks=new ArrayList<>(old.spec().blocks());blocks.add(BlockSpec.of(BlockType.DESIGN_FILES));
        var forged=controls(old,blocks,old.spec().gates());var document=replace(compiled.document(),old,forged);
        var template=new WorkflowTemplate(compiled.template().definitionId(),compiled.template().title(),compiled.template().introMessage(),document.stages().stream().map(Stage::spec).toList());
        var earlier=new Compiled(document,template,compiled.stageKeys(),compiled.ruleHashes());
        var result=planner.plan(source(compiled,1,Map.of(),Set.of(),Set.of()),scope,target,earlier);
        assertTrue(result.blockers().contains("EXTERNAL_CAPABILITY_CHANGED"));
    }

    @Test void savedBillBookCommentsCannotMoveToADifferentCheckAndCompatibleMovesKeepTheirMeaning(){
        var bb=new Scope(WorkflowTemplates.BILL_BOOK,"BILLBOOKS",null);var base=compiler.compile(bb,compiler.seed(bb));var old=byCode(base.document(),"PRODUCTION_FOLLOW_UP");var name=old.checklistOrder().getFirst();
        var fields=old.spec().blocks().stream().filter(block->block.type()==BlockType.CHECKLIST&&name.equals(block.checklist())).findFirst().orElseThrow().fields();
        var saved=Map.<String,Object>of(fields.get(0),"Paper ready",fields.get(1),"Printing planned",name,List.of(0));
        var raw=source(base,old.spec().order(),Map.of(old.spec().order(),saved),Set.of(),Set.of());var source=new Source(bb,raw.status(),raw.revisionId(),raw.compiled(),raw.rows(),raw.callbackStageKeys(),raw.validApprovalKeys());
        var document=replace(base.document(),old,movedChecklist(old,name,false));var template=new WorkflowTemplate(bb.definitionId(),base.template().title(),base.template().introMessage(),document.stages().stream().map(Stage::spec).toList());
        var unsafe=new Compiled(document,template,base.stageKeys(),base.ruleHashes());var rejected=planner.plan(source,bb,target,unsafe);
        assertTrue(rejected.blockers().stream().anyMatch(reason->reason.startsWith("SAVED_CHECKLIST_COMMENT_INCOMPATIBLE")));
        var safe=compiler.compile(bb,replace(base.document(),old,movedChecklist(old,name,true)));var moved=planner.plan(source,bb,target,safe);
        assertTrue(moved.blockers().isEmpty(),moved.blockers().toString());var row=moved.stages().stream().filter(stage->stage.stageKey().equals(old.key())).findFirst().orElseThrow().row();
        assertEquals("Paper ready",row.data().get(fields.get(0)));assertEquals("Printing planned",row.data().get(fields.get(1)));assertEquals(List.of(1),row.data().get(name));
        var allChecked=new LinkedHashMap<>(saved);allChecked.put(name,List.of(0,1,2,3));var done=source(base,old.spec().order()+1,Map.of(old.spec().order(),allChecked),Set.of(),Set.of());
        var completed=new Source(bb,done.status(),done.revisionId(),done.compiled(),done.rows(),done.callbackStageKeys(),done.validApprovalKeys());
        var retained=planner.plan(completed,bb,target,safe);assertTrue(retained.blockers().isEmpty(),retained.blockers().toString());
    }

    @Test void aSavedChoiceCannotAcquireAnotherLabelWhenAnOpenOrderMigrates(){
        var document=base().document();var extra=compiler.newStage("Manual decision",Phase.PRODUCTION);String field="field"+UUID.randomUUID().toString().replace("-","");
        var choice=new FieldSpec(FieldKind.CHOICE,"Decision",null,null,null,List.of(List.of("accepted","Approved"),List.of("pending","Pending")),false);
        extra=new Stage(extra.key(),change(extra.spec(),extra.spec().title(),Map.of(field,choice),Map.of(),List.of()),List.of(field),List.of(),Map.of(),List.of(),null);
        var stages=new ArrayList<>(document.stages());stages.add(5,extra);var before=compiler.compile(scope,stages(document,stages));var old=before.document().stages().get(5);
        var renamed=new FieldSpec(choice.kind(),choice.label(),choice.placeholder(),choice.min(),choice.max(),List.of(List.of("accepted","Rejected"),List.of("pending","Pending")),false);
        var next=spec(old,change(old.spec(),old.spec().title(),Map.of(field,renamed),old.spec().checklists(),old.spec().gates()));
        var selected=source(before,6,Map.of(6,Map.of(field,"accepted")),Set.of(),Set.of());
        assertTrue(plan(selected,replace(before.document(),old,next)).blockers().stream().anyMatch(reason->reason.startsWith("SAVED_CHOICE_MEANING_CHANGED")));
        var empty=source(before,6,Map.of(),Set.of(),Set.of());assertTrue(plan(empty,replace(before.document(),old,next)).blockers().isEmpty());
        var other=source(before,6,Map.of(6,Map.of(field,"pending")),Set.of(),Set.of());assertTrue(plan(other,replace(before.document(),old,next)).blockers().isEmpty());
    }

    @Test void addedQuotationStageIsNotAnExternalCapabilityChange(){
        var fliers=new Scope(WorkflowTemplates.FLIER,"FLIERS",null);var builtin=compiler.bootstrap(fliers,false);var shipped=compiler.compile(fliers,compiler.seed(fliers));
        for(int active:List.of(1,2)){
            var raw=source(builtin,active,Map.of(),Set.of(),Set.of());var order=new Source(fliers,raw.status(),raw.revisionId(),raw.compiled(),raw.rows(),Set.of(),Set.of());
            var plan=planner.plan(order,fliers,target,shipped);
            assertTrue(plan.blockers().isEmpty(),"active "+active+": "+plan.blockers());assertEquals(builtin.stageKeys().get(active),plan.activeStageKey());
            assertTrue(plan.changes().stream().anyMatch(c->c.stageKey().equals("sys:QUOTATION_BILLING")&&c.kind().equals("ADDED")&&c.toStep()==3),plan.changes().toString());
            var added=plan.stages().stream().filter(s->s.stageKey().equals("sys:QUOTATION_BILLING")).findFirst().orElseThrow();
            assertEquals("LOCKED",added.row().status());assertNull(added.fromStep());
        }
        // An order already past Designing Activity would skip the stage, so the existing prefix rule refuses it.
        var raw=source(builtin,3,Map.of(),Set.of(),Set.of());var past=new Source(fliers,raw.status(),raw.revisionId(),raw.compiled(),raw.rows(),Set.of(),Set.of());
        var refused=planner.plan(past,fliers,target,shipped).blockers();
        assertTrue(refused.stream().anyMatch(b->b.startsWith("COMPLETED_PREFIX")),refused.toString());assertFalse(refused.contains("EXTERNAL_CAPABILITY_CHANGED"),refused.toString());
    }

}
