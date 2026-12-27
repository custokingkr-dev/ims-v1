package com.custoking.ims.operationsservice.application;

import com.custoking.ims.operationsservice.application.production.ProductionExecution;
import com.custoking.ims.operationsservice.application.production.ProductionExecution.*;
import com.custoking.ims.operationsservice.infrastructure.*;
import com.custoking.ims.operationsservice.persistence.*;
import com.custoking.ims.operationsservice.outbox.OutboxWriter;
import com.custoking.ims.operationsservice.security.TenantContext;
import org.junit.jupiter.api.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.custoking.ims.operationsservice.application.OrderWorkflowServiceIntegrationTest.*;

class ProductionExecutionIntegrationTest {
    static ProductionExecutionRepository productionRepo;static ProductionExecutionService production;static CatalogOrderGateway peer;static OperatorDirectoryClient directory;
    static final String A=UUID.randomUUID().toString(),B=UUID.randomUUID().toString(),C=UUID.randomUUID().toString();
    @BeforeAll static void start()throws Exception{setUp();owner.sql("CREATE SCHEMA firefighting").update();owner.sql("GRANT USAGE ON SCHEMA firefighting TO app_rt").update();owner.sql("CREATE TABLE firefighting.outbox_events(id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,event_key text UNIQUE,event_type text,aggregate_type text,aggregate_id text,school_id bigint,payload jsonb,trace_parent text,trace_state text)").update();var jdbc=org.springframework.jdbc.core.simple.JdbcClient.create(dataSource);productionRepo=new ProductionExecutionRepository(jdbc,MAPPER,"workflow");peer=mock(CatalogOrderGateway.class);directory=mock(OperatorDirectoryClient.class);when(directory.eligible(anyLong(),anyLong(),anyString())).thenReturn(true);when(directory.whatsappRecipients(anyLong(),anyString(),any())).thenReturn(List.of());production=new ProductionExecutionService(productionRepo,new WorkflowRequestScope(jdbc),transactions,CLOCK,peer,statuses,new OutboxWriter(jdbc,MAPPER,"firefighting"),directory);production.configureVendors(VENDOR_LOOKUP);service.configureProduction(production);}
    @AfterAll static void stop(){tearDown();}
    @AfterEach void clear(){TenantContext.clear();now=PLACED.toInstant();}
    static Map<String,Object> facts(String category,String...types){var lines=new ArrayList<Map<String,Object>>();for(String type:types){String key=List.of(A,B,C).get(lines.size());lines.add(Map.of("lineKey",key,"lineNo",lines.size()+1,"bookCount",2,"optionSelections",Map.of("TIE_TYPE",type,"LENGTH","14"),"attributes",Map.of()));}if(lines.isEmpty())lines.add(Map.of("lineKey",A,"lineNo",1,"bookCount",2,"optionSelections",Map.of("STICKER_ONLY","YES"),"attributes",Map.of()));return Map.of("schemaVersion",1,"categoryCode",category,"lines",lines,"orderSelections",Map.of());}
    static OrderWorkflowService.CreateWorkflow command(String id,String category,String...types){return new OrderWorkflowService.CreateWorkflow(id,20,true,Math.max(1,types.length)*2,PLACED,"Asia/Kolkata",OP_A,OP_A,"School 20",GENERAL,category,category,"item",id,List.of(),0L,"AWARDS_V1",facts(category,types));}
    static String createProduction(String category,String...types){String id="AW-"+UUID.randomUUID();production.create(command(id,category,types));asSetup();return id;}
    static Group group(String id){return production.machineSnapshot(id).orElseThrow();}
    static Action commandAction(Group g,String track,Map<String,Object> values){var t=ProductionExecution.track(g,track);var s=t.stages.stream().filter(x->x.status.equals("ACTIVE")).findFirst().orElseThrow();return new Action(s.approvalRole==null?"COMPLETE":"APPROVE",s.version,UUID.randomUUID(),values,null);}
    static Map<String,Object> satisfied(Track t,Stage s){var v=new LinkedHashMap<String,Object>();s.checks.forEach(c->v.put(c.key(),true));s.fields.forEach(f->v.put(f.key(),switch(f.type()){case "NUMBER"->s.expectedCounts.containsKey(f.key())?s.expectedCounts.get(f.key()):t.counts.get(f.key().substring(6));case "SELECT"->f.options().getFirst();case "DATE"->"2026-12-16";case "URL"->"https://example.test/evidence";default->"1";}));return v;}
    static void advance(String id,String key){var g=group(id);var t=ProductionExecution.track(g,key);var s=t.stages.stream().filter(x->x.status.equals("ACTIVE")).findFirst().orElseThrow();production.action(id,key,s.key,commandAction(g,key,satisfied(t,s)));}
    @Test void atomicallyCreatesAllTracksAndRejectsChangedComposition(){var id=createProduction("TIES","READYMADE","CLOTH","SATIN");assertEquals(3,group(id).tracks.size());assertFalse(production.create(command(id,"TIES","READYMADE","CLOTH","SATIN")).created());assertThrows(org.springframework.web.server.ResponseStatusException.class,()->production.create(command(id,"TIES","READYMADE")));assertEquals(0,owner.sql("SELECT count(*) FROM workflow.workflow_notebook_trackers WHERE order_id=:id").param("id",id).query(Integer.class).single());}
    @Test void siblingActionsSerializeWithoutLosingProgressOrCompletingOrder()throws Exception{var id=createProduction("TIES","READYMADE","CLOTH");var start=new CountDownLatch(1);try(var executor=Executors.newFixedThreadPool(2)){var first=executor.submit(()->{start.await();asSetup();advance(id,"READYMADE");TenantContext.clear();return true;});var second=executor.submit(()->{start.await();asSetup();advance(id,"COTTON");TenantContext.clear();return true;});start.countDown();assertTrue(first.get(10,TimeUnit.SECONDS));assertTrue(second.get(10,TimeUnit.SECONDS));}assertEquals(2,group(id).version);assertTrue(group(id).tracks.stream().allMatch(t->t.stages.getFirst().status.equals("COMPLETED")));assertEquals("IN_PROGRESS",group(id).status);assertFalse(PUSHED.stream().anyMatch(p->p.equals(id+":COMPLETED")));}
    @Test void allFiveCompletePathsEnforceEveryGateAndExactReviewer(){for(String category:List.of("MEDALS","TROPHIES","TIES")){var id=category.equals("TIES")?createProduction(category,"READYMADE","CLOTH","SATIN"):createProduction(category);when(peer.draftImages(id)).thenReturn(List.of(new CatalogOrderGateway.DraftImage(1,"image/png","a",UUID.fromString(A),"a","DESIGN"),new CatalogOrderGateway.DraftImage(2,"image/png","b",UUID.fromString(B),"b","DESIGN"),new CatalogOrderGateway.DraftImage(3,"image/png","c",UUID.fromString(C),"c","DESIGN")));for(var track:group(id).tracks){while(true){var t=ProductionExecution.track(group(id),track.key);var active=t.stages.stream().filter(s->s.status.equals("ACTIVE")).findFirst();if(active.isEmpty())break;var s=active.get();assertThrows(org.springframework.web.server.ResponseStatusException.class,()->production.action(id,t.key,s.key,new Action(s.approvalRole==null?"COMPLETE":"APPROVE",s.version,UUID.randomUUID(),Map.of(),null)),s.key+" must reject absent checks");if(s.approvalRole!=null){asSuper();assertThrows(org.springframework.web.server.ResponseStatusException.class,()->advance(id,t.key));asSetup();}advance(id,t.key);}if(!track.key.equals(group(id).tracks.getLast().key))assertEquals("IN_PROGRESS",group(id).status);}assertEquals("COMPLETED",group(id).status);assertEquals(1,PUSHED.stream().filter(p->p.equals(id+":COMPLETED")).count());}}
    @Test
    void reservedBillingBlocksEveryTrackUntilTheSingleInvoiceIsSent() {
        var id = createProduction("TIES", "READYMADE", "CLOTH");
        var revisions = group(id).tracks.stream().map(track -> track.revisionId).toList();
        when(peer.quotationStatus(id)).thenReturn(new CatalogOrderGateway.QuotationStatus(
                null, false, false, false, 10L, "TIES", "ORDER_DETAILS", null, null));
        var enrollment = new OrderDetailsBillingEnrollment(service, production, peer);
        var preview = enrollment.preview(id);
        assertTrue(preview.blockers().isEmpty());
        assertFalse(preview.enrolled());
        org.mockito.Mockito.doAnswer(invocation -> {
            when(peer.quotationStatus(id)).thenReturn(new CatalogOrderGateway.QuotationStatus(
                    "DRAFT", false, true, false, 11L, "TIES", "ORDER_DETAILS", null, null));
            return null;
        }).when(peer).enrollOrderDetailsBilling(eq(id), eq(10L), anyLong());
        assertTrue(enrollment.apply(id, new OrderDetailsBillingEnrollment.Approval(preview.workflowVersion(), 10L)).enrolled());
        assertTrue(group(id).orderDetailsBilling);
        assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> advance(id, "READYMADE"));
        assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> advance(id, "COTTON"));

        var facts = new LinkedHashMap<>(facts("TIES", "READYMADE", "CLOTH"));
        var lines = new ArrayList<Map<String, Object>>();
        for (var entry : (List<?>) facts.get("lines")) {
            var line = new LinkedHashMap<String, Object>();
            ((Map<?, ?>) entry).forEach((key, value) -> line.put(key.toString(), value));
            line.put("bookCount", 3);
            lines.add(line);
        }
        facts.put("lines", lines);
        when(peer.quotationStatus(id)).thenReturn(new CatalogOrderGateway.QuotationStatus(
                "INVOICED", true, true, true, 16L, "TIES", "ORDER_DETAILS", 6, facts));
        advance(id, "READYMADE");
        advance(id, "COTTON");
        var after = group(id);
        assertEquals(6, after.orderedCount);
        assertEquals(revisions, after.tracks.stream().map(track -> track.revisionId).toList());
        assertTrue(after.tracks.stream().allMatch(track -> "COMPLETED".equals(track.stages.getFirst().status)));
    }

    @Test
    void anImmutableLegacyInvoiceAllowsAnUnappliedReservationToBeReleased() {
        var id = createProduction("TROPHIES");
        when(peer.quotationStatus(id)).thenReturn(new CatalogOrderGateway.QuotationStatus(
                "DRAFT", false, false, false, 10L, "TROPHIES", "ORDER_DETAILS", null, null));
        var enrollment = new OrderDetailsBillingEnrollment(service, production, peer);
        var before = enrollment.preview(id);
        org.mockito.Mockito.doThrow(new IllegalStateException("Catalogue unavailable"))
                .when(peer).enrollOrderDetailsBilling(eq(id), eq(10L), anyLong());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> enrollment.apply(id, new OrderDetailsBillingEnrollment.Approval(before.workflowVersion(), 10L)));
        assertTrue(group(id).orderDetailsBilling);
        var retry = enrollment.preview(id);
        assertFalse(retry.releaseAvailable());

        when(peer.quotationStatus(id)).thenReturn(new CatalogOrderGateway.QuotationStatus(
                "INVOICED", true, false, false, 11L, "TROPHIES", "ORDER_DETAILS", null, null));
        var blocked = enrollment.preview(id);
        assertTrue(blocked.releaseAvailable());
        assertFalse(enrollment.apply(id, new OrderDetailsBillingEnrollment.Approval(blocked.workflowVersion(), 11L, true)).reserved());
        assertFalse(group(id).orderDetailsBilling);
        advance(id, "STANDARD");
        assertEquals("COMPLETED", group(id).tracks.getFirst().stages.getFirst().status);
    }

    @Test void requestReplayHasOneHistoryAndConflictingPayloadIsRejected(){var id=createProduction("TROPHIES");var a=new Action("SAVE",0,UUID.randomUUID(),Map.of("designsVerified",true),null);production.action(id,"STANDARD","ORDER_DETAILS",a);production.action(id,"STANDARD","ORDER_DETAILS",a);assertEquals(1,group(id).history.size());assertEquals(1,group(id).version);assertThrows(org.springframework.web.server.ResponseStatusException.class,()->production.action(id,"STANDARD","ORDER_DETAILS",new Action("SAVE",0,a.requestId(),Map.of(),null)));}
    @Test void actualForcedRlsAndCategoryScopeHideForeignOrders(){var id=createProduction("TROPHIES");asOperator(OP_B,99L);assertEquals(404,assertThrows(org.springframework.web.server.ResponseStatusException.class,()->production.view(id)).getStatusCode().value());TenantContext.set(new TenantContext(OP_B,"op@test","OPERATIONS",null,null,ITEM_ONLY,Set.of(),Set.of("20:MEDALS")));assertEquals(404,assertThrows(org.springframework.web.server.ResponseStatusException.class,()->production.view(id)).getStatusCode().value());assertEquals(0L,(long)transactions.execute(x->{new WorkflowRequestScope(org.springframework.jdbc.core.simple.JdbcClient.create(dataSource)).applyOperatorScope();return productionRepo.list().stream().filter(g->g.schoolId==99).count();}));asSetup();assertEquals(id,production.view(id).get("orderId"));}
    @Test void exactMemberDesignReceiptFreezesActionsAndOnlyTouchesItsTrack(){var id=createProduction("TIES","READYMADE","CLOTH");var g=group(id);var t=g.tracks.getFirst();var request=UUID.randomUUID();assertFalse(production.designAccess(id,OP_A,"OPERATIONS",t.revisionId,UUID.randomUUID()).allowed());assertTrue(production.reserveDesign(id,request,OP_A,"OPERATIONS",t.revisionId,UUID.fromString(A)).allowed());assertThrows(org.springframework.web.server.ResponseStatusException.class,()->advance(id,"COTTON"));assertThrows(org.springframework.web.server.ResponseStatusException.class,()->production.finishDesign(id,request,"COMMITTED",1,UUID.fromString(B)));production.finishDesign(id,request,"COMMITTED",1,UUID.fromString(A));assertEquals(0,group(id).tracks.get(1).version);assertEquals(0,group(id).tracks.get(1).stages.getFirst().version);assertEquals(1,group(id).tracks.getFirst().version);production.finishDesign(id,request,"COMMITTED",1,UUID.fromString(A));assertEquals(1,group(id).version);}
    @Test void publishedRevisionIsImmutableAndLateCreationPinsPlacementRevision(){asSetup();now=PLACED.plusHours(1).toInstant();var profile=(Profile)((List<?>)production.templates(null).get("profiles")).stream().filter(p->((Profile)p).key().equals("TROPHIES")).findFirst().orElseThrow();var stages=new ArrayList<>(profile.stages());var first=stages.getFirst();stages.set(0,new StageDefinition(first.key(),first.title(),10,first.fields(),first.checks(),first.approvalRole()));var request=new ProductionExecutionService.ProfileChange(profile.version(),UUID.randomUUID(),stages,null);var published=production.publish(profile.key(),request);assertEquals(published.revisionId(),production.publish(profile.key(),request).revisionId());var id=createProduction("TROPHIES");assertEquals(profile.revisionId(),group(id).tracks.getFirst().revisionId);assertThrows(org.springframework.dao.DataAccessException.class,()->transactions.executeWithoutResult(x->{productionRepo.bypass();org.springframework.jdbc.core.simple.JdbcClient.create(dataSource).sql("UPDATE workflow.workflow_production_profiles SET document='{}'").update();}));}
    @Test void migrationPreviewAndApplyRetainCompletedProofMembershipAndActiveDue(){var id=createProduction("TROPHIES");advance(id,"STANDARD");var before=group(id);now=PLACED.plusHours(2).toInstant();var profile=(Profile)((List<?>)production.templates(null).get("profiles")).stream().filter(p->((Profile)p).key().equals("TROPHIES")).findFirst().orElseThrow();var stages=new ArrayList<>(profile.stages());var active=stages.get(1);stages.set(1,new StageDefinition(active.key(),active.title(),48,active.fields(),active.checks(),active.approvalRole()));var published=production.publish(profile.key(),new ProductionExecutionService.ProfileChange(profile.version(),UUID.randomUUID(),stages,null));var targets=Map.of("STANDARD",published.revisionId());var preview=production.migrationPreview(id,targets);assertEquals(true,preview.get("eligible"));var request=new ProductionExecutionService.MigrationChange(before.version,UUID.randomUUID(),preview.get("previewId").toString(),targets);production.migrationApply(id,request);var after=group(id);assertEquals(before.tracks.getFirst().stages.getFirst().data,after.tracks.getFirst().stages.getFirst().data);assertEquals(before.tracks.getFirst().stages.get(1).dueAt,after.tracks.getFirst().stages.get(1).dueAt);assertEquals(before.tracks.getFirst().lineKeys,after.tracks.getFirst().lineKeys);assertEquals(published.revisionId(),after.tracks.getFirst().revisionId);production.migrationApply(id,request);assertEquals(before.version+1,group(id).version);assertEquals(404,assertThrows(org.springframework.web.server.ResponseStatusException.class,()->production.migrationPreview("NO-SUCH-ORDER",Map.of())).getStatusCode().value());}
    @Test void requiredDateIsCapturedAndSchoolOverrideOnlyAffectsNewPlacement(){var id="AW-"+UUID.randomUUID();var cmd=command(id,"TROPHIES");var facts=new LinkedHashMap<>(cmd.productionFacts());facts.put("requiredByDate","2027-02-01");var withDate=new OrderWorkflowService.CreateWorkflow(cmd.orderId(),cmd.schoolId(),cmd.customised(),cmd.orderedCount(),cmd.placedAt(),cmd.timeZone(),cmd.placedBy(),cmd.assigneeUserId(),cmd.schoolName(),cmd.definitionId(),cmd.categoryCode(),cmd.itemCode(),cmd.itemNoun(),cmd.orderNumber(),cmd.importedProgress(),cmd.designGeneration(),cmd.productionProfile(),facts);production.create(withDate);assertEquals(java.time.LocalDate.parse("2027-02-01"),ProductionExecution.estimate(group(id)));}
    @Test void planningRejectsUnknownInactiveOrPrototypeVendorIds(){var id=createProduction("TROPHIES");advance(id,"STANDARD");var g=group(id);var s=g.tracks.getFirst().stages.get(1);assertThrows(org.springframework.web.server.ResponseStatusException.class,()->production.action(id,"STANDARD",s.key,new Action("SAVE",s.version,UUID.randomUUID(),Map.of("vendorIds","999999"),null)));}
    @Test void aggregateDateMigrationUsesExistingDeliveryQueueOnce(){var id=createProduction("TIES","READYMADE","CLOTH");var delivery=mock(PlatformDateAlertClient.class);production.configureDateDelivery(delivery);now=PLACED.plusHours(3).toInstant();var profile=(Profile)((List<?>)production.templates(null).get("profiles")).stream().filter(p->((Profile)p).key().equals("TIES_COTTON")).findFirst().orElseThrow();var stages=new ArrayList<>(profile.stages());var first=stages.getFirst();stages.set(0,new StageDefinition(first.key(),first.title(),74,first.fields(),first.checks(),first.approvalRole()));var target=production.publish(profile.key(),new ProductionExecutionService.ProfileChange(profile.version(),UUID.randomUUID(),stages,null));var preview=production.migrationPreview(id,Map.of("COTTON",target.revisionId()));var targets=(Map<String,UUID>)preview.get("targetRevisions");production.migrationApply(id,new ProductionExecutionService.MigrationChange(group(id).version,UUID.randomUUID(),preview.get("previewId").toString(),targets));assertEquals(1,group(id).dateAlerts.size());production.drainDateAlerts(5);production.drainDateAlerts(5);verify(delivery,times(1)).enqueue(argThat(event->event.orderId().equals(id)&&event.schoolId()==20));}
    @Test void consumesRealSerializedCataloguePlacementFacts()throws Exception{try(var input=getClass().getResourceAsStream("/production/canonical-school-core-trackers.json")){var commands=MAPPER.readValue(input,OrderWorkflowService.CreateWorkflow[].class);assertEquals(3,commands.length);for(var cmd:commands){assertTrue(production.create(cmd).created());assertFalse(production.create(cmd).created());assertEquals(ProductionExecution.canonical(cmd.productionFacts()),ProductionExecution.canonical(group(cmd.orderId()).facts));assertEquals(cmd.orderedCount(),group(cmd.orderId()).orderedCount);assertEquals(cmd.productionFacts().get("requiredByDate"),group(cmd.orderId()).requiredByDate);}assertEquals(3,group(commands[2].orderId()).tracks.size());}}
    @Test void aggregateOverdueOccurrenceIsDeduplicatedAtLocalMidnight(){var id=createProduction("TIES","READYMADE","CLOTH","SATIN");when(peer.whatsappContext(id)).thenReturn(new CatalogOrderGateway.WhatsappContext(id,20,"School",null,"2026-12-16","Processing","TIES",id,"Tie",OP_A,"Asia/Kolkata",1L));now=Instant.parse("2026-12-16T18:30:00Z");production.drainAutomation(100);production.drainAutomation(100);assertEquals(1,owner.sql("SELECT count(*) FROM firefighting.outbox_events WHERE aggregate_id=:id AND event_type='order.automation.v1'").param("id",id).query(Integer.class).single());var policy=production.automationPolicy(id,now,"ESTIMATED_COMPLETION_OVERDUE",20);assertEquals("2026-12-16",policy.completionDate());assertNotEquals("SUPPRESSED",policy.status());}
    @Test void dedicatedRuntimeCannotEditProfileHistoryOrOrderIdentity()throws Exception{var id=createProduction("TROPHIES");owner.sql("CREATE ROLE ims_operations_rt LOGIN PASSWORD 'test_rt' NOINHERIT NOCREATEROLE NOCREATEDB NOBYPASSRLS").update();try(var connection=java.sql.DriverManager.getConnection(PG.getJdbcUrl(),"owner","owner")){try(var statement=connection.createStatement();var input=new org.springframework.core.io.ClassPathResource("db/migration/workflow/afterMigrate__dedicated_runtime_acl.sql").getInputStream()){statement.execute(new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));}}try(var connection=java.sql.DriverManager.getConnection(PG.getJdbcUrl(),"ims_operations_rt","test_rt");var statement=connection.createStatement()){statement.execute("SET app.current_school_id='20'");statement.execute("SET app.production_execution='v1'");try(var rs=statement.executeQuery("SELECT count(*) FROM workflow.workflow_production_orders WHERE order_id='"+id+"'")){rs.next();assertEquals(1,rs.getInt(1));}assertThrows(java.sql.SQLException.class,()->statement.execute("UPDATE workflow.workflow_production_profiles SET document='{}'"));assertThrows(java.sql.SQLException.class,()->statement.execute("UPDATE workflow.workflow_production_orders SET school_id=99 WHERE order_id='"+id+"'"));}}
    @Test void authoritativeRequiredDateRemovalRestoresLongestPathEstimate(){var id="AW-"+UUID.randomUUID();var cmd=command(id,"TIES","READYMADE","CLOTH");var facts=new LinkedHashMap<>(cmd.productionFacts());facts.put("requiredByDate","2027-02-01");production.create(new OrderWorkflowService.CreateWorkflow(cmd.orderId(),cmd.schoolId(),cmd.customised(),cmd.orderedCount(),cmd.placedAt(),cmd.timeZone(),cmd.placedBy(),cmd.assigneeUserId(),cmd.schoolName(),cmd.definitionId(),cmd.categoryCode(),cmd.itemCode(),cmd.itemNoun(),cmd.orderNumber(),cmd.importedProgress(),cmd.designGeneration(),cmd.productionProfile(),facts));when(peer.whatsappContext(id)).thenReturn(new CatalogOrderGateway.WhatsappContext(id,20,"School",null,null,"Processing","TIES",id,"Tie",OP_A,"Asia/Kolkata",1L));var policy=production.automationPolicy(id,now,"ORDER_PLACED",20);assertEquals(PLACED.toInstant().plus(Duration.ofHours(198)).atZone(ZoneId.of("Asia/Kolkata")).toLocalDate().toString(),policy.completionDate());}
    @Test void verifiedReferenceTracksRequireExactOsaIntakeReopenBeforeReplacement(){for(String type:List.of("READYMADE","CLOTH")){var id=createProduction("TIES",type);var t=group(id).tracks.getFirst();advance(id,t.key);assertFalse(production.designAccess(id,OP_A,"OPERATIONS",t.revisionId,UUID.fromString(A)).allowed());assertFalse(production.reserveDesign(id,UUID.randomUUID(),OP_A,"OPERATIONS",t.revisionId,UUID.fromString(A)).allowed());var completed=group(id).tracks.getFirst().stages.getFirst();asSuper();assertThrows(org.springframework.web.server.ResponseStatusException.class,()->production.action(id,t.key,"ORDER_DETAILS",new Action("REOPEN",completed.version,UUID.randomUUID(),Map.of(),"Updated school reference")));asSetup();production.action(id,t.key,"ORDER_DETAILS",new Action("REOPEN",completed.version,UUID.randomUUID(),Map.of(),"Updated school reference"));assertTrue(production.designAccess(id,OP_A,"OPERATIONS",t.revisionId,UUID.fromString(A)).allowed());assertEquals("ACTIVE",group(id).tracks.getFirst().stages.getFirst().status);}}
    @Test void migrationPreviewShowsProposedControlsWithoutChangingStoredExecution(){
        var id=createProduction("TROPHIES");advance(id,"STANDARD");
        var before=production.view(id);String savedBefore=ProductionExecution.canonical(group(id));
        now=PLACED.plusHours(4).toInstant();
        var profile=(Profile)((List<?>)production.templates(20L).get("profiles")).stream()
                .filter(p->((Profile)p).key().equals("TROPHIES")).findFirst().orElseThrow();
        var stages=new ArrayList<>(profile.stages());var planning=stages.get(1);
        var fields=new ArrayList<>(planning.fields());
        var addedField=new Field("previewRequiredEvidence","Production planning evidence","URL",true,List.of());fields.add(addedField);
        var checks=new ArrayList<>(planning.checks());
        var addedCheck=new Check("previewSupplyConfirmed","Supply confirmed for revised plan",true);checks.add(addedCheck);
        stages.set(1,new StageDefinition(planning.key(),planning.title(),48,fields,checks,planning.approvalRole()));
        var published=production.publish(profile.key(),new ProductionExecutionService.ProfileChange(profile.version(),UUID.randomUUID(),stages,20L));
        var targets=Map.of("STANDARD",published.revisionId());var preview=production.migrationPreview(id,targets);
        assertEquals(true,preview.get("eligible"));assertEquals(before.get("tracks"),preview.get("tracks"));
        assertInstanceOf(List.class,preview.get("afterTracks"),"Preview must expose the full proposed safe track documents");
        var current=(Map<String,Object>)((List<?>)preview.get("tracks")).getFirst();
        var proposed=(Map<String,Object>)((List<?>)preview.get("afterTracks")).getFirst();
        assertNotEquals(current.get("revisionId"),proposed.get("revisionId"));assertEquals(published.revisionId(),proposed.get("revisionId"));
        assertEquals(current.get("lineKeys"),proposed.get("lineKeys"));assertEquals(current.get("orderedCount"),proposed.get("orderedCount"));
        var currentStages=(List<Map<String,Object>>)current.get("stages");var proposedStages=(List<Map<String,Object>>)proposed.get("stages");
        assertEquals(currentStages.getFirst(),proposedStages.getFirst(),"Completed stage documents must remain captured");
        var currentPlanning=currentStages.get(1);var proposedPlanning=proposedStages.get(1);
        assertEquals("ACTIVE",proposedPlanning.get("status"));assertEquals(24,currentPlanning.get("slaHours"));assertEquals(48,proposedPlanning.get("slaHours"));
        assertEquals(currentPlanning.get("startedAt"),proposedPlanning.get("startedAt"));assertEquals(currentPlanning.get("dueAt"),proposedPlanning.get("dueAt"));
        assertFalse(((List<?>)currentPlanning.get("fields")).contains(addedField));assertTrue(((List<?>)proposedPlanning.get("fields")).contains(addedField));
        assertFalse(((List<?>)currentPlanning.get("checks")).contains(addedCheck));assertTrue(((List<?>)proposedPlanning.get("checks")).contains(addedCheck));
        assertEquals("OPERATOR_SUPERADMIN",currentStages.get(4).get("approvalRole"));assertEquals(currentStages.get(4).get("approvalRole"),proposedStages.get(4).get("approvalRole"));
        assertFalse(ProductionExecution.canonical(preview.get("afterTracks")).contains("approvalProof"));
        assertEquals(savedBefore,ProductionExecution.canonical(group(id)),"Preview must not persist any simulated change");
        var applied=production.migrationApply(id,new ProductionExecutionService.MigrationChange((long)before.get("version"),UUID.randomUUID(),preview.get("previewId").toString(),targets));
        assertEquals(preview.get("afterTracks"),applied.get("tracks"),"Applied track documents must match the reviewed proposal");
    }
}
