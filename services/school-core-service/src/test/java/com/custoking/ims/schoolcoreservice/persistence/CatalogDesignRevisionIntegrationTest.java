package com.custoking.ims.schoolcoreservice.persistence;

import com.custoking.ims.schoolcoreservice.catalog.domain.ProductFormRuleEngine;
import com.custoking.ims.schoolcoreservice.infrastructure.CatalogOrderAssetStorage;
import com.custoking.ims.schoolcoreservice.infrastructure.TrackerGateway;
import com.custoking.ims.schoolcoreservice.outbox.OutboxWriter;
import com.custoking.ims.schoolcoreservice.security.TenantContext;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import static org.assertj.core.api.Assertions.*;

class CatalogDesignRevisionIntegrationTest {
    static PostgreSQLContainer<?> pg;
    static JdbcClient jdbc;
    static TransactionTemplate tx;
    static CatalogOrderFormService forms;
    static ProductCatalogRepository products;
    static OutboxWriter outbox;
    static DataSourceTransactionManager manager;
    static volatile boolean failOccurrence;
    @TempDir static Path directory;
    FakeTracker tracker;

    @BeforeAll static void setup() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker required");
        pg=new PostgreSQLContainer<>("postgres:16").withUsername("owner").withPassword("owner");pg.start();
        for(var schema:List.of("tenant_school","catalog"))Flyway.configure().dataSource(pg.getJdbcUrl(),"owner","owner")
            .schemas(schema).defaultSchema(schema).locations("classpath:db/migration/"+schema).load().migrate();
        var ds=new DriverManagerDataSource(pg.getJdbcUrl(),"owner","owner");jdbc=JdbcClient.create(ds);
        manager=new DataSourceTransactionManager(ds);tx=new TransactionTemplate(manager);
        outbox=new OutboxWriter(jdbc,new ObjectMapper(),"tenant_school") {
            @Override public void append(String type,String key,String aggregate,String id,Long school,Map<String,Object> payload) {
                if(failOccurrence&&"order.automation.v1".equals(type))throw new IllegalStateException("test occurrence failure");
                super.append(type,key,aggregate,id,school,payload);
            }
        };
        products=new ProductCatalogRepository(jdbc,new ObjectMapper(),outbox,true);
        forms=new CatalogOrderFormService(jdbc,products,new ProductFormRuleEngine(),new CatalogOrderAssetStorage("","local",directory.toString()) {
            @Override public String store(long school,String order,ValidatedAsset asset) {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();return super.store(school,order,asset);
            }
        },outbox,null);forms.configureTransactions(manager);
        jdbc.sql("INSERT INTO tenant_school.schools(id,name,short_code,active,created_at) VALUES(1,'History School','HS',true,now()),(2,'Other School','OS',true,now())").update();
    }
    @BeforeEach void reset() {
        jdbc.sql("DELETE FROM catalog.catalog_orders").update();jdbc.sql("DELETE FROM tenant_school.outbox_events").update();
        failOccurrence=false;tracker=new FakeTracker();forms.configureTracker(tracker,null);school(1);
    }
    @AfterEach void clear(){TenantContext.clear();failOccurrence=false;}
    @AfterAll static void stop(){if(pg!=null)pg.stop();}

    @Test void targetedReplacementRetainsSiblingOriginalAndHistoricalAssociationAfterReorder() {
        String id=create(false);var keys=keys(id);
        var a=add(id,keys.get(0),1);var b=add(id,keys.get(1),2);
        var request=UUID.randomUUID();long expected=version(id);
        var replacement=replace(id,request,expected,a,3,"Correct spelling");
        assertThat(current(id)).extracting(aFile->aFile.get("id")).containsExactly(b.get("id"),replacement.get("id"));
        assertThat(replacement).containsEntry("designRootId",a.get("id")).containsEntry("replacesAssetId",a.get("id"))
            .containsEntry("revisionNumber",2).containsEntry("changeReason","Correct spelling").containsEntry("uploadedRole","ADMIN")
            .containsEntry("subItemAtUpload","Sub Item 1");
        assertThat(read(()->forms.content(id,num(a.get("id")))).bytes()).isEqualTo(png(1));
        assertThat(replace(id,request,expected,a,3,"Correct spelling").get("id")).isEqualTo(replacement.get("id"));
        assertThatThrownBy(()->replace(id,request,expected,a,4,"Different payload")).isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");
        assertThatThrownBy(()->replace(id,UUID.randomUUID(),expected,a,5,"Stale target")).isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");
        write(()->{forms.updateDraft(id,Map.of("version",version(id),"orderData",data(false,List.of(keys.get(1),keys.get(0)))));return null;});
        assertThat(history(id).stream().filter(f->f.get("id").equals(replacement.get("id"))).findFirst().orElseThrow())
            .containsEntry("subItemAtUpload","Sub Item 1").containsEntry("lineNo",2);
        assertThat(history(id)).hasSize(3);
    }

    @Test void everySeededStructuredCategoryAcceptsItsStableSubItemArtwork() {
        for(String category:List.of("NOTEBOOKS","BELTS","BILLBOOKS","BROCHURES","CERTIFICATES","FLEX","FLIERS","FLUTE_BOARDS","REPORT_CARDS","STANDEES","TIES","TROPHIES")) {
            String id=write(()->forms.create(Map.of("category",category,"orderData",ProductOrderFixtures.orderData(category))));
            UUID key=keys(id).getFirst();
            var asset=forms.upload(id,"DESIGN",png(1),"initial.png",null,key);
            assertThat(asset).as(category).containsEntry("lineKey",key.toString()).containsEntry("subItemAtUpload","Sub Item 1");
            assertThat(asset.get("itemLabelAtUpload")).as(category).isNotNull();
        }
    }

    @Test void committedRetryRemainsResolvableAfterTheOrderBecomesReadOnly() {
        String id=create(false);var request=UUID.randomUUID();long expected=version(id);var bytes=png(1);
        var asset=forms.reviseDesign(id,request,expected,null,null,"DESIGN","Original",bytes,"original.png",null);
        write(()->jdbc.sql("UPDATE catalog.catalog_orders SET status='COMPLETED' WHERE id=:id").param("id",id).update());
        assertThat(forms.reviseDesign(id,request,expected,null,null,"DESIGN","Original",bytes,"original.png",null).get("id")).isEqualTo(asset.get("id"));
        assertThat(history(id)).hasSize(1);
    }

    @Test void removalRecordsRetirementAndNeverRestoresOrMutatesOriginals() {
        String id=create(false);var a=add(id,keys(id).getFirst(),1);
        forms.removeAsset(id,num(a.get("id")));
        assertThat(current(id)).isEmpty();assertThat(history(id).getFirst()).containsEntry("retirementReason","Removed through attachment action");
        assertThat(read(()->forms.content(id,num(a.get("id")))).bytes()).isEqualTo(png(1));
        assertThatThrownBy(()->write(()->{jdbc.sql("SELECT set_config('app.design_revision_write','v1',true)").query(String.class).single();
            return jdbc.sql("UPDATE catalog.catalog_order_assets SET superseded_at=NULL WHERE id=:asset").param("asset",a.get("id")).update();}))
            .isInstanceOf(org.springframework.dao.DataAccessException.class).hasMessageContaining("retired design");
        assertThatThrownBy(()->jdbc.sql("UPDATE catalog.catalog_order_assets SET storage_key='changed' WHERE id=:asset").param("asset",a.get("id")).update())
            .isInstanceOf(org.springframework.dao.DataAccessException.class).hasMessageContaining("revision protocol");
    }

    @Test void futureOperationsOrdinalCountsReplacementsAndNoopRetryAndRollbackOnlyOnce() {
        String id=create(false);ops(1);var line=keys(id).getFirst();
        var a=add(id,line,1);var b=replace(id,UUID.randomUUID(),version(id),a,2,"Second image");
        var thirdRequest=UUID.randomUUID();long thirdVersion=version(id);
        var c=replace(id,thirdRequest,thirdVersion,b,3,"Third image");
        replace(id,thirdRequest,thirdVersion,b,3,"Third image");
        replace(id,UUID.randomUUID(),version(id),c,3,"Identical current image");
        failOccurrence=true;
        assertThatThrownBy(()->replace(id,UUID.randomUUID(),version(id),c,4,"Rolled back fourth"))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("test occurrence failure");
        failOccurrence=false;
        var fourth=replace(id,UUID.randomUUID(),version(id),c,4,"Fourth committed image");
        assertThat(jdbc.sql("SELECT operations_image_uploads FROM catalog.catalog_orders WHERE id=:id").param("id",id).query(Long.class).single()).isEqualTo(4);
        assertThat(jdbc.sql("SELECT (payload->>'uploadNumber')::int FROM catalog.order_automation_occurrences WHERE order_id=:id ORDER BY (payload->>'uploadNumber')::int")
            .param("id",id).query(Integer.class).list()).containsExactly(1,2,3,4);
        assertThat(history(id)).hasSize(4);assertThat(current(id).getFirst()).containsEntry("id",fourth.get("id"));
        assertThat(ordinals(id)).as("order:sub item:sub item with admins").containsExactly("1:1:1","2:2:2","3:3:3","4:4:4");
    }

    @Test void eachSubItemHasItsOwnOrdinalAndSharedArtworkHasNone() {
        String id=create(false);ops(1);var one=keys(id).get(0);var two=keys(id).get(1);
        add(id,one,1);add(id,two,2);add(id,null,3);var removed=add(id,one,4);add(id,two,5);
        forms.removeAsset(id,num(removed.get("id")));
        add(id,one,6);add(id,one,7);
        assertThat(ordinals(id)).containsExactly("1:1:1","2:1:1","3:-:-","4:2:2","5:2:2","6:3:3","7:4:4");
        assertThat(jdbc.sql("SELECT payload->>'subItem' FROM catalog.order_automation_occurrences WHERE order_id=:id AND payload->>'subItemUploadNumber'='4'")
            .param("id",id).query(String.class).list()).containsExactly("Sub Item 1");
        assertThat(jdbc.sql("SELECT count(*) FROM catalog.order_automation_occurrences WHERE order_id=:id AND payload->>'uploadNumber'='3' AND jsonb_exists(payload,'subItemUploadNumber')")
            .param("id",id).query(Long.class).single()).as("shared artwork omits the field").isZero();
    }

    @Test void subItemOrdinalsSurviveDraftLineReplacementAndIgnoreSchoolAndAdministratorImages() {
        String id=create(false);var keys=keys(id);var one=keys.get(0);
        add(id,one,1);ops(1);add(id,one,2);
        TenantContext.set(new TenantContext(9L,"osa@test.invalid","OPERATOR_SUPERADMIN",null,null,Set.of(),Set.of("order:update","order:read")));
        add(id,one,3);
        // Saving the draft deletes and reinserts its lines; the Sub Item key and its images stay.
        school(1);write(()->{forms.updateDraft(id,Map.of("version",version(id),"orderData",data(false,List.of(keys.get(1),one))));return null;});
        ops(1);add(id,one,4);
        assertThat(ordinals(id)).containsExactly("1:1:1","1:1:2","2:2:3");
    }

    @Test void concurrentFourthRasterReplacementHasOneWinnerAndOneOccurrence() throws Exception {
        String id=create(false);ops(1);var a=add(id,keys(id).getFirst(),1);
        a=replace(id,UUID.randomUUID(),version(id),a,2,"Second");a=replace(id,UUID.randomUUID(),version(id),a,3,"Third");
        final var target=a;long expected=version(id);var start=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
        try {
            var jobs=new ArrayList<Future<Boolean>>();
            for(int color:List.of(4,5))jobs.add(pool.submit(()->{ops(1);start.await();try{replace(id,UUID.randomUUID(),expected,target,color,"Concurrent fourth");return true;}
                catch(ResponseStatusException stale){assertThat(stale.getStatusCode().value()).isEqualTo(409);return false;}finally{TenantContext.clear();}}));
            start.countDown();assertThat(List.of(jobs.get(0).get(10,TimeUnit.SECONDS),jobs.get(1).get(10,TimeUnit.SECONDS))).containsExactlyInAnyOrder(true,false);
        }finally{pool.shutdownNow();}
        assertThat(jdbc.sql("SELECT count(*) FROM catalog.order_automation_occurrences WHERE order_id=:id AND payload->>'uploadNumber'='4'").param("id",id).query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM catalog.order_automation_occurrences WHERE order_id=:id AND payload->>'subItemUploadNumber'='4'").param("id",id).query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT operations_image_uploads FROM catalog.catalog_orders WHERE id=:id").param("id",id).query(Long.class).single()).isEqualTo(4);
    }

    @Test void administratorImagesUseIndependentCombinedOrdinalAndPdfDoesNotCount() {
        String id=create(false);ops(1);var first=add(id,null,1);
        TenantContext.set(new TenantContext(9L,"osa@test.invalid","OPERATOR_SUPERADMIN",null,null,Set.of(),Set.of("order:update","order:read")));
        replace(id,UUID.randomUUID(),version(id),first,2,"Administrator correction");
        assertThat(jdbc.sql("SELECT operations_image_uploads FROM catalog.catalog_orders WHERE id=:id").param("id",id).query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT operations_admin_image_uploads FROM catalog.catalog_orders WHERE id=:id").param("id",id).query(Long.class).single()).isEqualTo(2);
        ops(1);byte[] pdf;
        try {var bytes=new ByteArrayOutputStream();var document=new com.lowagie.text.Document();com.lowagie.text.pdf.PdfWriter.getInstance(document,bytes);document.open();document.add(new com.lowagie.text.Paragraph("Original print reference"));document.close();pdf=bytes.toByteArray();}
        catch(Exception failure){throw new AssertionError(failure);}
        forms.reviseDesign(id,UUID.randomUUID(),version(id),null,null,"PRINT_REFERENCE","Print reference",pdf,"reference.pdf",null);
        assertThat(jdbc.sql("SELECT count(*) FROM catalog.order_automation_occurrences WHERE order_id=:id AND event_type='OPERATIONS_IMAGE_UPLOADED'").param("id",id).query(Long.class).single()).isEqualTo(2);
    }

    @Test void peerReservationGatesApprovalAndReopenWhileCommittedReceiptsRetryDurably() {
        String id=create(false);var asset=add(id,keys(id).getFirst(),1);placed(id);ops(1);
        tracker.allowed=false;
        assertThatThrownBy(()->replace(id,UUID.randomUUID(),version(id),asset,2,"Approved root"))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("reopen");
        assertThat(history(id)).hasSize(1);
        tracker.allowed=true;tracker.finishUnavailable=true;
        var request=UUID.randomUUID();var next=replace(id,request,version(id),asset,2,"OSA reopened intake");
        assertThat(next).containsEntry("workflowReceiptPending",true);
        var resolved=write(()->forms.resolveDesignWrite(id,request));assertThat(resolved.state()).isEqualTo("COMMITTED");assertThat(resolved.generation()).isEqualTo(2);
        tracker.finishUnavailable=false;
        jdbc.sql("UPDATE catalog.design_write_receipts SET peer_next_attempt_at=clock_timestamp()-interval '1 second' WHERE order_id=:id").param("id",id).update();
        assertThat(forms.drainDesignReceipts(5)).isGreaterThanOrEqualTo(1);
        assertThat(history(id).stream().filter(f->f.get("id").equals(next.get("id"))).findFirst().orElseThrow()).containsEntry("workflowReceiptPending",false);
        assertThat(tracker.lastGeneration).isEqualTo(2);
    }

    @Test void invalidDeniedAndAmbiguousReceiptsCannotStarveALaterCommittedAcknowledgement() {
        String id=create(false);var original=add(id,null,1);placed(id);ops(1);
        for(int index=0;index<6;index++)assertThatThrownBy(()->forms.reviseDesign(id,UUID.randomUUID(),version(id),num(original.get("id")),null,"DESIGN","Invalid",new byte[]{1},"bad.png",null))
            .isInstanceOf(ResponseStatusException.class);
        tracker.allowed=false;
        for(int index=0;index<6;index++)assertThatThrownBy(()->replace(id,UUID.randomUUID(),version(id),original,2,"Denied"))
            .isInstanceOf(ResponseStatusException.class);
        assertThat(jdbc.sql("SELECT count(*) FROM catalog.design_write_receipts WHERE order_id=:id AND state='ABORTED' AND peer_finished")
            .param("id",id).query(Long.class).single()).isEqualTo(12);
        tracker.allowed=true;
        // Unknown reservation outcomes must remain recoverable. Their repeated 404 does not monopolize the batch.
        for(int index=0;index<6;index++) {
            UUID poison=UUID.randomUUID();tracker.poisonReceipts.add(poison);
            jdbc.sql("INSERT INTO catalog.design_write_receipts(order_id,request_id,school_id,state,peer_required,peer_attempted,created_at) VALUES(:id,:request,1,'ABORTED',true,true,clock_timestamp()-interval '1 hour')")
                .param("id",id).param("request",poison).update();
        }
        tracker.finishUnavailable=true;var request=UUID.randomUUID();var replacement=replace(id,request,version(id),original,3,"Committed with lost finish acknowledgement");
        tracker.finishUnavailable=false;
        jdbc.sql("UPDATE catalog.design_write_receipts SET peer_next_attempt_at=clock_timestamp()-interval '1 second' WHERE order_id=:id AND NOT peer_finished").param("id",id).update();
        assertThat(forms.drainDesignReceipts(5)).isEqualTo(5);
        assertThat(forms.drainDesignReceipts(5)).isEqualTo(2);
        assertThat(jdbc.sql("SELECT peer_finished FROM catalog.design_write_receipts WHERE order_id=:id AND request_id=:request").param("id",id).param("request",request).query(Boolean.class).single()).isTrue();
        assertThat(history(id).stream().filter(file->file.get("id").equals(replacement.get("id"))).findFirst().orElseThrow()).containsEntry("workflowReceiptPending",false);
        assertThat(jdbc.sql("SELECT count(*) FROM catalog.design_write_receipts WHERE order_id=:id AND NOT peer_finished AND peer_next_attempt_at>clock_timestamp() AND peer_attempts>0")
            .param("id",id).query(Long.class).single()).isEqualTo(6);
    }

    @Test void draftLegacyAndUnavailableTrackerHintsCannotStarveALaterPlacedRefresh() {
        for(int index=0;index<6;index++) {
            String draft=create(false);write(()->{forms.updateDraft(draft,Map.of("version",version(draft),"orderData",data(false,keys(draft)),"requiredByDate","2026-12-20"));return null;});
            String legacy=write(()->forms.create(Map.of("category","TROPHIES","orderData",ProductOrderFixtures.orderData("TROPHIES"))));
            ProductOrderFixtures.legacyTrophySnapshot(jdbc,legacy);
            write(()->{forms.transition(legacy,"PLACE",7L);return null;});
        }
        assertThat(jdbc.sql("SELECT count(*) FROM catalog.catalog_orders WHERE automation_refresh_pending").query(Long.class).single()).isZero();
        // Stale hints from an earlier writer are cleaned independently of valid peer work.
        jdbc.sql("UPDATE catalog.catalog_orders SET automation_refresh_pending=true,automation_refresh_at=clock_timestamp()").update();
        for(int index=0;index<6;index++) {
            String pending=create(false);write(()->{forms.transition(pending,"PLACE",7L);return null;});tracker.unavailableRefreshes.add(pending);
        }
        String ready=create(false);write(()->{forms.transition(ready,"PLACE",7L);return null;});
        assertThat(forms.drainAutomationRefreshes(5)).isZero();
        assertThat(forms.drainAutomationRefreshes(5)).isEqualTo(1);
        assertThat(tracker.refreshedOrders).contains(ready);
        assertThat(jdbc.sql("SELECT automation_refresh_pending FROM catalog.catalog_orders WHERE id=:id").param("id",ready).query(Boolean.class).single()).isFalse();
        assertThat(jdbc.sql("SELECT count(*) FROM catalog.catalog_orders WHERE automation_refresh_pending AND automation_refresh_attempts>0 AND automation_refresh_next_attempt_at>clock_timestamp()")
            .query(Long.class).single()).isEqualTo(6);
    }

    @Test void ownerResolveAbortsUnknownOrPendingOperationBeforeAnyLateCommit() {
        String id=create(false);var request=UUID.randomUUID();
        assertThat(write(()->forms.resolveDesignWrite(id,request)).state()).isEqualTo("ABORTED");
        assertThatThrownBy(()->forms.reviseDesign(id,request,version(id),null,null,"DESIGN","New file",png(2),"new.png",null))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");
        var pending=UUID.randomUUID();write(()->jdbc.sql("INSERT INTO catalog.design_write_receipts(order_id,request_id,school_id) VALUES(:id,:request,1)").param("id",id).param("request",pending).update());
        assertThat(write(()->forms.resolveDesignWrite(id,pending)).state()).isEqualTo("ABORTED");assertThat(history(id)).isEmpty();
    }

    @Test void historyAndWritesRetainSchoolScopeAndDoNotInventLegacyRoles() {
        String id=create(false);var a=add(id,null,1);school(2);
        assertThatThrownBy(()->add(id,null,2)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->history(id)).isInstanceOf(ResponseStatusException.class);
        school(1);
        write(()->{jdbc.sql("ALTER TABLE catalog.catalog_order_assets DISABLE TRIGGER design_revision_writer").update();try{
            jdbc.sql("UPDATE catalog.catalog_order_assets SET design_root_id=NULL,revision_number=NULL,uploaded_role=NULL,item_label_at_upload=NULL,sub_item_at_upload=NULL WHERE id=:asset")
                .param("asset",a.get("id")).update();}finally{jdbc.sql("ALTER TABLE catalog.catalog_order_assets ENABLE TRIGGER design_revision_writer").update();}return null;});
        assertThat(history(id).getFirst()).containsEntry("uploadedRole",null).containsEntry("revisionNumber",null).containsEntry("designRootId",null);
    }

    @Test void structuredAndLegacyPlacementCompletionAreExplicitAndReplayIsNotAnotherOccurrence() {
        String id=create(false);write(()->{forms.transition(id,"PLACE",7L);return null;});
        write(()->{forms.applyTrackerStatus(id,"COMPLETED",10L);return null;});
        write(()->{forms.applyTrackerStatus(id,"COMPLETED",10L);forms.applyTrackerStatus(id,"ORDER_DETAILS",11L);forms.applyTrackerStatus(id,"COMPLETED",12L);return null;});
        assertThat(jdbc.sql("SELECT event_type FROM catalog.order_automation_occurrences WHERE order_id=:id ORDER BY event_type").param("id",id).query(String.class).list())
            .containsExactly("ORDER_COMPLETED","ORDER_PLACED");
        var repo=new CatalogReadRepository(jdbc,outbox);
        String legacy=write(()->repo.createOrder(Map.of("schoolId",1,"category","STATIONERY","status","DRAFT"))).id();
        write(()->repo.placeOrder(legacy,7L));
        write(()->repo.updateOrderStatus(legacy,"APPROVED"));write(()->repo.markDelivered(legacy,7L));write(()->repo.updateOrderStatus(legacy,"DELIVERED"));
        assertThat(jdbc.sql("SELECT event_type FROM catalog.order_automation_occurrences WHERE order_id=:id ORDER BY event_type").param("id",legacy).query(String.class).list())
            .containsExactly("ORDER_COMPLETED","ORDER_PLACED");
    }

    @Test void historicalTerminalSuppressionMarkerDoesNotInventACompletionAfterReopen() {
        String id=create(false);placed(id);
        // V46 seeds this marker from an explicit pre-existing terminal status, without an occurrence.
        write(()->jdbc.sql("UPDATE catalog.catalog_orders SET automation_completion_recorded=true WHERE id=:id").param("id",id).update());
        write(()->{forms.applyTrackerStatus(id,"COMPLETED",10L);return null;});
        assertThat(jdbc.sql("SELECT count(*) FROM catalog.order_automation_occurrences WHERE order_id=:id AND event_type='ORDER_COMPLETED'")
            .param("id",id).query(Long.class).single()).isZero();
    }

    String create(boolean custom){return write(()->forms.create(Map.of("category","NOTEBOOKS","orderData",data(custom,List.of(UUID.randomUUID(),UUID.randomUUID())))));}
    static Map<String,Object> data(boolean custom,List<UUID> keys){return Map.of("orderSelections",Map.of("CUSTOMIZATION",custom?"CUSTOMIZED":"NON_CUSTOMIZED"),"lines",List.of(
        Map.of("lineKey",keys.get(0).toString(),"selections",Map.of("SIZE","LONG","RULING","SINGLE_RULE"),"bookCount",400,"pageCount",198),
        Map.of("lineKey",keys.get(1).toString(),"selections",Map.of("SIZE","JUMBO_LONG","RULING","FOUR_RULE"),"bookCount",600,"pageCount",100)));}
    @SuppressWarnings("unchecked") static List<UUID> keys(String id){return read(()->((List<Map<String,Object>>)forms.detail(id).get("lines")).stream().map(l->UUID.fromString((String)l.get("lineKey"))).toList());}
    static long version(String id){return read(()->num(forms.detail(id).get("version")));}
    Map<String,Object> add(String id,UUID line,int color){return forms.reviseDesign(id,UUID.randomUUID(),version(id),null,line,"DESIGN","Additional design",png(color),"design.png",null);}
    Map<String,Object> replace(String id,UUID request,long expected,Map<String,Object> target,int color,String reason){return forms.reviseDesign(id,request,expected,num(target.get("id")),null,"DESIGN",reason,png(color),"design.png",null);}
    /** "order:sub item:sub item with admins" for each upload, oldest first; "-" where the event omits the number. */
    static List<String> ordinals(String id){return jdbc.sql("""
        SELECT concat_ws(':',payload->>'uploadNumber',coalesce(payload->>'subItemUploadNumber','-'),coalesce(payload->>'subItemUploadNumberWithAdmins','-'))
        FROM catalog.order_automation_occurrences WHERE order_id=:id AND event_type='OPERATIONS_IMAGE_UPLOADED' ORDER BY (payload->>'uploadNumberWithAdmins')::int
        """).param("id",id).query(String.class).list();}
    static List<Map<String,Object>> current(String id){return read(()->forms.assets(id));}
    static List<Map<String,Object>> history(String id){return read(()->forms.assetHistory(id));}
    static long num(Object number){return ((Number)number).longValue();}
    static <T>T read(Supplier<T> work){return tx.execute(s->work.get());}
    static <T>T write(Supplier<T> work){return tx.execute(s->work.get());}
    static void placed(String id){write(()->{jdbc.sql("UPDATE catalog.catalog_orders SET status='ORDER_DETAILS',attributes=attributes||'{\"trackerManaged\":true}'::jsonb WHERE id=:id").param("id",id).update();return null;});}
    static void school(long school){TenantContext.set(new TenantContext(7L,"school@test.invalid","ADMIN",school,null,Set.of(),Set.of("order:create","order:update","order:read")));}
    static void ops(long school){TenantContext.set(new TenantContext(8L,"ops@test.invalid","OPERATIONS",null,null,Set.of(school),Set.of("order:create","order:update","order:read")));}
    static byte[] png(int color){try{var image=new BufferedImage(2,2,BufferedImage.TYPE_INT_RGB);image.setRGB(0,0,color);var output=new ByteArrayOutputStream();ImageIO.write(image,"png",output);return output.toByteArray();}catch(java.io.IOException failure){throw new AssertionError(failure);}}
    static class FakeTracker implements TrackerGateway {
        volatile boolean allowed=true,finishUnavailable;volatile long lastGeneration;
        final Set<UUID> poisonReceipts=ConcurrentHashMap.newKeySet();
        final Set<String> unavailableRefreshes=ConcurrentHashMap.newKeySet();
        final List<String> refreshedOrders=new CopyOnWriteArrayList<>();
        public void create(NewTracker ignored){}
        public ImageAccess imageAccess(String order,long user,String role){throw new AssertionError("unfrozen access must not authorize writes");}
        public ImageAccess reserveDesignWrite(String order,UUID request,long user,String role,UUID revision){assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();return new ImageAccess(allowed,"OSA must reopen the approved design");}
        public void finishDesignWrite(String order,UUID request,String state,long generation){assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();if(finishUnavailable||poisonReceipts.contains(request))throw new IllegalStateException("offline or unknown reservation");lastGeneration=generation;}
        public void refreshAutomation(String order,long version,java.time.Instant changedAt){assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();if(unavailableRefreshes.contains(order))throw new IllegalStateException("tracker creation is pending");refreshedOrders.add(order);}
    }
}
