package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.application.orderworkflow.configuration.*;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.*;
import com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla;
import com.custoking.ims.operationsservice.application.orderworkflow.template.*;
import com.custoking.ims.operationsservice.application.whatsapp.OrderDateAlertEvent;
import com.custoking.ims.operationsservice.infrastructure.*;
import com.custoking.ims.operationsservice.persistence.*;
import com.custoking.ims.operationsservice.security.TenantContext;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static com.custoking.ims.operationsservice.application.OrderWorkflowServiceIntegrationTest.*;

/** Real migrations, forced RLS and runtime grants; peers are fixtures and no provider is contacted. */
class WorkflowSlaDateAlertIntegrationTest {
    static OrderWorkflowRepository orders;
    static WorkflowConfigurationRepository configs;
    static JdbcClient jdbc;
    CatalogOrderGateway peer;
    OrderDateAlertRepository alerts;
    WorkflowSlaDateAlertResolver resolver;
    Scope scope;
    final Map<String,String> required=new HashMap<>();
    final Map<String,Long> schools=new HashMap<>();
    @BeforeAll static void start()throws Exception{
        OrderWorkflowServiceIntegrationTest.setUp();jdbc=JdbcClient.create(dataSource);
        orders=new OrderWorkflowRepository(jdbc,MAPPER,"workflow");configs=new WorkflowConfigurationRepository(jdbc,MAPPER,"workflow");
        transactions.executeWithoutResult(x->configs.bootstrap(new WorkflowConfigurationCompiler()));
        service=serviceWith(orders,new StaffNames(ids->Map.of(),CLOCK));service.configureRuntime(new WorkflowRuntimeResolver(configs,orders));
    }
    @AfterAll static void stop(){OrderWorkflowServiceIntegrationTest.tearDown();}
    @BeforeEach void prepare(){
        new OrderWorkflowServiceIntegrationTest().reset();now=Instant.now();
        owner.sql("UPDATE workflow.workflow_sla_date_changes SET status='SKIPPED',claim_token=NULL WHERE status='PENDING'").update();
        owner.sql("UPDATE workflow.order_date_alerts SET status='RELAYED' WHERE status='PENDING'").update();
        peer=mock(CatalogOrderGateway.class);alerts=new OrderDateAlertRepository(jdbc,"workflow");
        resolver=freshResolver();
        when(peer.whatsappContext(anyString())).thenAnswer(call->{
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            assertEquals(0,pool.getHikariPoolMXBean().getActiveConnections(),"No connection may span the peer request");
            String id=call.getArgument(0);return new CatalogOrderGateway.WhatsappContext(id,schools.get(id),"Fixture",null,required.get(id),"ORDER_DETAILS");
        });
        scope=new Scope(GENERAL,"ALERT_"+UUID.randomUUID().toString().replace("-","").toUpperCase(Locale.ROOT),null);
        timings(24);
    }
    @AfterEach void clear(){TenantContext.clear();WorkflowRevisionContext.clear();}
    WorkflowSlaDateAlertResolver freshResolver(){return new WorkflowSlaDateAlertResolver(new WorkflowSlaDateChangeRepository(jdbc,MAPPER,"workflow"),new OrderDateAlertRepository(jdbc,"workflow"),orders,peer,transactions.getTransactionManager());}
    void timings(int hours){
        asSetup();for(var s:service.timingTemplate(scope.definitionId(),scope.categoryCode(),scope.customised()).steps())
            service.setTimingDefault(scope.definitionId(),scope.categoryCode(),scope.customised(),s.order(),s.order()==1?Sla.hours(hours):null);
    }
    String place(long school){return place(scope,school,OffsetDateTime.parse("2026-12-14T00:00:00Z"),"Asia/Kolkata");}
    String place(Scope s,long school,OffsetDateTime at,String zone){
        String id="ALERT-"+ORDERS.incrementAndGet();ELIGIBLE.add(OP_A+":"+school+":"+s.categoryCode());asNobody();
        service.create(new OrderWorkflowService.CreateWorkflow(id,school,Boolean.TRUE.equals(s.customised()),100,at,zone,77L,OP_A,"Fixture",s.definitionId(),s.categoryCode(),"ZZZ","fixture",null,List.of()));
        schools.put(id,school);asSetup();return id;
    }
    void setDefault(int hours){asSetup();service.setTimingDefault(scope.definitionId(),scope.categoryCode(),scope.customised(),1,Sla.hours(hours));}
    List<OrderDateAlertRepository.Entry> events(String id){asSetup();return transactions.execute(x->{orders.applyBypassScope();return alerts.history(id);}).reversed();}
    int pending(){return owner.sql("SELECT count(*) FROM workflow.workflow_sla_date_changes WHERE status='PENDING'").query(Integer.class).single();}
    void due(){owner.sql("UPDATE workflow.workflow_sla_date_changes SET next_attempt_at=now()-interval '1 second',claim_until=NULL WHERE status='PENDING'").update();}

