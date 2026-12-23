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
import static org.junit.jupiter.api.Assertions.*;
import static com.custoking.ims.operationsservice.application.OrderWorkflowServiceIntegrationTest.*;

/** Uses the real existing owner fixture without inheriting/repeating its test cases. */
class WorkflowPinnedRuntimeIntegrationTest {
    static WorkflowConfigurationRepository configs;static OrderWorkflowRepository orders;static WorkflowRuntimeResolver runtime;
    final WorkflowConfigurationCompiler compiler=new WorkflowConfigurationCompiler();
    @BeforeAll static void start()throws Exception{
        OrderWorkflowServiceIntegrationTest.setUp();
        var jdbc=JdbcClient.create(dataSource);configs=new WorkflowConfigurationRepository(jdbc,MAPPER,"workflow");orders=new OrderWorkflowRepository(jdbc,MAPPER,"workflow");
        transactions.executeWithoutResult(x->configs.bootstrap(new WorkflowConfigurationCompiler()));
        runtime=new WorkflowRuntimeResolver(configs,orders);
        service=serviceWith(orders,new StaffNames(ids->Map.of(),CLOCK));service.configureRuntime(runtime);service.configureStageApprovals(new WorkflowApprovalRepository(jdbc,MAPPER,"workflow"));statuses.configureRuntime(runtime);
    }
    @BeforeEach void prepare(){new OrderWorkflowServiceIntegrationTest().reset();now=Instant.now();}
    @AfterEach void clear(){WorkflowRevisionContext.clear();TenantContext.clear();}
    @AfterAll static void stop(){new OrderWorkflowServiceIntegrationTest().reset();OrderWorkflowServiceIntegrationTest.tearDown();DRAFT_IDS.clear();}
    Scope scope(){return new Scope(WorkflowTemplates.GENERAL_ITEM,"PIN_"+UUID.randomUUID().toString().replace("-","").toUpperCase(Locale.ROOT),null);}
    RevisionView publish(Scope s,String label,UUID assignment){
        asSetup();return transactions.execute(x->{var doc=compiler.seed(s);var stages=new ArrayList<>(doc.stages());stages.add(1,compiler.newStage(label,Phase.PRODUCTION));
            var draft=configs.create(s,new Document(doc.name(),doc.introMessage(),stages),Protection.FULL,SUPER);return configs.publish(draft.id(),0,assignment,SUPER,compiler);});
    }
    String place(Scope s,OffsetDateTime at){
        String id="PIN-"+ORDERS.incrementAndGet();asNobody();ELIGIBLE.add(OP_A+":7:"+s.categoryCode());
        service.create(command(id,s,at));return id;
    }
    OrderWorkflowService.CreateWorkflow command(String id,Scope s,OffsetDateTime at){return new OrderWorkflowService.CreateWorkflow(id,7,Boolean.TRUE.equals(s.customised()),1000,at,"Asia/Kolkata",77L,OP_A,"Fixture school",s.definitionId(),s.categoryCode(),"ZZZ","fixture",null,List.of());}
    static int status(Runnable action){var error=assertThrows(RuntimeException.class,action::run);return error instanceof com.custoking.ims.operationsservice.application.orderworkflow.rules.WorkflowRuleViolation rule?rule.httpStatus():assertInstanceOf(ResponseStatusException.class,error).getStatusCode().value();}
    record ReadyApproval(String order,RevisionView revision) { }
    ReadyApproval approval(String role,boolean design){
        return approval(role,design,true);
    }
    ReadyApproval approval(String role,boolean design,boolean commentRequired){
        var s=scope();asSetup();var revision=transactions.execute(x->{
            var doc=compiler.seed(s);var stages=new ArrayList<>(doc.stages());
            var stage=design?stages.get(1):compiler.newStage("Inspection approval",Phase.PRODUCTION);var spec=stage.spec();
            if(!design){
                spec=new StepSpec(spec.order(),spec.code(),spec.title(),spec.description(),spec.phase(),null,false,spec.icon(),spec.tabs(),spec.blocks(),Map.of("inspection",new FieldSpec(FieldKind.TEXT,"Inspection",null,null,1000L,null,false)),Map.of(),List.of(),null,false);
                stage=new Stage(stage.key(),spec,List.of("inspection"),List.of(),Map.of(),List.of("inspection"),null);
            }
            stage=new Stage(stage.key(),stage.spec(),stage.fieldOrder(),stage.checklistOrder(),stage.checklistItemKeys(),stage.requiredFields(),new ApprovalRule(role,commentRequired));
            if(design)stages.set(1,stage);else stages.add(1,stage);
            var draft=configs.create(s,new Document(doc.name(),doc.introMessage(),stages),Protection.FULL,SUPER);return configs.publish(draft.id(),0,null,SUPER,compiler);
        });
        var id=place(s,revision.publishedAt().plusSeconds(1));asSetup();WorkflowRevisionContext.set(revision.id());service.saveStepData(id,1,Map.of("introChecks",List.of(0)),0);service.completeStep(id,1,version(id,1));
        if(!design)service.saveStepData(id,2,Map.of("inspection","Checked"),version(id,2));
        return new ReadyApproval(id,revision);
    }

