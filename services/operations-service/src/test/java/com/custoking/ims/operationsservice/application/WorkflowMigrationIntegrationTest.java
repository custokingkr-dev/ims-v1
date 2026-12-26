package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.*;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import com.custoking.ims.operationsservice.application.orderworkflow.template.*;
import com.custoking.ims.operationsservice.persistence.*;
import com.custoking.ims.operationsservice.security.TenantContext;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.custoking.ims.operationsservice.application.OrderWorkflowServiceIntegrationTest.*;
import static com.custoking.ims.operationsservice.application.WorkflowPinnedRuntimeIntegrationTest.*;

class WorkflowMigrationIntegrationTest {
    static WorkflowMigrationService migrations;
    static WorkflowMigrationRepository migrationRows;
    static com.custoking.ims.operationsservice.infrastructure.CatalogOrderGateway evidence;
    static final Map<String,String> CATALOG_STATES=new ConcurrentHashMap<>();
    static boolean contextDown=false;
    static final List<Boolean> CONTEXT_IN_TX=new CopyOnWriteArrayList<>();
    final WorkflowPinnedRuntimeIntegrationTest fixture=new WorkflowPinnedRuntimeIntegrationTest();
    final WorkflowConfigurationCompiler compiler=new WorkflowConfigurationCompiler();
    @BeforeAll static void start()throws Exception{
        WorkflowPinnedRuntimeIntegrationTest.start();var jdbc=JdbcClient.create(dataSource);migrationRows=new WorkflowMigrationRepository(jdbc,MAPPER,"workflow");
        evidence=new com.custoking.ims.operationsservice.infrastructure.CatalogOrderGateway(){
            public List<DraftImage> draftImages(String id){return catalog.draftImages(id);}
            public void pushStatus(String id,String state,long version,WorkflowStep step){catalog.pushStatus(id,state,version,step);}
            public WhatsappContext whatsappContext(String id){
                CONTEXT_IN_TX.add(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
                if(contextDown)throw new IllegalStateException("Context unavailable");
                return new WhatsappContext(id,7L,"Fixture school",null,null,CATALOG_STATES.getOrDefault(id,"PRODUCTION_PLANNING"));
            }
        };
        migrations=new WorkflowMigrationService(migrationRows,configs,orders,runtime,evidence,statuses,transactions);
    }
    @BeforeEach void reset(){fixture.prepare();CATALOG_STATES.clear();CONTEXT_IN_TX.clear();contextDown=false;}
    @AfterEach void clear(){fixture.clear();}
    @AfterAll static void stop(){WorkflowPinnedRuntimeIntegrationTest.stop();}
    RevisionView target(Scope s,UUID assigned){return target(s,assigned,null);}
    RevisionView target(Scope s,UUID assigned,Document source){
        asSetup();return transactions.execute(x->{var doc=source==null?compiler.seed(s):source;var stages=new ArrayList<>(doc.stages());stages.add(stages.size()-1,compiler.newStage("Pack cartons",Phase.PRODUCTION));
            var draft=configs.create(s,new Document(doc.name(),doc.introMessage(),stages),Protection.FULL,SUPER);return configs.publish(draft.id(),0,assigned,SUPER,compiler);});
    }
    String original(Scope s){return fixture.place(s,OffsetDateTime.now().minusDays(1));}
    String fingerprint(String id){return owner.sql("SELECT md5(to_jsonb(i)::text||to_jsonb(t)::text||(SELECT jsonb_agg(to_jsonb(s) ORDER BY step_order)::text FROM workflow.workflow_instance_steps s WHERE s.instance_id=i.id)) FROM workflow.workflow_instances i JOIN workflow.workflow_notebook_trackers t ON t.instance_id=i.id WHERE t.order_id=:id").param("id",id).query(String.class).single();}
    @Test void previewDoesNotPinOrMutateAndApplyPreservesActiveDataAndIdsWithAReceipt(){
        var s=fixture.scope();String id=original(s);var target=target(s,null);asSetup();
        long instance=owner.sql("SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id").param("id",id).query(Long.class).single();
        owner.sql("UPDATE workflow.workflow_instances SET workflow_revision_id=NULL,workflow_initial_revision_id=NULL WHERE id=:id").param("id",instance).update();
        String before=fingerprint(id);var active=step(service.view(id),1); // view may pin; reset before actual preview
        owner.sql("UPDATE workflow.workflow_instances SET workflow_revision_id=NULL,workflow_initial_revision_id=NULL WHERE id=:id").param("id",instance).update();before=fingerprint(id);
        var preview=migrations.preview(target.id(),List.of(id));assertEquals(before,fingerprint(id));assertTrue(preview.orders().getFirst().plan().blockers().isEmpty(),preview.orders().getFirst().plan().blockers().toString());
        var receipt=migrations.apply(preview.id());assertEquals(receipt,migrations.receipt(preview.id()));assertEquals(receipt,migrations.apply(preview.id()));
        var current=service.runtime(id);assertEquals(target.id(),current.revisionId());assertEquals(instance,receipt.orders().getFirst().instanceId());assertEquals(active.startedAt(),step(current.view(),1).startedAt());assertEquals(active.dueAt(),step(current.view(),1).dueAt());
        assertEquals(active.assigneeUserId(),step(current.view(),1).assigneeUserId());assertTrue(current.view().steps().stream().allMatch(st->st.version()>active.version()));
        assertEquals(1,migrations.history(id).size());assertEquals(0,owner.sql("SELECT count(*) FROM workflow.order_date_alerts").query(Integer.class).single());
        asOperator(OP_A,7L);WorkflowRevisionContext.set(preview.orders().getFirst().sourceRevisionId());assertEquals(409,status(()->service.saveStepData(id,1,Map.of("introChecks",List.of(0)),active.version())));
        WorkflowRevisionContext.set(target.id());assertEquals(409,status(()->service.saveStepData(id,1,Map.of("introChecks",List.of(0)),active.version())));
    }
    @Test void oneChangedOrderRollsBackTheWholeBatchAndFreshPreviewCanApply(){
        var s=fixture.scope();String first=original(s),second=original(s);var target=target(s,null);asSetup();var preview=migrations.preview(target.id(),List.of(first,second));String unchanged=fingerprint(first);
        service.addNote(second,"Order updated after preview",1);assertEquals(409,status(()->migrations.apply(preview.id())));assertEquals(unchanged,fingerprint(first));assertNull(migrations.receipt(preview.id()));
        var fresh=migrations.preview(target.id(),List.of(first,second));assertEquals(2,migrations.apply(fresh.id()).orders().size());
    }
    @Test void expiryActorAndTimingChangesRequireAFreshPreview(){
        var s=fixture.scope();String id=original(s);var target=target(s,null);asSetup();var preview=migrations.preview(target.id(),List.of(id));
        transactions.executeWithoutResult(x->configs.timings().setDefault(s,target,target.compiled().stageKeys().get(1),0,com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla.hours(23),SUPER));assertEquals(409,status(()->migrations.apply(preview.id())));
        var expired=migrations.preview(target.id(),List.of(id));owner.sql("UPDATE workflow.workflow_migration_previews SET created_at=now()-interval '1 hour',expires_at=now()-interval '1 minute' WHERE id=:id").param("id",expired.id()).update();assertEquals(409,status(()->migrations.apply(expired.id())));
        var owned=migrations.preview(target.id(),List.of(id));TenantContext.set(new TenantContext(SUPER+1,"other@x","OPERATOR_SUPERADMIN",null,null,Set.of("workflow:setup","notebook-tracker:read")));assertEquals(404,status(()->migrations.apply(owned.id())));
        asSuper();assertEquals(403,status(()->migrations.preview(target.id(),List.of(id))));asOperator(OP_A,7L);assertEquals(403,status(()->migrations.preview(target.id(),List.of(id))));
    }
    @Test void concurrentApplyReturnsTheSameReceiptAndArchivesOnlyOnce()throws Exception{
        var s=fixture.scope();String id=original(s);var target=target(s,null);asSetup();var preview=migrations.preview(target.id(),List.of(id));
        var pool=Executors.newFixedThreadPool(2);var go=new CountDownLatch(1);
        try{Callable<Object> apply=()->{asSetup();try{go.await();return migrations.apply(preview.id());}finally{TenantContext.clear();}};var one=pool.submit(apply);var two=pool.submit(apply);go.countDown();assertEquals(one.get(10,TimeUnit.SECONDS),two.get(10,TimeUnit.SECONDS));assertEquals(1,migrations.history(id).size());}
        finally{pool.shutdownNow();}
    }
    @Test void boundedSelectionRejectsDuplicatesAndMoreThanTwentyFive(){
        var s=fixture.scope();var target=target(s,null);asSetup();assertEquals(400,status(()->migrations.preview(target.id(),List.of())));assertEquals(400,status(()->migrations.preview(target.id(),List.of("A","A"))));assertEquals(400,status(()->migrations.preview(target.id(),java.util.stream.IntStream.range(0,26).mapToObj(i->"ORDER-"+i).toList())));
    }
    @Test void notesCallsAndActivitiesKeepTheirOriginalMeaningAfterReorderingAndRemoval(){
        var s=fixture.scope();String id=original(s);asSetup();
        // History left by a previous production attempt remains after an explicit reopen to intake.
        transactions.executeWithoutResult(x->{orders.configurationAware();var t=orders.findByOrder(id,false).orElseThrow();orders.addNote(t.instanceId(),t.schoolId(),SUPER,"Retained follow-up note",7,null);orders.addNote(t.instanceId(),t.schoolId(),SUPER,"Removed QC note",6,null);});
        var jdbc=JdbcClient.create(dataSource);var calls=new CallLogService(new CallLogRepository(jdbc,"workflow"),new VendorRepository(jdbc,"workflow"),new OrderWorkflowAccess(orders),new WorkflowRequestScope(jdbc),transactions,CLOCK,new StaffNames(ids->Map.of(),CLOCK));
        calls.log(id,new CallLogService.NewCall("SCHOOL","CALLBACK_REQUESTED","School contact",null,null,7,"Discuss date",OffsetDateTime.now().plusHours(1)));
        var doc=compiler.seed(s);var stages=new ArrayList<>(doc.stages());stages.removeIf(stage->stage.spec().code().equals("PRE_PRINT_QUALITY_CHECK"));var target=target(s,null,new Document(doc.name(),doc.introMessage(),stages));
        asSetup();var preview=migrations.preview(target.id(),List.of(id));assertTrue(preview.orders().getFirst().plan().blockers().isEmpty(),preview.orders().getFirst().plan().blockers().toString());
        var json=MAPPER.readTree(MAPPER.writeValueAsString(preview.orders().getFirst()));assertTrue(json.has("callbacks"),"Review must show callback mapping");assertEquals(7,json.get("callbacks").get(0).get("fromStep").asInt());assertEquals(6,json.get("callbacks").get(0).get("toStep").asInt());assertNotNull(json.get("callbacks").get(0).get("dueAt"));assertEquals(9,json.get("projection").get("totalSteps").asInt());assertEquals(1,json.get("projection").get("stepOrder").asInt());assertEquals(0,json.get("projection").get("completedSteps").asInt());
        migrations.apply(preview.id());
        var current=service.runtime(id).view();int follow=target.compiled().template().stepByCode("PRODUCTION_FOLLOW_UP").orElseThrow().order();
        assertTrue(step(current,follow).notes().stream().anyMatch(n->n.body().equals("Retained follow-up note")));assertTrue(step(current,6).notes().stream().noneMatch(n->n.body().equals("Removed QC note")));assertTrue(current.internalNotes().stream().noneMatch(n->n.body().equals("Removed QC note")));
        Integer callbackStep=transactions.execute(x->{orders.configurationAware();return calls.openCallbacks(orders.findByOrder(id,false).orElseThrow().instanceId()).getFirst().stepOrder();});assertEquals(follow,callbackStep.intValue());
        var activity=new ActivityService(new ActivityRepository(jdbc,"workflow"),new OrderWorkflowAccess(orders),new WorkflowRequestScope(jdbc),transactions,TEMPLATES,new StaffNames(ids->Map.of(),CLOCK),MAPPER);
        var removed=activity.activity(id,null,200,null).entries().stream().filter(e->"Removed QC note".equals(e.text())).findFirst().orElseThrow();assertEquals("STAGE",removed.details().get("type"));assertEquals(true,removed.details().get("archivedStage"));assertEquals(6,((Number)removed.details().get("originStep")).intValue());assertNotNull(removed.details().get("originTitle"));
        var raw=owner.sql("SELECT step_order FROM workflow.workflow_call_logs WHERE instance_id=(SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id)").param("id",id).query(Integer.class).single();assertEquals(7,raw);
    }
    @Test void unchangedCurrentApprovalRetainsItsOriginalSignerAndTime(){approvalMigration(false);}
    @Test void unchangedCompletedApprovalRetainsItsOriginalSignerAndTime(){approvalMigration(true);}
    void approvalMigration(boolean completed){
        var ready=fixture.approval("ASSIGNED_OPERATOR",false);String id=ready.order();asOperator(OP_A,7L);service.approveStage(id,2,version(id,2),"Inspected batch");var signed=step(service.runtime(id).view(),2).signOff();
        if(completed)service.completeStep(id,2,version(id,2));
        var target=target(ready.revision().scope(),ready.revision().id(),ready.revision().compiled().document());asSetup();var preview=migrations.preview(target.id(),List.of(id));assertTrue(preview.orders().getFirst().plan().blockers().isEmpty(),preview.orders().getFirst().plan().blockers().toString());migrations.apply(preview.id());
        var retained=step(service.runtime(id).view(),2).signOff();assertNotNull(retained);assertEquals(signed.by(),retained.by());assertEquals(signed.at(),retained.at());assertEquals("Inspected batch",retained.comment());
        assertEquals(1,owner.sql("SELECT count(*) FROM workflow.workflow_stage_approvals WHERE instance_id=(SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id) AND decision='APPROVED'").param("id",id).query(Integer.class).single());
        if(!completed){asOperator(OP_A,7L);WorkflowRevisionContext.set(target.id());service.completeStep(id,2,version(id,2));}
    }
    @Test void completedDesignApprovalKeepsOriginalEvidenceThroughLaterChangesAndTwoMigrations(){
        var ready=fixture.approval("ASSIGNED_OPERATOR",true);String id=ready.order();asOperator(OP_A,7L);service.approveStage(id,2,version(id,2),"Reviewed original design");var signed=step(service.runtime(id).view(),2).signOff();service.completeStep(id,2,version(id,2));
        DRAFT_IDS.clear();DRAFT_IDS.add(502L);
        var source=ready.revision();for(int i=0;i<2;i++){
            var next=target(source.scope(),source.id(),source.compiled().document());asSetup();var preview=migrations.preview(next.id(),List.of(id));assertTrue(preview.orders().getFirst().plan().blockers().isEmpty(),preview.orders().getFirst().plan().blockers().toString());migrations.apply(preview.id());
            var retained=step(service.runtime(id).view(),2).signOff();assertNotNull(retained);assertEquals(signed.by(),retained.by());assertEquals(signed.at(),retained.at());
            String assets=owner.sql("SELECT data->'signOff'->'assetIds' FROM workflow.workflow_instance_steps WHERE instance_id=(SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id) AND step_order=2").param("id",id).query(String.class).single();assertEquals("[501]",assets);source=next;
        }
        assertEquals(1,owner.sql("SELECT count(*) FROM workflow.workflow_stage_approvals WHERE instance_id=(SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id) AND decision='APPROVED'").param("id",id).query(Integer.class).single());
    }
    @Test void manualApprovalIsUnaffectedByUnrelatedLaterVendorSelection(){
        var ready=fixture.approval("ASSIGNED_OPERATOR",false);String id=ready.order();asOperator(OP_A,7L);service.approveStage(id,2,version(id,2),"Checked");
        asSetup();transactions.executeWithoutResult(x->{orders.configurationAware();JdbcClient.create(dataSource).sql("UPDATE workflow.workflow_notebook_trackers SET vendor_selections='{\"BINDER\":[99]}'::jsonb WHERE order_id=:id").param("id",id).update();});
        assertNotNull(step(service.runtime(id).view(),2).signOff());asOperator(OP_A,7L);service.completeStep(id,2,version(id,2));
        var target=target(ready.revision().scope(),ready.revision().id(),ready.revision().compiled().document());asSetup();var preview=migrations.preview(target.id(),List.of(id));assertTrue(preview.orders().getFirst().plan().blockers().isEmpty(),preview.orders().getFirst().plan().blockers().toString());migrations.apply(preview.id());assertNotNull(step(service.runtime(id).view(),2).signOff());
    }
    @Test void changedExternalDesignEvidenceInvalidatesCurrentApprovalWithoutInventingOne(){
        var ready=fixture.approval("ASSIGNED_OPERATOR",true);String id=ready.order();asOperator(OP_A,7L);service.approveStage(id,2,version(id,2),"Reviewed design");DRAFT_IDS.clear();DRAFT_IDS.add(502L);
        var target=target(ready.revision().scope(),ready.revision().id(),ready.revision().compiled().document());asSetup();var preview=migrations.preview(target.id(),List.of(id));
        assertTrue(preview.orders().getFirst().plan().stages().stream().anyMatch(stage->stage.row().stepOrder()==2&&stage.approvalInvalidated()));migrations.apply(preview.id());assertNull(step(service.runtime(id).view(),2).signOff());assertTrue(DRAFT_FETCH_IN_TRANSACTION.stream().noneMatch(Boolean::booleanValue));
    }
    @Test void twentyFiveOrderBatchIsAtomicAndHistoryRemainsImmutableAndTenantScoped(){
        var s=fixture.scope();var ids=java.util.stream.IntStream.range(0,25).mapToObj(i->original(s)).toList();var target=target(s,null);asSetup();var candidates=migrations.candidates(target.id(),0);assertEquals(25,candidates.total());assertEquals(25,candidates.orders().size());assertTrue(migrations.candidates(target.id(),25).orders().isEmpty());
        var preview=migrations.preview(target.id(),ids);var receipt=migrations.apply(preview.id());assertEquals(25,receipt.orders().size());assertTrue(migrations.candidates(target.id(),0).orders().isEmpty());assertEquals(25,receipt.orders().stream().map(WorkflowMigrationModel.OrderReceipt::instanceId).distinct().count());
        transactions.executeWithoutResult(x->{orders.configurationAware();var jdbc=JdbcClient.create(dataSource);assertEquals(0,jdbc.sql("UPDATE workflow.workflow_migration_history SET actor_id=999 WHERE preview_id=:id").param("id",preview.id()).update());assertEquals(0,jdbc.sql("DELETE FROM workflow.workflow_migration_history WHERE preview_id=:id").param("id",preview.id()).update());});
        asOperator(OP_B,8L);assertEquals(404,status(()->migrations.history(ids.getFirst())));asOperator(OP_A,7L);assertEquals(1,migrations.history(ids.getFirst()).size());
    }
    @Test void sparseOriginalNotebookMapsByIdentityAndKeepsDisplayedDateAndDeadline(){
        var s=new Scope(NB,"NOTEBOOKS",false);String id=original(s);asSetup();service.saveStepData(id,1,Map.of("introChecks",List.of(0)),0);service.completeStep(id,1,version(id,1));
        var active=step(service.runtime(id).view(),5);service.saveStepData(id,5,Map.of("targetCompletion","2026-12-22"),version(id,5));
        owner.sql("INSERT INTO workflow.workflow_instance_steps(instance_id,school_id,definition_id,step_order,status,retired_at,retired_reason,data,version) SELECT i.id,i.school_id,i.definition_id,n,'LOCKED',now(),'V27 fixture','{\"legacyEvidence\":\"keep\"}'::jsonb,91 FROM workflow.workflow_instances i JOIN workflow.workflow_notebook_trackers t ON t.instance_id=i.id CROSS JOIN generate_series(6,9)n WHERE t.order_id=:id").param("id",id).update();
        var refused=assertThrows(org.springframework.dao.DataAccessException.class,()->transactions.executeWithoutResult(x->{orders.configurationAware();var j=JdbcClient.create(dataSource);j.sql("SELECT set_config('app.workflow_migration_preview',:id,true)").param("id",UUID.randomUUID().toString()).query(String.class).single();j.sql("DELETE FROM workflow.workflow_instance_steps WHERE instance_id=(SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id) AND retired_at IS NOT NULL").param("id",id).update();}));assertTrue(refused.getMessage().contains("This notebook stage is retired"),refused.getMessage());
        // The seed's Quotation & Billing stage sits after Order Details, behind this order's active stage, so it is left out here.
        var seeded=compiler.seed(s);var target=target(s,null,new Document(seeded.name(),seeded.introMessage(),seeded.stages().stream().filter(stage->!stage.spec().code().equals("QUOTATION_BILLING")).toList()));
        asSetup();long alerts=owner.sql("SELECT count(*) FROM workflow.order_date_alerts").query(Long.class).single();var preview=migrations.preview(target.id(),List.of(id));assertTrue(preview.orders().getFirst().plan().blockers().isEmpty(),preview.orders().getFirst().plan().blockers().toString());migrations.apply(preview.id());
        var current=service.runtime(id).view();assertEquals("PRODUCTION_PLANNING",step(current,2).code());assertEquals("2026-12-22",step(current,2).data().get("targetCompletion"));assertEquals(active.startedAt(),step(current,2).startedAt());assertEquals(active.dueAt(),step(current,2).dueAt());assertEquals(alerts,owner.sql("SELECT count(*) FROM workflow.order_date_alerts").query(Long.class).single());
        assertTrue(current.steps().stream().allMatch(st->st.version()>91));
        var history=migrations.history(id).getFirst();var retired=((List<?>)history.snapshot().get("steps")).stream().map(Map.class::cast).filter(row->row.get("retired_at")!=null).toList();assertEquals(4,retired.size());assertTrue(retired.stream().allMatch(row->"keep".equals(((Map<?,?>)row.get("data")).get("legacyEvidence"))));
    }
    @Test void anInFlightOldStatusKeepsItsOriginalMetadataAfterMigration(){
        var s=fixture.scope();String id=original(s);var target=target(s,null);asSetup();var preview=migrations.preview(target.id(),List.of(id));
        PUSHED.clear();PUSHED_STEPS.clear();PUSHED_VERSIONS.clear();transactions.executeWithoutResult(x->{orders.configurationAware();var t=orders.findByOrder(id,false).orElseThrow();statuses.record(id,t.schoolId(),"ORDER_DETAILS",t.version());});
        DURING_PUSH.set(()->migrations.apply(preview.id()));assertTrue(statuses.attempt(id));
        assertEquals(List.of(1L,0L),PUSHED_VERSIONS);assertEquals(10,PUSHED_STEPS.getFirst().totalSteps());assertEquals(9,PUSHED_STEPS.getLast().totalSteps());assertEquals(target.id(),service.runtime(id).revisionId());
    }
    @Test void changedAssetsAndClosedOrdersCannotApplyAPreview(){
        var s=fixture.scope();String id=original(s);var target=target(s,null);asSetup();var preview=migrations.preview(target.id(),List.of(id));String before=fingerprint(id);DRAFT_IDS.add(600L);assertEquals(409,status(()->migrations.apply(preview.id())));assertEquals(before,fingerprint(id));
        var fresh=migrations.preview(target.id(),List.of(id));owner.sql("UPDATE workflow.workflow_instances SET status='CANCELLED' WHERE id=(SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id)").param("id",id).update();assertEquals(409,status(()->migrations.apply(fresh.id())));assertTrue(migrations.candidates(target.id(),0).orders().isEmpty());
    }
    @Test void catalogueClosureAfterPreviewBlocksTheWholeBatchEvenWhileOwnerStillInProgress(){
        var s=fixture.scope();String first=original(s),second=original(s);var target=target(s,null);asSetup();
        var preview=migrations.preview(target.id(),List.of(first,second));String before=fingerprint(first);
        CATALOG_STATES.put(second,"CANCELLED");assertEquals(409,status(()->migrations.apply(preview.id())));
        assertEquals(before,fingerprint(first));assertNull(migrations.receipt(preview.id()));
        var closed=migrations.preview(target.id(),List.of(second));assertTrue(closed.orders().getFirst().plan().blockers().contains("ORDER_CLOSED"));
        assertFalse(CONTEXT_IN_TX.isEmpty());assertTrue(CONTEXT_IN_TX.stream().noneMatch(Boolean::booleanValue));
    }
    @Test void catalogueContextUnavailableFailsClosedIncludingNonCustomNotebooks(){
        var s=new Scope(WorkflowTemplates.NOTEBOOK,"CONFIG_PLAIN_"+UUID.randomUUID().toString().replace("-","").toUpperCase(Locale.ROOT),false);String id=original(s);var target=target(s,null);asSetup();
        contextDown=true;assertEquals(503,status(()->migrations.preview(target.id(),List.of(id))));
    }

    @Test void billBookCommentAndTickBindingsSurviveAnActualReviewedMigration(){
        var s=new Scope(WorkflowTemplates.BILL_BOOK,"CONFIG_BILL_"+UUID.randomUUID().toString().replace("-","").toUpperCase(Locale.ROOT),null);String id=original(s);asSetup();
        var document=compiler.seed(s);var old=document.stages().stream().filter(stage->stage.spec().code().equals("PRODUCTION_FOLLOW_UP")).findFirst().orElseThrow();String listName=old.checklistOrder().getFirst();
        var card=old.spec().blocks().stream().filter(block->block.type()==BlockType.CHECKLIST&&listName.equals(block.checklist())).findFirst().orElseThrow();String paper=card.fields().get(0),printing=card.fields().get(1);
        owner.sql("UPDATE workflow.workflow_instance_steps SET status=CASE WHEN step_order<7 THEN 'COMPLETED' WHEN step_order=7 THEN 'ACTIVE' ELSE 'LOCKED' END,started_at=CASE WHEN step_order<=7 THEN coalesce(started_at,now()) ELSE NULL END,due_at=CASE WHEN step_order=7 THEN now()+interval '8 hours' ELSE NULL END,completed_at=CASE WHEN step_order<7 THEN now() ELSE NULL END,completed_by=CASE WHEN step_order<7 THEN 7 ELSE NULL END WHERE instance_id=(SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id)").param("id",id).update();
        owner.sql("UPDATE workflow.workflow_instance_steps SET data=CAST(:data AS jsonb),started_at=now(),due_at=now()+interval '8 hours' WHERE step_order=7 AND instance_id=(SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id)").param("id",id).param("data",MAPPER.writeValueAsString(Map.of(paper,"Paper ready",printing,"Print planned",listName,List.of(0)))).update();
        owner.sql("UPDATE workflow.workflow_instances SET current_step=7 WHERE id=(SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id)").param("id",id).update();
        var checklist=old.spec().checklists().get(listName);var labels=new ArrayList<>(checklist.items());Collections.swap(labels,0,1);var ids=new ArrayList<>(old.checklistItemKeys().get(listName));Collections.swap(ids,0,1);
        var checks=new LinkedHashMap<>(old.spec().checklists());checks.put(listName,new ChecklistSpec(labels,checklist.signOffItem(),checklist.source()));var keys=new LinkedHashMap<>(old.checklistItemKeys());keys.put(listName,ids);
        var blocks=old.spec().blocks().stream().map(block->{if(block==card){var fields=new ArrayList<>(block.fields());Collections.swap(fields,0,1);return new BlockSpec(block.type(),block.title(),fields,block.checklist(),block.save(),block.categories(),block.suggestedByItem());}return block;}).toList();
        var spec=old.spec();var changed=new Stage(old.key(),new StepSpec(spec.order(),spec.code(),spec.title(),spec.description(),spec.phase(),spec.defaultSla(),spec.customisedOnly(),spec.icon(),spec.tabs(),blocks,spec.fields(),checks,spec.gates(),spec.signOff(),spec.superadminCompletes()),old.fieldOrder(),old.checklistOrder(),keys,old.requiredFields(),old.approval());
        var stages=document.stages().stream().map(stage->stage.key().equals(old.key())?changed:stage).toList();var target=target(s,null,new Document(document.name(),document.introMessage(),stages));
        var preview=migrations.preview(target.id(),List.of(id));assertTrue(preview.orders().getFirst().plan().blockers().isEmpty(),preview.orders().getFirst().plan().blockers().toString());migrations.apply(preview.id());
        var current=service.runtime(id);var row=step(current.view(),7);assertEquals("Paper ready",row.data().get(paper));assertEquals("Print planned",row.data().get(printing));assertEquals(List.of(1),row.data().get(listName));
        var currentCard=current.template().steps().get(6).blocks().stream().filter(block->block.type()==BlockType.CHECKLIST&&listName.equals(block.checklist())).findFirst().orElseThrow();assertEquals(List.of(printing,paper),currentCard.fields().subList(0,2));assertEquals(1,migrations.history(id).size());
    }

    @Test void previewThatExpiresWhileWaitingForAnOrderLockCannotApply()throws Exception{
        var s=fixture.scope();String id=original(s);var target=target(s,null);asSetup();var preview=migrations.preview(target.id(),List.of(id));String before=fingerprint(id);
        var expiryChecked=new CountDownLatch(1);var locked=new CountDownLatch(1);var release=new CountDownLatch(1);
        var observed=new WorkflowMigrationRepository(JdbcClient.create(dataSource),MAPPER,"workflow"){
            @Override public boolean expired(UUID value){boolean result=super.expired(value);expiryChecked.countDown();return result;}
        };
        var delayed=new WorkflowMigrationService(observed,configs,orders,runtime,evidence,statuses,transactions);var pool=Executors.newFixedThreadPool(2);
        try{
            var holder=pool.submit(()->{asSetup();try{transactions.executeWithoutResult(x->{orders.configurationAware();orders.findByOrder(id,true).orElseThrow();locked.countDown();try{if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("Test lock timed out");}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IllegalStateException(interrupted);}});}finally{TenantContext.clear();}});
            assertTrue(locked.await(10,TimeUnit.SECONDS));
            var apply=pool.submit(()->{asSetup();try{return (Object)delayed.apply(preview.id());}catch(ResponseStatusException refused){return refused.getStatusCode().value();}finally{TenantContext.clear();}});
            assertTrue(expiryChecked.await(10,TimeUnit.SECONDS));
            owner.sql("UPDATE workflow.workflow_migration_previews SET created_at=clock_timestamp()-interval '1 hour',expires_at=clock_timestamp()-interval '1 second' WHERE id=:id").param("id",preview.id()).update();
            release.countDown();assertEquals(409,apply.get(10,TimeUnit.SECONDS));holder.get(10,TimeUnit.SECONDS);
            asSetup();assertEquals(before,fingerprint(id));assertNull(migrations.receipt(preview.id()));assertTrue(migrations.history(id).isEmpty());
        }finally{release.countDown();pool.shutdownNow();}
    }

}