    @Test void oldRuntimeTimingWritersAreFencedForBothCompatibilityAndDeployedRoles() throws Exception {
        asSetup();var revision=transactions.execute(x->{
            var compiler=new WorkflowConfigurationCompiler();var draft=configs.create(scope,compiler.seed(scope),Protection.FULL,SUPER);
            return configs.publish(draft.id(),0,null,SUPER,compiler);
        });
        String id=place(scope,198,revision.publishedAt().plusSeconds(1),"Asia/Kolkata");
        try(var connection=java.sql.DriverManager.getConnection(PG.getJdbcUrl(),"owner","owner");var statement=connection.createStatement()){
            statement.execute("CREATE ROLE ims_operations_rt LOGIN PASSWORD 'fixture' NOINHERIT NOCREATEROLE NOCREATEDB NOBYPASSRLS");
            statement.execute("GRANT USAGE ON SCHEMA workflow TO ims_operations_rt");
            statement.execute("GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA workflow TO ims_operations_rt");
            statement.execute("GRANT USAGE,SELECT ON ALL SEQUENCES IN SCHEMA workflow TO ims_operations_rt");
        }
        String stage=revision.compiled().stageKeys().get(1),rev=revision.id().toString(),cat=scope.categoryCode();
        owner.sql("INSERT INTO workflow.workflow_revision_school_sla(revision_id,category_code,stage_key,school_id,sla_value,sla_unit,updated_by) VALUES(CAST(:rev AS uuid),:cat,:stage,198,24,'HOURS',:actor)")
                .param("rev",rev).param("cat",cat).param("stage",stage).param("actor",SUPER).update();
        var mutations=List.of(
            "UPDATE workflow.workflow_revision_step_sla SET sla_value=48,sla_unit='HOURS' WHERE revision_id='"+rev+"' AND category_code='"+cat+"' AND step_order=1",
            "INSERT INTO workflow.workflow_revision_school_sla(revision_id,category_code,stage_key,school_id,sla_value,sla_unit,updated_by) VALUES('"+rev+"','"+cat+"','"+stage+"',199,48,'HOURS',77)",
            "UPDATE workflow.workflow_revision_school_sla SET sla_value=48 WHERE revision_id='"+rev+"' AND category_code='"+cat+"' AND school_id=198",
            "DELETE FROM workflow.workflow_revision_school_sla WHERE revision_id='"+rev+"' AND category_code='"+cat+"' AND school_id=198");
        for(String role:List.of("app_rt","ims_operations_rt"))for(String sql:mutations){
            try(var connection=java.sql.DriverManager.getConnection(PG.getJdbcUrl(),role,role.equals("app_rt")?"app_rt":"fixture");var statement=connection.createStatement()){
                connection.setAutoCommit(false);
                statement.execute("SET LOCAL app.bypass_rls='on'");statement.execute("SET LOCAL app.workflow_configuration='v1'");
                statement.execute("SET LOCAL app.workflow_revision_timings='v1'");statement.execute("SET LOCAL app.workflow_sla_date_capture=''");
                var error=assertThrows(java.sql.SQLException.class,()->statement.executeUpdate(sql),role+" old writer must fail closed");
                assertEquals("55000",error.getSQLState());assertTrue(error.getMessage().contains("SLA alert capture owner required"));
                connection.rollback();
            }
        }
        // The new writer still commits the timing and its captured event atomically.
        transactions.executeWithoutResult(x->configs.timings().setSchool(scope,revision,198,stage,0,Sla.hours(72),SUPER));
        resolver.resolve(10);assertEquals(1,events(id).size());
    }