    @Test void legacyRelayCannotClaimOrDeleteConfiguredStatusRows(){
        var s=scope();var revision=publish(s,"Relay fence",null);String id=place(s,revision.publishedAt().plusSeconds(1));asSetup();
        transactions.executeWithoutResult(x->{orders.configurationAware();var t=orders.findByOrder(id,false).orElseThrow();statuses.record(id,t.schoolId(),"ORDER_DETAILS",t.version()+1);});
        transactions.executeWithoutResult(x->{var jdbc=JdbcClient.create(dataSource);jdbc.sql("SET LOCAL app.bypass_rls='on'").update();jdbc.sql("SET LOCAL app.workflow_configuration=''").update();jdbc.sql("SET LOCAL app.workflow_path_version='27'").update();
            // The base relay's actual left-join claim with its old capability markers.
            var rows=jdbc.sql("SELECT o.order_id,t.definition_id,t.category_code,t.customised FROM workflow.workflow_tracker_status_outbox o LEFT JOIN workflow.workflow_notebook_trackers t ON t.order_id=o.order_id WHERE o.next_attempt_at<=now() AND o.dead_lettered_at IS NULL AND o.order_id=:id ORDER BY o.next_attempt_at,o.order_id LIMIT 1 FOR UPDATE OF o SKIP LOCKED").param("id",id).query().listOfRows();
            assertTrue(rows.isEmpty(),"An old relay must not claim a configured status without its projection");
            assertEquals(0,jdbc.sql("DELETE FROM workflow.workflow_tracker_status_outbox WHERE order_id=:id").param("id",id).update());
        });assertTrue(statuses.attempt(id));assertEquals(10,PUSHED_STEPS.getLast().totalSteps());assertEquals(0,owner.sql("SELECT count(*) FROM workflow.workflow_tracker_status_outbox WHERE order_id=:id").param("id",id).query(Integer.class).single());
    }
    @Test void existingAndDelayedOrdersKeepOriginalWhileNewPlacementsPinPublishedVersion(){
        var s=scope();var before=OffsetDateTime.now().minusMinutes(1);String existing=place(s,before);var revision=publish(s,"Packing review",null);
        String delayed=place(s,before);String fresh=place(s,revision.publishedAt().plusSeconds(1));asSetup();
        var old=service.runtime(existing);var late=service.runtime(delayed);var current=service.runtime(fresh);
        assertFalse(old.configured());assertEquals(old.revisionId(),late.revisionId());assertEquals(9,old.template().steps().size());
        assertTrue(current.configured());assertEquals(revision.id(),current.revisionId());assertEquals(10,current.template().steps().size());assertEquals("Packing review",current.template().steps().get(1).title());
        assertEquals(s.definitionId(),current.view().definitionId());assertEquals(current.template().steps().size(),current.stageKeys().size());
    }
    @Test void slaCompletionEstimateUsesPinnedRevisionTimersIncludingCustomStagesAndSchoolOverrides(){
        var s=scope();var first=publish(s,"Timed inspection",null);asSetup();
        transactions.executeWithoutResult(x->{
            long expected=0;
            for(var spec:first.compiled().template().steps()){
                var sla=spec.order()==1?com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla.hours(48)
                        :spec.order()==2?com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla.workingDays(1):null;
                expected=configs.timings().setDefault(s,first,first.compiled().stageKeys().get(spec.order()),expected,sla,SUPER);
            }
            configs.timings().setSchool(s,first,7,first.compiled().stageKeys().get(1),expected,com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla.hours(24),SUPER);
        });
        var placed=OffsetDateTime.parse("2027-01-01T09:30:00Z"); // Friday 15:00 in Kolkata.
        String original=place(s,placed);asSetup();
        assertEquals(LocalDate.of(2027,1,5),service.runtime(original).view().slaCompletionDate());
        var second=publish(s,"New inspection",first.id());asSetup();
        transactions.executeWithoutResult(x->{
            long expected=0;
            for(var spec:second.compiled().template().steps())
                expected=configs.timings().setDefault(s,second,second.compiled().stageKeys().get(spec.order()),expected,
                        spec.order()==1?com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla.hours(240):null,SUPER);
            configs.timings().clearSchool(s,second,7,second.compiled().stageKeys().get(1),expected,SUPER);
        });
        String newer=place(s,placed);asSetup();
        var retained=service.runtime(original);
        assertEquals(first.id(),retained.revisionId());
        assertEquals(LocalDate.of(2027,1,5),retained.view().slaCompletionDate());
        assertEquals(LocalDate.of(2027,1,11),service.runtime(newer).view().slaCompletionDate());
    }

