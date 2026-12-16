package com.custoking.ims.schoolcoreservice.persistence;

import com.custoking.ims.schoolcoreservice.catalog.domain.*;
import com.custoking.ims.schoolcoreservice.infrastructure.*;
import com.custoking.ims.schoolcoreservice.outbox.OutboxWriter;
import com.custoking.ims.schoolcoreservice.security.TenantContext;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;
import java.util.*;
import java.nio.file.Path;
import java.io.ByteArrayOutputStream;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import static com.custoking.ims.schoolcoreservice.catalog.domain.ProductFormRuleEngine.*;
import static org.junit.jupiter.api.Assertions.*;

class AwardsProductionIntegrationTest {
    static PostgreSQLContainer<?> pg;static JdbcClient jdbc;static TransactionTemplate tx;static CatalogOrderFormService forms;
    static ProductCatalogRepository products;static NotebookTrackerCreationQueue queue;static Peer peer=new Peer();
    @TempDir static Path assets;
    @BeforeAll static void database(){
        pg=new PostgreSQLContainer<>("postgres:16").withUsername("owner").withPassword("owner");pg.start();
        for(String schema:List.of("tenant_school","catalog"))Flyway.configure().dataSource(pg.getJdbcUrl(),"owner","owner").schemas(schema).defaultSchema(schema).locations("classpath:db/migration/"+schema).load().migrate();
        var ds=new DriverManagerDataSource(pg.getJdbcUrl(),"owner","owner");jdbc=JdbcClient.create(ds);var manager=new DataSourceTransactionManager(ds);tx=new TransactionTemplate(manager);
        var outbox=new OutboxWriter(jdbc,new ObjectMapper(),"tenant_school");products=new ProductCatalogRepository(jdbc,new ObjectMapper(),outbox,true);
        forms=new CatalogOrderFormService(jdbc,products,new ProductFormRuleEngine(),new CatalogOrderAssetStorage("","local",assets.toString()),outbox,null);
        queue=new NotebookTrackerCreationQueue(jdbc,peer,(school,category)->new OperatorResolver.Resolution("NONE",null),manager);forms.configureTransactions(manager);forms.configureTracker(peer,queue);
        jdbc.sql("INSERT INTO tenant_school.schools(id,name,short_code,active,created_at) VALUES(1,'Awards school','AWS',true,now()),(2,'Other school','OTH',true,now())").update();
    }
    @BeforeEach void reset(){jdbc.sql("DELETE FROM catalog.catalog_orders").update();peer.created.clear();peer.reserved.clear();school();}
    @AfterEach void clear(){TenantContext.clear();}
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    static void school(){TenantContext.set(new TenantContext(7L,"school@test.invalid","ADMIN",1L,null,Set.of(),Set.of("order:read","order:create","order:update")));}
    static void ops(){TenantContext.set(new TenantContext(8L,"ops@test.invalid","OPERATIONS",null,null,Set.of(1L),Set.of("order:read","order:create","order:update")));}
    static String create(String category,Map<String,Object> data){return tx.execute(s->forms.create(row("category",category,"requiredByDate","2027-01-15","orderData",data,"productionProfile","FORGED","productionFacts",Map.of("lines",List.of()))));}
    static void place(String id){tx.executeWithoutResult(s->forms.transition(id,"PLACE",version(id)));queue.attempt(id);}
    static long version(String id){return ((Number)forms.detail(id).get("version")).longValue();}
    static UUID lineKey(String id,int index){return UUID.fromString(String.valueOf(maps(forms.detail(id).get("lines")).get(index).get("lineKey")));}
    static Map<String,Object> trophy(String text,String flag,int count){return row("selections",row("VARIANT","T_9256_A","AWARD_TEXT",text,"STICKER_ONLY",flag),"bookCount",count,"pageCount",1);}
    @Test void placementCapturesCanonicalMedalFactsAndRequiredDateAndPdf()throws Exception{
        var selections=row("AWARD_TEXT","Gold champion\nClass X","GOLD_QTY",2,"SILVER_QTY",1,"BRONZE_QTY",0,"GOLD_STICKER_ONLY","YES","SILVER_STICKER_ONLY","NO","RIBBON_TYPE","SATIN_1_INCH","HOOK_NEEDED","YES");
        String id=create("MEDALS",row("orderSelections",Map.of("RIBBON_SOURCE","SCHOOL","HOOK_SOURCE","CUSTOKING"),"lines",List.of(row("selections",selections))));place(id);
        assertEquals(1,peer.created.size());var tracker=peer.created.getFirst();assertEquals("AWARDS_V1",tracker.productionProfile());assertEquals(3,tracker.orderedCount());
        assertEquals("2027-01-15",tracker.productionFacts().get("requiredByDate"));assertTrue(((Number)tracker.productionFacts().get("sourceVersion")).longValue()>0);
        var line=maps(tracker.productionFacts().get("lines")).getFirst();assertEquals(lineKey(id,0).toString(),line.get("lineKey"));assertEquals(2,map(line.get("attributes")).get("GOLD_QTY"));
        assertEquals("SCHOOL",map(map(tracker.productionFacts().get("orderSelections")).get("RIBBON_SOURCE")).get("code"));
        ops();var summary=forms.trackerSummary(id);assertNotNull(summary.get("productDetails"));
        byte[] pdf=forms.exportDetails(id,"pdf",null).bytes();try(var reader=new com.lowagie.text.pdf.PdfReader(pdf)){
            String text=new com.lowagie.text.pdf.parser.PdfTextExtractor(reader).getTextFromPage(1);assertTrue(text.contains("Gold champion"));assertTrue(text.contains("Custoking"));assertTrue(text.contains("Gold quantity"));
        }
    }
    @Test void identicalTrophyVariantsKeepAwardsAllOriginalImagesAndPeerLineIdentity()throws Exception{
        String id=create("TROPHIES",row("orderSelections",Map.of(),"lines",List.of(trophy("First award","YES",2),trophy("Second award","NO",3))));
        UUID first=lineKey(id,0),second=lineKey(id,1);
        forms.upload(id,"DESIGN",png(1),"first.png",null,first);forms.upload(id,"DESIGN",png(2),"first-back.png",null,first);forms.upload(id,"DESIGN",png(3),"second.png",null,second);
        assertEquals(3,forms.assets(id).size());place(id);ops();
        var snapshot=forms.draftImagesForTracker(id);assertEquals(3,snapshot.size());assertTrue(snapshot.stream().allMatch(a->a.get("lineKey")!=null&&a.get("checksumSha256")!=null));
        var request=UUID.randomUUID();var asset=forms.reviseDesign(id,request,version(id),null,second,"DESIGN","New proof",png(4),"new.png",UUID.randomUUID());
        assertEquals(List.of(second),peer.reserved);assertEquals(second,forms.resolveDesignWrite(id,request).lineKey());
        assertThrows(ResponseStatusException.class,()->forms.reviseDesign(id,UUID.randomUUID(),version(id),null,UUID.randomUUID(),"DESIGN","Foreign line",png(5),"foreign.png",UUID.randomUUID()));
        assertEquals(1,peer.reserved.size());assertEquals(4,forms.assets(id).size());assertEquals(second.toString(),asset.get("lineKey"));
    }
    @Test void legacyTrophyDraftRetainsCapturedPlacementWithoutProductionFacts(){
        String id=create("TROPHIES",row("orderSelections",Map.of(),"lines",List.of(trophy("Old award","NO",2))));
        tx.executeWithoutResult(s->{jdbc.sql("UPDATE catalog.catalog_orders SET form_snapshot=jsonb_set(form_snapshot #- '{category,productionProfile}','{category,workflowDefinition}','null'::jsonb) WHERE id=:id").param("id",id).update();});
        place(id);assertTrue(peer.created.isEmpty());assertEquals("PROCESSING",jdbc.sql("SELECT status FROM catalog.catalog_orders WHERE id=:id").param("id",id).query(String.class).single());
    }
    @Test void previewsAreSchoolScopedAndNeverCreateAnOrder()throws Exception{
        try(var w=new org.apache.poi.xssf.usermodel.XSSFWorkbook();var bytes=new ByteArrayOutputStream()){
            var s=w.createSheet();var h=s.createRow(0);h.createCell(0).setCellValue("CATEGORY");h.createCell(1).setCellValue("TOPHY CODE");h.createCell(2).setCellValue("QUANTITY");h.createCell(3).setCellValue("ONLY STICKER NEEDED");
            var r=s.createRow(1);r.createCell(0).setCellValue("Winner");r.createCell(1).setCellValue("9256-A");r.createCell(2).setCellValue(1);r.createCell(3).setCellValue("YES");w.write(bytes);
            assertTrue(forms.previewAwardsWorkbook("TROPHIES",null,1L,bytes.toByteArray(),"awards.xlsx").errors().isEmpty());
            assertEquals(0,jdbc.sql("SELECT count(*) FROM catalog.catalog_orders").query(Integer.class).single());
            assertThrows(ResponseStatusException.class,()->forms.previewAwardsWorkbook("TROPHIES",null,2L,bytes.toByteArray(),"awards.xlsx"));
        }
    }
    @Test void versionOneLegacyAwardInsertsRetainTheirUnmarkedRepresentation(){
        for(String category:List.of("TROPHIES","TIES")) {
            String id="LEGACY-"+category;
            tx.executeWithoutResult(s->jdbc.sql("INSERT INTO catalog.catalog_orders(id,school_id,category,status,order_data,form_version,form_snapshot,placed_at,subtotal,gst,total_amount,created_at) VALUES(:id,1,:category,'PROCESSING','{}',1,NULL,clock_timestamp(),0,0,0,clock_timestamp())")
                .param("id",id).param("category",category).update());
            assertEquals(1,jdbc.sql("SELECT form_version FROM catalog.catalog_orders WHERE id=:id").param("id",id).query(Integer.class).single());
            assertTrue(jdbc.sql("SELECT attributes->>'productionProfile' IS NULL FROM catalog.catalog_orders WHERE id=:id").param("id",id).query(Boolean.class).single());
        }
        assertTrue(peer.created.isEmpty());
    }
    @Test void oldWritersCannotInsertOrPlaceMarkedFormsWithoutProductionFacts(){
        assertTrue(assertThrows(org.springframework.dao.DataAccessException.class,()->tx.executeWithoutResult(s->jdbc.sql("INSERT INTO catalog.catalog_orders(id,school_id,category,status,order_data,form_version,form_snapshot) VALUES('CK-OLD-WRITER',1,'TROPHIES','DRAFT','{}',2,'{}')").update())).getMessage().contains("form protocol changed"));
        String id=create("TROPHIES",row("orderSelections",Map.of(),"lines",List.of(trophy("Award","YES",1))));
        assertTrue(assertThrows(org.springframework.transaction.TransactionSystemException.class,()->tx.executeWithoutResult(s->{
            new CatalogWorkflowPlacementProtocol(jdbc).placementTime("GENERAL_ITEM_ORDER_WORKFLOW","TROPHIES",true);
            jdbc.sql("UPDATE catalog.catalog_orders SET status='ORDER_DETAILS',placed_at=clock_timestamp() WHERE id=:id").param("id",id).update();
        })).getRootCause().getMessage().contains("canonical production facts"));
        assertEquals("DRAFT",jdbc.sql("SELECT status FROM catalog.catalog_orders WHERE id=:id").param("id",id).query(String.class).single());
    }
    @Test void numberingRepairDoesNotEnrollAHistoricalTrophyInNewProduction(){
        String id=create("TROPHIES",row("orderSelections",Map.of(),"lines",List.of(trophy("Historical award","NO",2))));
        ProductOrderFixtures.legacyTrophySnapshot(jdbc,id);
        tx.executeWithoutResult(s->{new CatalogWorkflowPlacementProtocol(jdbc).placementTime("GENERAL_ITEM_ORDER_WORKFLOW","TROPHIES",true);
            jdbc.sql("UPDATE catalog.catalog_orders SET status='PROCESSING',placed_at=clock_timestamp() WHERE id=:id").param("id",id).update();});
        assertEquals(1,jdbc.sql("SELECT count(*) FROM catalog.order_workflow_creation_queue WHERE order_id=:id AND repair").param("id",id).query(Integer.class).single());
        queue.attempt(id);assertTrue(peer.created.isEmpty());
        assertFalse(jdbc.sql("SELECT attributes @> '{\"trackerManaged\":true}'::jsonb FROM catalog.catalog_orders WHERE id=:id").param("id",id).query(Boolean.class).single());
        assertNotNull(jdbc.sql("SELECT order_number FROM catalog.catalog_orders WHERE id=:id").param("id",id).query(String.class).single());
    }
    @Test void oldQueueCannotClaimProductionFactsAndAwareQueueStillCreates(){
        String id=create("TROPHIES",row("orderSelections",Map.of(),"lines",List.of(trophy("Award","YES",2))));
        tx.executeWithoutResult(s->forms.transition(id,"PLACE",version(id)));
        assertTrue(assertThrows(org.springframework.dao.DataAccessException.class,()->tx.executeWithoutResult(s->jdbc.sql("UPDATE catalog.order_workflow_creation_queue SET attempts=attempts+1 WHERE order_id=:id").param("id",id).update())).getMessage().contains("Awards queue protocol changed"));
        assertTrue(queue.attempt(id));assertEquals("AWARDS_V1",peer.created.getFirst().productionProfile());
    }
    static byte[] png(int color){try{var image=new BufferedImage(2,2,BufferedImage.TYPE_INT_RGB);image.setRGB(0,0,color);var bytes=new ByteArrayOutputStream();ImageIO.write(image,"png",bytes);return bytes.toByteArray();}catch(Exception e){throw new AssertionError(e);}}
    static class Peer implements TrackerGateway {
        final List<NewTracker> created=new ArrayList<>();final List<UUID> reserved=new ArrayList<>();
        public void create(NewTracker tracker){created.add(tracker);}
        public ImageAccess imageAccess(String id,long user,String role){return new ImageAccess(true,null);}
        public ImageAccess reserveDesignWrite(String id,UUID request,long user,String role,UUID revision,UUID line){reserved.add(line);return new ImageAccess(true,null);}
        public void finishDesignWrite(String id,UUID request,String state,long generation,UUID line){assertNotNull(line);}
    }
}