    @Test void defaultFanoutUsesCatalogueRequiredDateAndLeavesActiveDeadlineFixed(){
        String a=place(71),b=place(72);required.put(b,"2026-12-25");
        var due=service.view(a).steps().getFirst().dueAt();setDefault(48);assertEquals(2,pending());
        assertEquals(2,resolver.resolve(10));assertEquals(0,pending());
        var event=events(a).getFirst().event();assertEquals("2026-12-15",event.oldDate());assertEquals("2026-12-16",event.newDate());
        assertTrue(events(b).isEmpty());assertEquals(due,service.view(a).steps().getFirst().dueAt());
        assertEquals("SLA_TIMING",owner.sql("SELECT source FROM workflow.order_date_alerts WHERE event_id=:id").param("id",event.eventId()).query(String.class).single());
    }
    @Test void schoolOverrideResetAndDefaultUnderExplicitNoTimerDoNotInventAlerts(){
        String a=place(73),b=place(74);asSetup();
        service.setTimingSlot(73,scope.definitionId(),scope.categoryCode(),null,1,null);
        resolver.resolve(10);assertNull(events(a).getFirst().event().newDate());
        setDefault(48);resolver.resolve(10);assertEquals(1,events(a).size());assertEquals(1,events(b).size());
        asSetup();service.clearTimingSlot(73,scope.definitionId(),scope.categoryCode(),null,1);resolver.resolve(10);
        var reset=events(a).getLast().event();assertNull(reset.oldDate());assertEquals("2026-12-16",reset.newDate());
        int calls=mockingDetails(peer).getInvocations().size();
        asSetup();service.clearTimingSlot(73,scope.definitionId(),scope.categoryCode(),null,1);setDefault(48);resolver.resolve(10);
        assertEquals(2,events(a).size());assertEquals(calls,mockingDetails(peer).getInvocations().size());
    }
    @Test void peerFailureColdResolverAndLaterEditPreserveBothIntermediateFactsAndOriginalTime(){
        String id=place(75);setDefault(48);
        Instant occurred=owner.sql("SELECT occurred_at FROM workflow.workflow_sla_date_changes WHERE order_id=:id AND status='PENDING'").param("id",id).query(OffsetDateTime.class).single().toInstant();
        when(peer.whatsappContext(id)).thenThrow(new IllegalStateException("fixture peer outage"));
        assertEquals(0,resolver.resolve(10));assertEquals(1,pending());setDefault(72);assertEquals(2,pending());
        doReturn(new CatalogOrderGateway.WhatsappContext(id,75,"Fixture",null,null,"ORDER_DETAILS")).when(peer).whatsappContext(id);due();
        assertEquals(2,freshResolver().resolve(10));var rows=events(id);assertEquals(2,rows.size());
        assertEquals(List.of("2026-12-15","2026-12-16"),rows.stream().map(v->v.event().oldDate()).toList());
        assertEquals(List.of("2026-12-16","2026-12-17"),rows.stream().map(v->v.event().newDate()).toList());assertEquals(occurred,rows.getFirst().event().occurredAt());
    }
    @Test void malformedOrMissingContextRetriesAndClosedOrFinishedOrdersNeverEmit(){
        String id=place(76);setDefault(48);
        when(peer.whatsappContext(id)).thenReturn(new CatalogOrderGateway.WhatsappContext(id,76,"Fixture",null,"bad-date","ORDER_DETAILS"));
        assertEquals(0,resolver.resolve(10));assertEquals(1,pending());assertTrue(events(id).isEmpty());
        when(peer.whatsappContext(id)).thenReturn(null);due();assertEquals(0,resolver.resolve(10));assertEquals(1,pending());
        int timing=72;
        for(String closed:List.of("CANCELLED","DELIVERED","FULFILLED","REJECTED","RETURNED","COMPLETED")){
            setDefault(timing);timing=timing==72?48:72;
            when(peer.whatsappContext(id)).thenReturn(new CatalogOrderGateway.WhatsappContext(id,76,"Fixture",null,null,closed));due();resolver.resolve(10);assertTrue(events(id).isEmpty());
        }
        resolver.resolve(10);assertTrue(events(id).isEmpty());
        String finished=place(77);owner.sql("UPDATE workflow.workflow_instances SET status='COMPLETED' WHERE id=(SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id)").param("id",finished).update();
        setDefault(72);assertEquals(1,pending(),"Only the still-open local order may be captured");resolver.resolve(10);assertTrue(events(finished).isEmpty());
    }
    @Test void sameCalendarEstimateAndIdenticalNoTimerWritesSkipWithoutCatalogueReads(){
        String id=place(78);asSetup();service.setTimingDefault(scope.definitionId(),scope.categoryCode(),null,1,Sla.hours(25));
        resolver.resolve(10);assertTrue(events(id).isEmpty());verifyNoInteractions(peer);
        service.setTimingSlot(78,scope.definitionId(),scope.categoryCode(),null,2,null);resolver.resolve(10);verifyNoInteractions(peer);
        assertEquals(0,pending());
    }
    @Test void rollbackCannotLeaveTimingEditsWithoutSnapshotsOrSnapshotsWithoutEdits(){
        String id=place(79);long count=owner.sql("SELECT count(*) FROM workflow.workflow_sla_date_changes").query(Long.class).single();
        assertThrows(RuntimeException.class,()->transactions.executeWithoutResult(x->{asSetup();orders.timings().setDefault(new com.custoking.ims.operationsservice.application.orderworkflow.timing.WorkflowTimingScope(scope.definitionId(),scope.categoryCode(),null),1,Sla.hours(48),SUPER);throw new IllegalStateException("rollback");}));
        assertEquals(count,owner.sql("SELECT count(*) FROM workflow.workflow_sla_date_changes").query(Long.class).single());
        assertEquals("2026-12-15",service.view(id).slaCompletionDate().toString());
    }
    @Test void concurrentProfileEditsSerializeOldAndNewSnapshots()throws Exception{
        String id=place(80);var start=new CountDownLatch(1);var executor=Executors.newFixedThreadPool(2);
        try{
            Callable<Void> a=()->{start.await();try{setDefault(48);}finally{TenantContext.clear();}return null;};
            Callable<Void> b=()->{start.await();try{setDefault(72);}finally{TenantContext.clear();}return null;};
            var first=executor.submit(a);var second=executor.submit(b);start.countDown();first.get(15,TimeUnit.SECONDS);second.get(15,TimeUnit.SECONDS);
        }finally{executor.shutdownNow();}
        assertEquals(2,resolver.resolve(10));var facts=events(id);assertEquals(2,facts.size());
        assertEquals("2026-12-15",facts.getFirst().event().oldDate());assertEquals(facts.getFirst().event().newDate(),facts.getLast().event().oldDate());
    }
    @Test void boundedResolutionUsesStableUuidForLostRelayResponseAndPreservesLateness(){
        String id=place(81);setDefault(48);resolver.resolve(10);OrderDateAlertEvent fact=events(id).getFirst().event();
        var platform=mock(PlatformDateAlertClient.class);doThrow(new IllegalStateException("lost reply")).doNothing().when(platform).enqueue(any());
        var relay=new OrderDateAlertRelay(alerts,orders,platform,transactions.getTransactionManager());assertEquals(0,relay.drain(1));
        owner.sql("UPDATE workflow.order_date_alerts SET next_attempt_at=now()-interval '1 second' WHERE event_id=:id").param("id",fact.eventId()).update();
        assertEquals(1,relay.drain(1));verify(platform,times(2)).enqueue(fact);
        for(int i=0;i<11;i++)place(100+i);setDefault(72);assertEquals(10,resolver.resolve(10));assertEquals(2,pending());
        owner.sql("UPDATE workflow.workflow_sla_date_changes SET occurred_at=now()-interval '16 minutes' WHERE status='PENDING'").update();
        resolver.resolve(10);var last=events(schools.keySet().stream().filter(k->!events(k).isEmpty()&&events(k).getLast().event().occurredAt().isBefore(Instant.now().minusSeconds(900))).findFirst().orElseThrow()).getLast().event();
        assertTrue(last.occurredAt().isBefore(Instant.now().minusSeconds(900)),"Resolution does not refresh the Telegram lateness timestamp");
    }
    @Test void customPhysicalStagesAndRevisionSchoolResetStayOnThePinnedRevision(){
        var compiler=new WorkflowConfigurationCompiler();asSetup();
        var revision=transactions.execute(x->{
            var doc=compiler.seed(scope);var stages=new ArrayList<>(doc.stages());
            stages.add(stages.size()-1,compiler.newStage("Custom preparation",Phase.PRODUCTION));
            var extra=compiler.newStage("Custom finishing",Phase.PRODUCTION);
            extra=new Stage(extra.key(),extra.spec().withDefaultSla(Sla.hours(24)),List.of(),List.of(),Map.of(),List.of(),null);
            stages.add(stages.size()-1,extra);
            var draft=configs.create(scope,new Document(doc.name(),doc.introMessage(),stages),Protection.FULL,SUPER);
            return configs.publish(draft.id(),0,null,SUPER,compiler);
        });
        String a=place(scope,180,revision.publishedAt().plusSeconds(1),"Asia/Kolkata");
        String key=revision.compiled().document().stages().stream().filter(s->s.spec().title().equals("Custom finishing")).findFirst().orElseThrow().key();
        int step=revision.compiled().stageKeys().entrySet().stream().filter(e->e.getValue().equals(key)).findFirst().orElseThrow().getKey();
        assertTrue(step>9,"The custom step is absent from the legacy general definition");
        var old=service.runtime(a).view().slaCompletionDate();
        asSetup();var second=transactions.execute(x->{var draft=configs.create(scope,revision.compiled().document(),Protection.FULL,SUPER);return configs.publish(draft.id(),0,revision.id(),SUPER,compiler);});
        String b=place(scope,181,second.publishedAt().plusSeconds(1),"Asia/Kolkata");var unchanged=service.runtime(b).view().slaCompletionDate();asSetup();
        transactions.executeWithoutResult(x->configs.timings().setDefault(scope,revision,key,0,Sla.hours(72),SUPER));
        resolver.resolve(10);assertEquals(old.toString(),events(a).getFirst().event().oldDate());
        assertEquals(service.runtime(a).view().slaCompletionDate().toString(),events(a).getFirst().event().newDate());
        assertTrue(events(b).isEmpty());assertEquals(unchanged,service.runtime(b).view().slaCompletionDate());
        transactions.executeWithoutResult(x->configs.timings().setSchool(scope,revision,180,key,1,null,SUPER));resolver.resolve(10);
        assertEquals(service.runtime(a).view().slaCompletionDate().toString(),events(a).getLast().event().newDate());
        transactions.executeWithoutResult(x->configs.timings().clearSchool(scope,revision,180,key,2,SUPER));resolver.resolve(10);
        assertEquals(3,events(a).size());assertEquals(service.runtime(a).view().slaCompletionDate().toString(),events(a).getLast().event().newDate());
        // The current assignee can sit on a stage which has no position in the base template.
        transactions.executeWithoutResult(x->{
            orders.applyBypassScope();configs.timings().slots(scope,revision,180L);var tracker=orders.findByOrder(a,true).orElseThrow();
            jdbc.sql("UPDATE workflow.workflow_instance_steps SET status='COMPLETED',started_at=coalesce(started_at,clock_timestamp()),completed_at=clock_timestamp(),completed_by=:operator WHERE instance_id=:instance AND step_order<:step")
                    .param("operator",OP_A).param("instance",tracker.instanceId()).param("step",step).update();
            orders.activateStep(tracker.instanceId(),step,OffsetDateTime.now(),null);orders.assignStep(tracker.instanceId(),step,OP_A,SUPER);
            jdbc.sql("UPDATE workflow.workflow_instances SET current_step=:step WHERE id=:instance").param("step",step).param("instance",tracker.instanceId()).update();
        });
        var directory=mock(OperatorDirectoryClient.class);
        when(directory.whatsappRecipients(anyLong(),anyString(),any())).thenReturn(List.of(new OperatorDirectoryClient.WhatsappContact(OP_A,"Operator","OPERATIONS",null,false,1,null)));
        var policy=new OrderDateAlertPolicy(transactions,orders,alerts,new OrderWhatsappConsentRepository(jdbc,"workflow"),peer,directory,TEMPLATES,new StaffNames(ids->Map.of(),CLOCK));
        policy.configureRuntime(new WorkflowRuntimeResolver(configs,orders));var event=events(a).getLast().event();
        assertTrue(policy.resolve(a,event.eventId()).recipients().stream().anyMatch(r->r.key().equals("OPERATOR:"+OP_A)&&r.identityEligible()));
        owner.sql("UPDATE workflow.workflow_instance_steps SET assignee_user_id=111 WHERE instance_id=(SELECT instance_id FROM workflow.workflow_notebook_trackers WHERE order_id=:id) AND step_order=:step").param("id",a).param("step",step).update();
        assertFalse(policy.resolve(a,event.eventId()).recipients().stream().filter(r->r.key().equals("OPERATOR:"+OP_A)).findFirst().orElseThrow().identityEligible());
    }
    @Test void notebookVariantFullPathAndWorkingDaysUseTheSchoolTimezone(){
        scope=new Scope(NB,"NOTEBOOKS",false);asSetup();
        for(boolean customised:List.of(false,true)){
            var template=service.timingTemplate(NB,"NOTEBOOKS",customised);
            for(var step:template.pathFor(customised))service.setTimingDefault(NB,"NOTEBOOKS",customised,step.order(),null);
            service.setTimingDefault(NB,"NOTEBOOKS",customised,1,customised?Sla.hours(24):Sla.workingDays(1));
        }
        service.setTimingDefault(NB,"NOTEBOOKS",false,5,Sla.hours(2));
        var placed=OffsetDateTime.parse("2026-12-18T23:00:00-05:00");
        String plain=place(scope,182,placed,"America/New_York");String custom=place(new Scope(NB,"NOTEBOOKS",true),183,placed,"America/New_York");
        assertEquals(LocalDate.parse("2026-12-22"),service.view(plain).slaCompletionDate());
        service.setTimingSlot(182,NB,"NOTEBOOKS",false,5,Sla.hours(26));resolver.resolve(10);
        var fact=events(plain).getFirst().event();assertEquals("2026-12-22",fact.oldDate());assertEquals("2026-12-23",fact.newDate());assertTrue(events(custom).isEmpty());
        service.setTimingDefault(NB,"NOTEBOOKS",false,5,Sla.hours(50));resolver.resolve(10);assertEquals(1,events(plain).size());
        service.clearTimingSlot(182,NB,"NOTEBOOKS",false,5);resolver.resolve(10);assertEquals("2026-12-24",events(plain).getLast().event().newDate());
    }
    @Test void aCrashedLeaseBlocksItsOrderUntilExpiryAndQueueFactsRetainRuntimeAcl(){
        String id=place(184);setDefault(48);setDefault(72);
        var queue=new WorkflowSlaDateChangeRepository(jdbc,MAPPER,"workflow");
        var claim=transactions.execute(x->{orders.applyBypassScope();return queue.claim().orElseThrow();});
        assertEquals(0,resolver.resolve(10));verifyNoInteractions(peer);
        owner.sql("UPDATE workflow.workflow_sla_date_changes SET claim_until=now()-interval '1 second' WHERE id=:id").param("id",claim.id()).update();
        assertEquals(2,freshResolver().resolve(10));assertEquals(claim.eventId(),events(id).getFirst().event().eventId());
        asSetup();assertThrows(RuntimeException.class,()->transactions.executeWithoutResult(x->jdbc.sql("UPDATE workflow.workflow_sla_date_changes SET before_slas='[]'::jsonb WHERE id=:id").param("id",claim.id()).update()));
        assertThrows(RuntimeException.class,()->transactions.executeWithoutResult(x->jdbc.sql("UPDATE workflow.workflow_sla_date_changes SET after_slas='[]'::jsonb WHERE id=:id").param("id",claim.id()).update()));
        asSchoolAdmin(9999);int hidden=transactions.execute(x->jdbc.sql("SELECT count(*) FROM workflow.workflow_sla_date_changes WHERE order_id=:id").param("id",id).query(Integer.class).single());assertEquals(0,hidden);
    }
    @Test void sharedCompatibilityDefaultSchoolAndResetProduceTheSameFacts(){
        scope=new Scope(WorkflowTemplates.FLEX,"FLEX",null);asSetup();
        for(var stage:TEMPLATES.find(scope.definitionId()).orElseThrow().steps())service.setDefaultSla(scope.definitionId(),stage.order(),stage.order()==1?Sla.hours(24):null);
        String id=place(185);service.setDefaultSla(scope.definitionId(),1,Sla.hours(48));resolver.resolve(10);
        assertEquals("2026-12-16",events(id).getLast().event().newDate());
        service.setTimeSlot(185,scope.definitionId(),1,null);resolver.resolve(10);assertNull(events(id).getLast().event().newDate());
        service.clearTimeSlot(185,scope.definitionId(),1);resolver.resolve(10);assertEquals("2026-12-16",events(id).getLast().event().newDate());
    }
    @Test void migrationPreviewAndTimingWriteWaitInTheSameScopeThenTrackerOrder()throws Exception{
        String id=place(186);var compiler=new WorkflowConfigurationCompiler();asSetup();
        var target=transactions.execute(x->{var draft=configs.create(scope,compiler.seed(scope),Protection.FULL,SUPER);return configs.publish(draft.id(),0,null,SUPER,compiler);});
        var rows=spy(new WorkflowMigrationRepository(jdbc,MAPPER,"workflow"));
        var locked=new CountDownLatch(1);var release=new CountDownLatch(1);
        doAnswer(call->{locked.countDown();assertTrue(release.await(10,TimeUnit.SECONDS));return call.callRealMethod();}).when(rows).callbacks(anyLong());
        doReturn(List.of()).when(peer).draftImages(id);
        var migration=new WorkflowMigrationService(rows,configs,orders,new WorkflowRuntimeResolver(configs,orders),peer,statuses,transactions);
        var executor=Executors.newFixedThreadPool(2);
        try{
            var preview=executor.submit(()->{asSetup();try{return migration.preview(target.id(),List.of(id));}finally{TenantContext.clear();}});
            assertTrue(locked.await(10,TimeUnit.SECONDS));
            var write=executor.submit(()->{asSetup();try{return transactions.execute(x->configs.timings().setDefault(scope,target,target.compiled().stageKeys().get(1),0,Sla.hours(48),SUPER));}finally{TenantContext.clear();}});
            release.countDown();assertEquals(1,preview.get(15,TimeUnit.SECONDS).orders().size());assertEquals(1L,write.get(15,TimeUnit.SECONDS));
        }finally{release.countDown();executor.shutdownNow();}
    }
}