    @Test void publishingAgainAndCreationRetriesNeverRepinExistingOrders(){
        var s=scope();var one=publish(s,"First revision",null);String id=place(s,one.publishedAt().plusSeconds(1));var two=publish(s,"Second revision",one.id());
        asNobody();assertFalse(service.create(command(id,s,two.publishedAt().plusSeconds(1))).created());
        asSetup();assertEquals(one.id(),service.runtime(id).revisionId());String next=place(s,two.publishedAt().plusSeconds(1));asSetup();assertEquals(two.id(),service.runtime(next).revisionId());
    }
    @Test void configuredCommandsRequireTheRevisionAndProjectCustomStageMetadata(){
        var s=scope();var revision=publish(s,"Packing review",null);String id=place(s,revision.publishedAt().plusSeconds(1));asSetup();
        assertEquals(428,status(()->service.saveStepData(id,1,Map.of("introChecks",List.of(0)),0)));
        WorkflowRevisionContext.set(UUID.randomUUID());assertEquals(409,status(()->service.saveStepData(id,1,Map.of("introChecks",List.of(0)),0)));
        WorkflowRevisionContext.set(revision.id());service.saveStepData(id,1,Map.of("introChecks",List.of(0)),0);service.completeStep(id,1,version(id,1));
        var snapshot=service.runtime(id);assertEquals("USER_",snapshot.template().steps().get(1).code().substring(0,5));
        assertEquals("Packing review",PUSHED_STEPS.getLast().stepTitle());assertEquals(2,PUSHED_STEPS.getLast().stepOrder());assertEquals(10,PUSHED_STEPS.getLast().totalSteps());assertEquals(0,owner.sql("SELECT count(*) FROM workflow.workflow_tracker_status_outbox WHERE order_id=:id").param("id",id).query(Integer.class).single());
    }
    @Test void configuredOrdersStillRequireOperatorSchoolAndCategoryScopeAndHideFromOldOwners(){
        var s=scope();var revision=publish(s,"Scoped",null);String id=place(s,revision.publishedAt().plusSeconds(1));
        asScopedOperator(OP_B,"7:OTHER_CATEGORY");assertEquals(404,status(()->service.runtime(id)));
        asOperator(OP_A,7L);assertEquals(revision.id(),service.runtime(id).revisionId());
        asSetup();transactions.executeWithoutResult(x->{var jdbc=JdbcClient.create(dataSource);jdbc.sql("SET LOCAL app.workflow_configuration=''").update();assertEquals(0,jdbc.sql("SELECT count(*) FROM workflow.workflow_notebook_trackers WHERE order_id=:id").param("id",id).query(Integer.class).single());});
    }
    @Test void configuredStagesCanActivateWhenTheCategoryAlreadyHasATimingProfile(){
        var s=scope();asSetup();transactions.executeWithoutResult(x->orders.timings().setDefault(new com.custoking.ims.operationsservice.application.orderworkflow.timing.WorkflowTimingScope(s.definitionId(),s.categoryCode(),null),1,com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla.hours(7),SUPER));
        var revision=publish(s,"Packing",null);var id=place(s,revision.publishedAt().plusSeconds(1));asSetup();assertEquals("ACTIVE",step(service.runtime(id).view(),1).status());
    }
    @Test void concurrentConfiguredCreationReturnsOnePinnedInstance()throws Exception{
        var s=scope();var revision=publish(s,"Concurrent",null);var id="PIN-RACE-"+ORDERS.incrementAndGet();var placed=command(id,s,revision.publishedAt().plusSeconds(1));
        var start=new java.util.concurrent.CountDownLatch(1);var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try{var futures=java.util.stream.IntStream.range(0,2).mapToObj(i->pool.submit(()->{start.await();return service.create(placed);})).toList();start.countDown();var a=futures.get(0).get(10,java.util.concurrent.TimeUnit.SECONDS);var b=futures.get(1).get(10,java.util.concurrent.TimeUnit.SECONDS);assertEquals(a.instanceId(),b.instanceId());assertNotEquals(a.created(),b.created());asSetup();assertEquals(revision.id(),service.runtime(id).revisionId());}finally{pool.shutdownNow();}
    }
    @Test void managedDesignFilesRequireThePinnedRevisionBeforePermissionIsGranted(){
        var s=scope();var revision=publish(s,"Asset review",null);var id=place(s,revision.publishedAt().plusSeconds(1));asSetup();WorkflowRevisionContext.set(revision.id());
        service.saveStepData(id,1,Map.of("introChecks",List.of(0)),0);service.completeStep(id,1,version(id,1));service.completeStep(id,2,version(id,2));
        asNobody();assertEquals(428,status(()->service.designFileAccess(id,OP_A,"OPERATIONS",null)));
        assertEquals(409,status(()->service.designFileAccess(id,OP_A,"OPERATIONS",UUID.randomUUID())));
        assertTrue(service.designFileAccess(id,OP_A,"OPERATIONS",revision.id()).allowed());
    }
    @Test void configurableApprovalsUseOnlyTheDeclaredPrimaryRoleAndNeverCompleteAutomatically(){
        for(String role:List.of("ASSIGNED_OPERATOR","OPERATOR_SUPERADMIN","SUPERADMIN")){
            var ready=approval(role,false);String id=ready.order();
            if(!role.equals("SUPERADMIN")){asSuper();assertEquals(403,status(()->service.approveStage(id,2,version(id,2),"Reviewed")));}
            if(!role.equals("OPERATOR_SUPERADMIN")){asSetup();assertEquals(403,status(()->service.approveStage(id,2,version(id,2),"Reviewed")));}
            asOperator(OP_B,7L);assertEquals(403,status(()->service.approveStage(id,2,version(id,2),"Reviewed")));
            if(!role.equals("ASSIGNED_OPERATOR")){asOperator(OP_A,7L);assertEquals(403,status(()->service.approveStage(id,2,version(id,2),"Reviewed")));}
            switch(role){case "ASSIGNED_OPERATOR"->asOperator(OP_A,7L);case "OPERATOR_SUPERADMIN"->asSetup();default->asSuper();}
            assertEquals(400,status(()->service.approveStage(id,2,version(id,2)," ")));
            var view=service.approveStage(id,2,version(id,2),"Reviewed inspection");assertEquals("ACTIVE",step(view,2).status());assertEquals("Reviewed inspection",step(view,2).signOff().comment());
            asSetup();assertNotNull(step(service.runtime(id).view(),2).signOff());
            assertEquals(1,owner.sql("SELECT count(*) FROM workflow.workflow_stage_approvals WHERE instance_id=(SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id) AND decision='APPROVED'").param("id",id).query(Integer.class).single());
        }
    }
    @Test void approvalCannotBeForgedAndChangedSavedContentNeedsAnotherApproval(){
        var ready=approval("ASSIGNED_OPERATOR",false);String id=ready.order();asOperator(OP_A,7L);
        assertEquals(400,status(()->service.saveStepData(id,2,Map.of("signOff",Map.of("by",OP_A,"at",Instant.now().toString())),version(id,2))));
        service.approveStage(id,2,version(id,2),"Checked");service.saveStepData(id,2,Map.of("inspection","Revised inspection"),version(id,2));
        assertNull(step(service.runtime(id).view(),2).signOff());assertTrue(unmet(id,2).contains("SIGNED_OFF"));
        service.approveStage(id,2,version(id,2),"Checked revised work");service.completeStep(id,2,version(id,2));assertEquals("COMPLETED",step(service.runtime(id).view(),2).status());
    }
    @Test void requestChangesRecordsReasonAndReturnsTheStageToItsWorker(){
        var ready=approval("OPERATOR_SUPERADMIN",false);String id=ready.order();asOperator(OP_A,7L);service.requestReview(id,2,version(id,2));
        asSetup();assertEquals(400,status(()->service.requestStageChanges(id,2,version(id,2)," ")));
        var view=service.requestStageChanges(id,2,version(id,2),"Check packing count again");assertEquals("ACTIVE",step(view,2).status());assertNull(step(view,2).signOff());assertEquals("Check packing count again",step(view,2).reviewRequest().comment());assertEquals("CHANGES_REQUESTED",step(view,2).reviewRequest().decision());
        asOperator(OP_A,7L);service.saveStepData(id,2,Map.of("inspection","Count checked again"),version(id,2));service.requestReview(id,2,version(id,2));
        asSetup();service.approveStage(id,2,version(id,2),"Rechecked");
    }
    @Test void designApprovalBindsAssetIdentitiesEvenWhenTheFileCountDoesNotChange(){
        var ready=approval("ASSIGNED_OPERATOR",true);String id=ready.order();asOperator(OP_A,7L);service.approveStage(id,2,version(id,2),"Reviewed design");
        DRAFT_IDS.clear();DRAFT_IDS.add(502L);
        assertTrue(unmet(id,2).contains("SIGNED_OFF"));assertNull(step(service.runtime(id).view(),2).signOff());
        assertTrue(step(service.runtime(id).view(),2).can().canRequestReview());service.requestReview(id,2,version(id,2));
        service.approveStage(id,2,version(id,2),"Reviewed replacement");service.completeStep(id,2,version(id,2));
        assertTrue(DRAFT_FETCH_IN_TRANSACTION.stream().noneMatch(Boolean::booleanValue));
    }
    @Test void notesCallsAndApprovalAuditKeepRevisionAndStageProvenance(){
        var ready=approval("ASSIGNED_OPERATOR",false);String id=ready.order();asOperator(OP_A,7L);
        var jdbc=JdbcClient.create(dataSource);var calls=new CallLogService(new CallLogRepository(jdbc,"workflow"),new VendorRepository(jdbc,"workflow"),new OrderWorkflowAccess(orders),new WorkflowRequestScope(jdbc),transactions,CLOCK,new StaffNames(ids->Map.of(),CLOCK));
        var call=new CallLogService.NewCall("SCHOOL","CONNECTED","School contact",null,null,2,"Discussed inspection",null);
        WorkflowRevisionContext.clear();assertEquals(428,status(()->service.addNote(id,"Inspection note",2)));assertEquals(428,status(()->calls.log(id,call)));
        WorkflowRevisionContext.set(UUID.randomUUID());assertEquals(409,status(()->service.addNote(id,"Inspection note",2)));assertEquals(409,status(()->calls.log(id,call)));
        WorkflowRevisionContext.set(ready.revision().id());service.addNote(id,"Inspection note",2);calls.log(id,call);service.approveStage(id,2,version(id,2),"Checked");
        String key=ready.revision().compiled().stageKeys().get(2);
        for(String table:List.of("workflow_internal_notes","workflow_call_logs","workflow_actions")){
            assertEquals(1,owner.sql("SELECT count(DISTINCT workflow_stage_key) FROM workflow."+table+" WHERE instance_id=(SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id) AND step_order=2 AND workflow_revision_id=:revision AND workflow_stage_key=:key").param("id",id).param("revision",ready.revision().id()).param("key",key).query(Integer.class).single(),table);
        }
        asSetup();transactions.executeWithoutResult(x->{orders.configurationAware();assertEquals(0,jdbc.sql("UPDATE workflow.workflow_stage_approvals SET comment='forged'").update());assertEquals(0,jdbc.sql("DELETE FROM workflow.workflow_stage_approvals").update());});
        asOperator(OP_B,8L);transactions.executeWithoutResult(x->{orders.applyOperatorScope();assertEquals(0,jdbc.sql("SELECT count(*) FROM workflow.workflow_stage_approvals").query(Integer.class).single());});
    }
    @Test void optionalApprovalCommentCanBeOmitted(){
        var ready=approval("ASSIGNED_OPERATOR",false,false);asOperator(OP_A,7L);var view=service.approveStage(ready.order(),2,version(ready.order(),2),null);assertNull(step(view,2).signOff().comment());service.completeStep(ready.order(),2,version(ready.order(),2));
    }
    @Test void originalNonCustomNotebookSnapshotsRetainBothCurrentAndHistoricalPaths(){
        String current=create(NB,false,10L,OP_A);asSetup();assertEquals(5,service.runtime(current).view().steps().size());
        var configured=service;String historic;
        try{service=serviceWith(orders,new StaffNames(ids->Map.of(),CLOCK));historic=create(NB,false,10L,OP_A);advance(historic,12);}
        finally{service=configured;}
        long instance=owner.sql("SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id").param("id",historic).query(Long.class).single();
        owner.sql("INSERT INTO workflow.workflow_instance_steps(instance_id,school_id,definition_id,step_order,status,started_at,completed_at,completed_by) SELECT id,school_id,definition_id,n,'COMPLETED',now()-interval '1 hour',now(),:by FROM workflow.workflow_instances CROSS JOIN generate_series(6,9) n WHERE id=:id").param("id",instance).param("by",SUPER).update();
        asSetup();var snapshot=service.runtime(historic);assertEquals(9,snapshot.view().steps().size());assertEquals(WorkflowConfigurationPolicy.bootstrapSeed(new Scope(NB,"NOTEBOOKS",false),true).id(),snapshot.revisionId());
        WorkflowRevisionContext.set(snapshot.revisionId());assertEquals(9,service.reopenStep(historic,5,"Review retained history",version(historic,5)).progress().total());
    }
    @Test void runtimeActivationUsesVersionSchoolTimingAndKeepsItsExistingDeadline(){
        var s=scope();var revision=publish(s,"Timed packing",null);String nextKey=revision.compiled().stageKeys().get(2);
        asSetup();transactions.executeWithoutResult(x->configs.timings().setSchool(s,revision,7,nextKey,0,com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla.hours(9),SUPER));
        String id=place(s,revision.publishedAt().plusSeconds(1));asSetup();WorkflowRevisionContext.set(revision.id());var originalDue=step(service.runtime(id).view(),1).dueAt();
        transactions.executeWithoutResult(x->configs.timings().setDefault(s,revision,revision.compiled().stageKeys().get(1),1,com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla.hours(40),SUPER));
        assertEquals(originalDue,step(service.runtime(id).view(),1).dueAt());service.saveStepData(id,1,Map.of("introChecks",List.of(0)),0);var active=service.completeStep(id,1,version(id,1));
        assertEquals(9,java.time.Duration.between(step(active,2).startedAt(),step(active,2).dueAt()).toHours());
        var due=step(active,2).dueAt();transactions.executeWithoutResult(x->configs.timings().setSchool(s,revision,7,nextKey,2,null,SUPER));assertEquals(due,step(service.runtime(id).view(),2).dueAt());
        var blocked=assertThrows(org.springframework.dao.DataAccessException.class,()->transactions.executeWithoutResult(x->{var j=JdbcClient.create(dataSource);orders.configurationAware();j.sql("SET LOCAL app.workflow_timing_profiles='on'").update();j.sql("UPDATE workflow.workflow_instance_steps SET status='ACTIVE',started_at=now(),due_at=now()+interval '1 hour' WHERE instance_id=(SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id) AND step_order=3").param("id",id).update();}));
        assertTrue(blocked.getMessage().contains("Workflow revision timings changed"),blocked.getMessage());
    }
    @Test void setupTimingSnapshotHasOneVersionAndListsOlderOpenOrders(){
        var s=scope();String old=place(s,OffsetDateTime.now().minusMinutes(1));var revision=publish(s,"Version timings",null);place(s,revision.publishedAt().plusSeconds(1));asSetup();
        var setup=new WorkflowConfigurationService(configs,catalog,transactions);var choices=setup.timingRevisions(s);
        assertEquals(2,choices.stream().filter(v->v.openOrders()==1).count());assertTrue(choices.stream().anyMatch(v->v.revisionId().equals(revision.id())&&v.assigned()));
        var profile=setup.timingProfile(s,revision.id(),7L);assertEquals(0,profile.profileVersion());String key=profile.stages().getFirst().stageKey();
        var saved=setup.setTimingDefault(s,revision.id(),key,0,com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla.hours(17),7L);assertEquals(1,saved.profileVersion());assertEquals(17,saved.stages().getFirst().effective().value());
        var noTimer=setup.setTimingSchool(s,revision.id(),7,key,1,null);assertTrue(noTimer.stages().getFirst().overridden());assertNull(noTimer.stages().getFirst().effective());
        var reset=setup.clearTimingSchool(s,revision.id(),7,key,2);assertEquals(3,reset.profileVersion());assertFalse(reset.stages().getFirst().overridden());assertEquals(17,reset.stages().getFirst().effective().value());
        var original=service.runtime(old).revisionId();assertTrue(setup.timingRevisions(s).stream().anyMatch(v->v.revisionId().equals(original)&&v.builtin()));
        asSuper();assertEquals(403,status(()->setup.timingProfile(s,revision.id(),7L)));asOperator(OP_A,7L);assertEquals(403,status(()->setup.timingProfile(s,revision.id(),7L)));
    }
    @Test void twoTimingRowsCanSaveSequentiallyWithReturnedVersionAndStaleWriterStillConflicts(){
        var s=scope();var revision=publish(s,"Two rows",null);asSetup();var setup=new WorkflowConfigurationService(configs,catalog,transactions);var profile=setup.timingProfile(s,revision.id(),null);var a=profile.stages().get(0).stageKey();var b=profile.stages().get(1).stageKey();
        var first=setup.setTimingDefault(s,revision.id(),a,profile.profileVersion(),com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla.hours(8),null);
        var second=setup.setTimingDefault(s,revision.id(),b,first.profileVersion(),com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla.hours(9),null);
        assertEquals(2,second.profileVersion());assertEquals(8,second.stages().get(0).defaultSla().value());assertEquals(9,second.stages().get(1).defaultSla().value());
        assertEquals(409,status(()->setup.setTimingDefault(s,revision.id(),b,profile.profileVersion(),null,null)));
    }
    @Test void unpinnedOriginalOrdersRequireTheNewTimingOwnerAfterVersionSettingsExist(){
        var s=scope();var oldOwner=serviceWith(orders,new StaffNames(ids->Map.of(),CLOCK));String id="OLD-TIME-"+ORDERS.incrementAndGet();asNobody();oldOwner.create(command(id,s,OffsetDateTime.now().minusMinutes(1)));
        asSetup();var setup=new WorkflowConfigurationService(configs,catalog,transactions);var original=WorkflowConfigurationPolicy.bootstrapSeed(s,false).id();var profile=setup.timingProfile(s,original,7L);setup.setTimingDefault(s,original,profile.stages().get(1).stageKey(),0,com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla.hours(17),7L);
        oldOwner.saveStepData(id,1,Map.of("introChecks",List.of(0)),0);long version=step(oldOwner.view(id),1).version();
        var blocked=assertThrows(org.springframework.dao.DataAccessException.class,()->oldOwner.completeStep(id,1,version));assertTrue(blocked.getMessage().contains("Workflow revision timings changed"),blocked.getMessage());
        var next=service.completeStep(id,1,version);assertEquals(17,java.time.Duration.between(step(next,2).startedAt(),step(next,2).dueAt()).toHours());
    }
}
