package com.custoking.ims.platformservice.persistence;

import com.custoking.ims.platformservice.application.telegram.Telegram;
import com.custoking.ims.platformservice.application.telegram.TelegramAutomationRules;
import com.custoking.ims.platformservice.application.telegram.TelegramAutomation.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;

class TelegramAutomationRepositoryIntegrationTest {
    static PostgreSQLContainer<?> pg;static JdbcClient owner,app;static TransactionTemplate tx;static TelegramRepository ledger;static TelegramAutomationRepository rules;static TestClock clock=new TestClock();
    static final String FP="a".repeat(64);
    static class TestClock extends Clock {AtomicReference<Instant> at=new AtomicReference<>(Instant.parse("2026-12-15T06:00:00Z"));public Instant instant(){return at.get();}public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){return this;}void advance(long n){at.updateAndGet(i->i.plusSeconds(n));}}
    @BeforeAll static void start(){
        pg=new PostgreSQLContainer<>("postgres:16").withUsername("owner").withPassword("owner");pg.start();owner=JdbcClient.create(new DriverManagerDataSource(pg.getJdbcUrl(),"owner","owner"));owner.sql("CREATE ROLE app_rt LOGIN PASSWORD 'app_rt' NOSUPERUSER NOBYPASSRLS").update();
        Flyway.configure().dataSource(pg.getJdbcUrl(),"owner","owner").schemas("notification").defaultSchema("notification").locations("classpath:db/migration/notification").load().migrate();owner.sql("GRANT USAGE ON SCHEMA notification TO app_rt").update();
        var source=new DriverManagerDataSource(pg.getJdbcUrl(),"app_rt","app_rt");app=JdbcClient.create(source);tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setTimeout(10);ledger=new TelegramRepository(app,clock);rules=new TelegramAutomationRepository(app,ledger,clock);
    }
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    @BeforeEach void clean(){clock.at.set(Instant.parse("2026-12-15T06:00:00Z"));owner.sql("TRUNCATE notification.telegram_automation_rules,notification.telegram_automation_versions,notification.telegram_automation_events,notification.telegram_automation_work,notification.telegram_automation_messages,notification.telegram_messages,notification.telegram_attempts,notification.telegram_destinations,notification.telegram_grants,notification.telegram_usage,notification.telegram_rates,notification.telegram_audit CASCADE").update();owner.sql("UPDATE notification.telegram_settings SET mode='DISABLED',daily_limit=100,version=0,bot_id=NULL,username=NULL,token_fingerprint=NULL,activation_id=NULL,live_since=NULL,credential_source='LEGACY',secret_version=NULL").update();}
    <T>T db(Supplier<T> action){return tx.execute(s->{app.sql("SELECT set_config('app.bypass_rls','on',true)").query(String.class).single();return action.get();});}
    void configured(String mode){db(()->ledger.verifyBot(123456,"CustokingOpsBot",FP,0,99));db(()->ledger.changeMode(mode,100,1,99,FP));}
    UUID destination(String binding,Long subject,String chat){UUID id=UUID.randomUUID();owner.sql("INSERT INTO notification.telegram_destinations(id,chat_id,bot_id,kind,binding_type,subject_id,label,chat_title,school_id,active,created_by,created_at,updated_at) VALUES(:id,:chat,123456,:kind,:binding,:subject,'Test target','Test target',:school,true,99,:now,:now)")
        .param("id",id).param("chat",Long.parseLong(chat)).param("kind","GROUP".equals(binding)?"GROUP":"PERSON").param("binding",binding).param("subject",subject,java.sql.Types.BIGINT).param("school","SCHOOL".equals(binding)?subject:null,java.sql.Types.BIGINT).param("now",clock.instant().atOffset(ZoneOffset.UTC)).update();return id;}
    Change change(UUID key,Long version,boolean enabled,String mode,List<UUID> destinations,List<String> roles){return change(key,version,enabled,mode,destinations,roles,"ORDER");}
    Change change(UUID key,Long version,boolean enabled,String mode,List<UUID> destinations,List<String> roles,String scope){return new Change(key,version,"Fourth image","OPERATIONS_IMAGE_UPLOADED",4,scope,false,List.of("FLEX"),List.of(1L),destinations,roles,"https://ims.example.test","{school_name}: {order_number} upload {upload_number}. {order_link}",0,enabled,mode);}
    Rule enabled(String mode,List<UUID> destinations,List<String> roles){var c=change(UUID.randomUUID(),null,false,"DRY_RUN",destinations,roles);var created=db(()->rules.save(99,null,c,null));clock.advance(1);return db(()->rules.save(99,created.id(),change(null,1L,true,mode,destinations,roles),"LIVE".equals(mode)?2L:null));}
    Event event(String order,String type,long version,long ordinal){return new Event(UUID.randomUUID(),type,order,1,"FLEX","FLX-1","School","Flex",clock.instant(),77L,"OPERATIONS",version,ordinal,ordinal,"2","design.png",null,"Asia/Kolkata",null,null);}
    Event subItem(long version,long order,String name,Long ordinal){return new Event(UUID.randomUUID(),"OPERATIONS_IMAGE_UPLOADED","ORDER-1",1,"FLEX","FLX-1","School","Flex",clock.instant(),77L,"OPERATIONS",version,order,order,name,"design.png",null,"Asia/Kolkata",ordinal,ordinal);}
    Policy policy(){return new Policy("ORDER-1",1,"FLEX","FLX-1","School","Flex","PLACED",null,"Asia/Kolkata",List.of(new Recipient("SCHOOL","SCHOOL",null,true),new Recipient("OPERATOR:77","OPERATOR",77L,true)));}
    Work captured(Rule rule){clock.advance(1);var e=event("ORDER-1","OPERATIONS_IMAGE_UPLOADED",4,4);assertEquals("RECORDED",db(()->rules.capture(e)));return db(rules::claim).orElseThrow();}
    @Test void stableCreateImmutablePublishedVersionsAndStaleEdits(){
        configured("DRY_RUN");UUID d=destination("GROUP",null,"-1001");var c=change(UUID.randomUUID(),null,false,"DRY_RUN",List.of(d),List.of());var a=db(()->rules.save(99,null,c,null));assertEquals(a,db(()->rules.save(99,null,c,null)));clock.advance(1);
        var b=db(()->rules.save(99,a.id(),change(null,1L,true,"DRY_RUN",List.of(d),List.of()),null));assertEquals(2,b.version());assertEquals(2,db(()->rules.history(a.id())).versions().size());
        assertEquals(409,assertThrows(ResponseStatusException.class,()->db(()->rules.save(99,a.id(),change(null,1L,false,"DRY_RUN",List.of(d),List.of()),null))).getStatusCode().value());
        assertThrows(org.springframework.dao.DataAccessException.class,()->db(()->app.sql("UPDATE notification.telegram_automation_versions SET definition='{}'::jsonb WHERE rule_id=:id").param("id",a.id()).update()));assertEquals(0,app.sql("SELECT count(*) FROM notification.telegram_automation_rules").query(Integer.class).single());
    }
    @Test void onlyExactFutureOrdinalMatchesAndSourceReplaysCannotFanOut(){
        configured("DRY_RUN");var r=enabled("DRY_RUN",List.of(destination("GROUP",null,"-1001")),List.of());var old=event("ORDER-1","OPERATIONS_IMAGE_UPLOADED",3,4);db(()->rules.capture(old));assertTrue(db(rules::claim).isEmpty());clock.advance(1);
        var fourth=event("ORDER-1","OPERATIONS_IMAGE_UPLOADED",4,4);assertEquals("RECORDED",db(()->rules.capture(fourth)));assertEquals("DUPLICATE",db(()->rules.capture(fourth)));assertEquals("SOURCE_REPLAY",db(()->rules.capture(event("ORDER-1","OPERATIONS_IMAGE_UPLOADED",4,4))));db(()->rules.capture(event("ORDER-1","OPERATIONS_IMAGE_UPLOADED",5,5)));
        assertEquals(1,db(()->rules.history(r.id())).occurrences().size());
    }
    @Test void everySubItemReachingItsFourthImageCreatesOneMessageForTheGroup(){
        configured("DRY_RUN");UUID group=destination("GROUP",null,"-1001");var created=db(()->rules.save(99,null,change(UUID.randomUUID(),null,false,"DRY_RUN",List.of(group),List.of(),"SUB_ITEM"),null));clock.advance(1);
        var r=db(()->rules.save(99,created.id(),change(null,1L,true,"DRY_RUN",List.of(group),List.of(),"SUB_ITEM"),null));assertEquals("SUB_ITEM",db(rules::rules).getFirst().uploadScope());clock.advance(1);
        db(()->rules.capture(subItem(4,4,"Sub Item 1",3L)));db(()->rules.capture(subItem(5,5,null,null)));assertTrue(db(rules::claim).isEmpty());
        var first=subItem(6,6,"Sub Item 1",4L);db(()->rules.capture(first));assertEquals("DUPLICATE",db(()->rules.capture(first)));
        db(()->rules.capture(subItem(7,7,"Sub Item 1",5L)));db(()->rules.capture(subItem(8,8,"Sub Item 2",4L)));
        var occurrences=db(()->rules.history(r.id())).occurrences();assertEquals(2,occurrences.size());
        for(int i=0;i<2;i++){var w=db(rules::claim).orElseThrow();assertEquals(4L,w.event().subItemUploadNumber());assertEquals(1,db(()->rules.prepare(w,policy(),true)));}
        assertEquals(2,owner.sql("SELECT count(*) FROM notification.telegram_messages WHERE chat_id=-1001").query(Integer.class).single());assertTrue(db(rules::claim).isEmpty());
    }
    @Test void fixedAndDynamicPathsFreezeAndDeduplicateOnePhysicalChat(){
        configured("LIVE");UUID staff=destination("STAFF",77L,"1001"),contact=destination("CONTACT",null,"1001");var r=enabled("LIVE",List.of(contact),List.of("OPERATOR"));var w=captured(r);assertEquals(1,db(()->rules.prepare(w,policy(),true)));var claim=db(ledger::claim).orElseThrow();assertEquals(1,db(()->rules.history(r.id())).occurrences().getFirst().messages().size());
        var reassigned=new Policy("ORDER-1",1,"FLEX","FLX-1","School","Flex","PLACED",null,"Asia/Kolkata",List.of(new Recipient("OPERATOR:78","OPERATOR",78L,true)));
        // Fixed contact remains independently eligible; the reassigned identity is never substituted.
        assertTrue(db(()->rules.reserve(w,claim,reassigned,true,123456,FP)).isPresent());assertTrue(claim.bindings().contains("OPERATOR:77"));assertFalse(claim.bindings().contains("OPERATOR:78"));
    }
    @Test void replacementEnrollmentAndReassignmentSuppressFrozenDynamicRecipient(){
        configured("LIVE");destination("STAFF",77L,"1001");var r=enabled("LIVE",List.of(),List.of("OPERATOR"));var w=captured(r);assertEquals(1,db(()->rules.prepare(w,policy(),true)));var claim=db(ledger::claim).orElseThrow();
        var p=new Policy("ORDER-1",1,"FLEX","FLX-1","School","Flex","PLACED",null,"Asia/Kolkata",List.of(new Recipient("OPERATOR:78","OPERATOR",78L,true)));destination("STAFF",78L,"1002");assertTrue(db(()->rules.reserve(w,claim,p,true,123456,FP)).isEmpty());assertEquals("SUPPRESSED",db(()->ledger.visible(new Telegram.Actor(99,"OPERATOR_SUPERADMIN"),claim.id())).state());assertEquals(0,owner.sql("SELECT count(*) FROM notification.telegram_attempts").query(Integer.class).single());
    }
    @Test void newEnrollmentAfterOccurrenceCannotJoinDuringDeferredPolicyResolution(){
        configured("LIVE");var r=enabled("LIVE",List.of(),List.of("OPERATOR"));var w=captured(r);clock.advance(1);destination("STAFF",77L,"1001");assertEquals(0,db(()->rules.prepare(w,policy(),true)));assertEquals("NO_ENROLLED_RECIPIENTS",db(()->rules.history(r.id())).occurrences().getFirst().reason());
    }
    @Test void editAfterPreparationFencesOldVersionAtSubmission(){
        configured("LIVE");UUID d=destination("GROUP",null,"-1001");var r=enabled("LIVE",List.of(d),List.of());var w=captured(r);db(()->rules.prepare(w,policy(),true));var claim=db(ledger::claim).orElseThrow();clock.advance(1);db(()->rules.save(99,r.id(),change(null,2L,false,"DRY_RUN",List.of(d),List.of()),null));assertTrue(db(()->rules.reserve(w,claim,policy(),true,123456,FP)).isEmpty());assertEquals("RULE_VERSION_CHANGED",db(()->ledger.visible(new Telegram.Actor(99,"OPERATOR_SUPERADMIN"),claim.id())).reason());
    }
    @Test void dryRunCannotUpgradeAndLateLiveWorkPausesWithoutReservation(){
        configured("LIVE");UUID d=destination("GROUP",null,"-1001");var r=enabled("DRY_RUN",List.of(d),List.of());var w=captured(r);db(()->rules.prepare(w,policy(),true));var claim=db(ledger::claim).orElseThrow();assertEquals("DRY_RUN",claim.mode());assertTrue(db(()->rules.reserve(w,claim,policy(),true,123456,FP)).isEmpty());assertEquals("DRY_RUN",db(()->ledger.visible(new Telegram.Actor(99,"OPERATOR_SUPERADMIN"),claim.id())).state());assertEquals(0,owner.sql("SELECT count(*) FROM notification.telegram_attempts").query(Integer.class).single());
        clock.advance(1);db(()->rules.save(99,r.id(),change(null,2L,true,"LIVE",List.of(d),List.of()),2L));clock.advance(1);db(()->rules.capture(event("ORDER-2","OPERATIONS_IMAGE_UPLOADED",4,4)));clock.advance(901);var late=db(rules::claim).orElseThrow();assertFalse(db(()->rules.admitted(late,true)));assertEquals("PAUSED",db(()->rules.history(r.id())).occurrences().getFirst().state());
    }
    @Test void lifecycleSourcesAreOnceAndNotInferredFromCurrentOrderSnapshots(){
        configured("DRY_RUN");var e=event("ORDER-1","ORDER_COMPLETED",1,0);assertEquals("RECORDED",db(()->rules.capture(e)));assertEquals("SOURCE_REPLAY",db(()->rules.capture(event("ORDER-1","ORDER_COMPLETED",2,0))));assertEquals(1,owner.sql("SELECT count(*) FROM notification.telegram_automation_events").query(Integer.class).single());
    }
    @Test void currentAuthorityAndActivationAreRecheckedBeforeAtomicSharedReservation(){
        configured("LIVE");var r=enabled("LIVE",List.of(destination("GROUP",null,"-1001")),List.of());var w=captured(r);db(()->rules.prepare(w,policy(),true));var claim=db(ledger::claim).orElseThrow();assertTrue(db(()->rules.reserve(w,claim,policy(),false,123456,FP)).isEmpty());assertEquals("RULE_MANAGER_NO_LONGER_AUTHORIZED",db(()->ledger.visible(new Telegram.Actor(99,"OPERATOR_SUPERADMIN"),claim.id())).reason());
    }
    @Test void activationChangesAndLateSubmissionCannotReachProviderReservation(){
        configured("LIVE");UUID d=destination("GROUP",null,"-1001");var r=enabled("LIVE",List.of(d),List.of());var w=captured(r);db(()->rules.prepare(w,policy(),true));var claim=db(ledger::claim).orElseThrow();db(()->ledger.changeMode("DISABLED",100,2,99,FP));db(()->ledger.changeMode("LIVE",100,3,99,FP));assertTrue(db(()->rules.reserve(w,claim,policy(),true,123456,FP)).isEmpty());assertEquals("ACTIVATION_CHANGED",db(()->ledger.visible(new Telegram.Actor(99,"OPERATOR_SUPERADMIN"),claim.id())).reason());assertEquals(0,owner.sql("SELECT count(*) FROM notification.telegram_attempts").query(Integer.class).single());
    }
    @Test void sharedSubmissionUnknownIsNeverAutomaticallyRetried(){
        configured("LIVE");var r=enabled("LIVE",List.of(destination("GROUP",null,"-1001")),List.of());var w=captured(r);db(()->rules.prepare(w,policy(),true));var claim=db(ledger::claim).orElseThrow();var attempt=db(()->rules.reserve(w,claim,policy(),true,123456,FP)).orElseThrow();db(()->{ledger.finish(attempt.id(),new com.custoking.ims.platformservice.infrastructure.telegram.TelegramBotClient.Outcome("UNKNOWN",null,"SUBMISSION_UNCONFIRMED",0));return null;});clock.advance(901);assertTrue(db(ledger::claim).isEmpty());assertEquals("UNKNOWN",db(()->rules.history(r.id())).occurrences().getFirst().messages().getFirst().state());assertEquals(1,owner.sql("SELECT count(*) FROM notification.telegram_attempts").query(Integer.class).single());
    }
    @Test void missingReportingSnapshotIsPendingRatherThanInvalidRule(){
        owner.sql("CREATE SCHEMA IF NOT EXISTS reporting").update();
        owner.sql("CREATE TABLE IF NOT EXISTS reporting.fact_catalog_order(id text PRIMARY KEY,school_id bigint,category text,order_number text,required_by_date date)").update();
        owner.sql("GRANT USAGE ON SCHEMA reporting TO app_rt").update();owner.sql("GRANT SELECT ON reporting.fact_catalog_order TO app_rt").update();
        var rule=TelegramAutomationRules.rule(UUID.randomUUID(),1,clock.instant(),clock.instant(),change(UUID.randomUUID(),null,false,"DRY_RUN",List.of(),List.of("OPERATOR")));
        var failure=assertThrows(ResponseStatusException.class,()->db(()->rules.previewEvent("ABSENT-PREVIEW-ORDER",rule)));
        assertEquals(409,failure.getStatusCode().value());assertEquals("ORDER_PREVIEW_NOT_READY",failure.getReason());
        owner.sql("INSERT INTO reporting.fact_catalog_order VALUES('READY-PREVIEW-ORDER',1,'FLEX','FX-READY','2026-12-31') ON CONFLICT DO NOTHING").update();
        assertEquals("FX-READY",db(()->rules.previewEvent("READY-PREVIEW-ORDER",rule)).orderNumber());
        var sample=db(()->rules.previewEvent("READY-PREVIEW-ORDER",rule));assertEquals("Sub Item 1",sample.subItem());assertEquals(4L,sample.subItemUploadNumber());assertEquals(4L,sample.subItemUploadNumberWithAdmins());
    }
}
