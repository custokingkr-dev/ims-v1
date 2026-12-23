package com.custoking.ims.platformservice.persistence;

import com.custoking.ims.platformservice.application.telegram.Telegram.*;
import com.custoking.ims.platformservice.infrastructure.telegram.TelegramBotClient.Outcome;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;

/** Real migrated notification owner and a NOSUPERUSER/NOBYPASSRLS runtime, not an in-memory queue. */
class TelegramRepositoryIntegrationTest {
    static PostgreSQLContainer<?> pg;
    static JdbcClient owner,app;
    static TransactionTemplate tx;
    static TelegramRepository ledger;
    static TestClock clock=new TestClock();
    static final Actor OSA=new Actor(99,"OPERATOR_SUPERADMIN"),OP=new Actor(77,"OPERATIONS"),OTHER=new Actor(78,"OPERATIONS");
    static final String FP="a".repeat(64);
    static class TestClock extends Clock {
        AtomicReference<Instant> at=new AtomicReference<>(Instant.parse("2026-12-13T06:00:00Z"));
        public Instant instant(){return at.get();}public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId zone){return this;}
        void advance(long seconds){at.updateAndGet(i->i.plusSeconds(seconds));}
    }
    @BeforeAll static void start() {
        pg=new PostgreSQLContainer<>("postgres:16").withUsername("owner").withPassword("owner");pg.start();
        owner=JdbcClient.create(new DriverManagerDataSource(pg.getJdbcUrl(),"owner","owner"));
        owner.sql("CREATE ROLE app_rt LOGIN PASSWORD 'app_rt' NOSUPERUSER NOBYPASSRLS").update();
        Flyway.configure().dataSource(pg.getJdbcUrl(),"owner","owner").schemas("notification").defaultSchema("notification").locations("classpath:db/migration/notification").load().migrate();
        owner.sql("GRANT USAGE ON SCHEMA notification TO app_rt").update();
        var source=new DriverManagerDataSource(pg.getJdbcUrl(),"app_rt","app_rt");app=JdbcClient.create(source);tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setTimeout(10);
        ledger=new TelegramRepository(app,clock);
    }
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    @BeforeEach void clean(){
        clock.at.set(Instant.parse("2026-12-13T06:00:00Z"));
        owner.sql("TRUNCATE notification.telegram_messages,notification.telegram_attempts,notification.telegram_destinations,notification.telegram_grants,notification.telegram_links,notification.telegram_updates,notification.telegram_usage,notification.telegram_rates,notification.telegram_date_events,notification.telegram_audit CASCADE").update();
        owner.sql("UPDATE notification.telegram_settings SET credential_source='LEGACY',secret_version=null,mode='DISABLED',daily_limit=100,version=0,bot_id=null,username=null,token_fingerprint=null,activation_id=null,live_since=null,poll_offset=0,poll_token=null,poll_until=null,last_failure=null").update();
    }
    <T>T db(Supplier<T> action){return tx.execute(status->{app.sql("SELECT set_config('app.bypass_rls','on',true)").query(String.class).single();return action.get();});}
    void configured(String mode,int daily){db(()->ledger.verifyBot(123456,"CustokingOpsBot",FP,0,99));db(()->ledger.changeMode(mode,daily,1,99,FP));}
    UUID destination(String kind,String chat){
        UUID id=UUID.randomUUID();owner.sql("INSERT INTO notification.telegram_destinations(id,chat_id,bot_id,kind,binding_type,label,chat_title,active,created_by,created_at,updated_at) VALUES(:id,:chat,123456,:kind,:binding,'Synthetic target','Synthetic target',true,99,:now,:now)")
                .param("id",id).param("chat",Long.parseLong(chat)).param("kind",kind).param("binding",kind.equals("GROUP")?"GROUP":"CONTACT").param("now",clock.instant().atOffset(ZoneOffset.UTC)).update();
        owner.sql("INSERT INTO notification.telegram_grants(destination_id,user_id) VALUES(:id,77)").param("id",id).update();return id;
    }
    Message create(UUID dest,UUID key,String text,boolean draft){return db(()->ledger.create(OP,key,dest,text,null,draft));}
    @Test void selfServiceRotationDisablesOldActivationPreservesSameBotCursorAndDisconnectPreventsFallback(){
        configured("LIVE",100);var message=create(destination("GROUP","-1001"),UUID.randomUUID(),"Old activation",false);var claim=db(ledger::claim).orElseThrow();
        owner.sql("UPDATE notification.telegram_settings SET poll_offset=120,poll_token=:token,poll_until=:until").param("token",UUID.randomUUID()).param("until",clock.instant().plusSeconds(30).atOffset(ZoneOffset.UTC)).update();
        var rotated=db(()->ledger.connectBot(123456,"CustokingOpsBot","b".repeat(64),"projects/1087017280590/secrets/company-bot/versions/7",2,99));
        assertEquals("DISABLED",rotated.mode());assertNull(rotated.activationId());assertEquals(120,rotated.pollOffset());assertNull(rotated.pollToken());assertEquals("MANAGED",rotated.credentialSource());
        assertTrue(db(()->ledger.reserve(claim,true,123456,FP)).isEmpty());assertNotEquals("SUBMITTING",db(()->ledger.visible(OP,message.id())).state());
        assertEquals(409,assertThrows(ResponseStatusException.class,()->db(()->ledger.disconnectBot(2,99))).getStatusCode().value());
        var disconnected=db(()->ledger.disconnectBot(rotated.version(),99));assertEquals("DISCONNECTED",disconnected.credentialSource());assertNull(disconnected.secretVersion());assertNull(disconnected.botId());assertNull(disconnected.fingerprint());assertEquals("DISABLED",disconnected.mode());
        assertEquals(0,owner.sql("SELECT count(*) FROM notification.telegram_audit WHERE entity_id LIKE '%versions%' OR entity_id LIKE '%"+"b".repeat(64)+"%'").query(Integer.class).single());
    }
    @Test void managedCredentialCannotHaveNullOrLatestVersionAndRuntimeCannotBroadenSettingsPrivileges(){
        assertThrows(org.springframework.dao.DataAccessException.class,()->owner.sql("UPDATE notification.telegram_settings SET credential_source='MANAGED',secret_version=NULL").update());
        assertThrows(org.springframework.dao.DataAccessException.class,()->owner.sql("UPDATE notification.telegram_settings SET credential_source='MANAGED',secret_version='projects/1087017280590/secrets/company-bot/versions/latest'").update());
        assertThrows(org.springframework.dao.DataAccessException.class,()->db(()->app.sql("DELETE FROM notification.telegram_settings").update()));
    }
    @Test void ordinaryRuntimeNeedsExplicitOwnerScopeAndCannotRewriteImmutableMessageFacts(){
        assertFalse(app.sql("SELECT rolsuper OR rolbypassrls FROM pg_roles WHERE rolname=current_user").query(Boolean.class).single());
        assertEquals(0,app.sql("SELECT count(*) FROM notification.telegram_settings").query(Integer.class).single());
        configured("LIVE",100);var d=destination("GROUP","-1001");var m=create(d,UUID.randomUUID(),"Hello",false);
        assertThrows(org.springframework.dao.DataAccessException.class,()->db(()->app.sql("UPDATE notification.telegram_messages SET actor_id=78 WHERE id=:id").param("id",m.id()).update()));
    }
    @Test void realWorkerSuspendsCallerTransactionsForAuthorityAndProviderAndPersistsAcceptance(){
        configured("LIVE",100);var m=create(destination("GROUP","-1001"),UUID.randomUUID(),"Hello",false);
        var config=org.mockito.Mockito.mock(com.custoking.ims.platformservice.infrastructure.telegram.TelegramConfiguration.class);
        var bot=org.mockito.Mockito.mock(com.custoking.ims.platformservice.infrastructure.telegram.TelegramBotClient.class);
        var authority=org.mockito.Mockito.mock(com.custoking.ims.platformservice.infrastructure.telegram.TelegramIdentityClient.class);
        org.mockito.Mockito.when(config.configured()).thenReturn(true);org.mockito.Mockito.when(config.liveAdmission()).thenReturn(true);org.mockito.Mockito.when(config.fingerprint()).thenReturn(FP);
        org.mockito.Mockito.when(authority.allowed(77,"OPERATIONS","telegram:send")).thenAnswer(call->{assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());return true;});
        org.mockito.Mockito.when(bot.send("-1001","Hello",123456)).thenAnswer(call->{assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());return new Outcome("ACCEPTED","17","TELEGRAM_ACCEPTED",0);});
        var store=new com.custoking.ims.platformservice.application.telegram.TelegramStore(app,tx.getTransactionManager());
        var worker=new com.custoking.ims.platformservice.application.telegram.TelegramWorker(store,ledger,authority,bot,config);
        tx.execute(status->{assertTrue(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());assertEquals(1,worker.drainBatch());assertTrue(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());return null;});
        assertEquals("SENT",db(()->ledger.visible(OP,m.id())).state());assertEquals(17L,db(()->ledger.visible(OP,m.id())).telegramMessageId());
        org.mockito.Mockito.verify(bot,org.mockito.Mockito.times(1)).send("-1001","Hello",123456);
    }
    @Test void identicalRetriesReturnOneMessageAndChangedOrUnauthorizedCommandsFail(){
        configured("LIVE",100);UUID d=destination("GROUP","-1001"),key=UUID.randomUUID();var a=create(d,key,"Hello",false);var b=create(d,key,"Hello",false);
        assertEquals(a.id(),b.id());assertEquals(1,owner.sql("SELECT count(*) FROM notification.telegram_messages").query(Integer.class).single());
        assertEquals(409,assertThrows(ResponseStatusException.class,()->create(d,key,"Changed",false)).getStatusCode().value());
        assertEquals(403,assertThrows(ResponseStatusException.class,()->db(()->ledger.create(OTHER,UUID.randomUUID(),d,"Denied",null,false))).getStatusCode().value());
        assertEquals(404,assertThrows(ResponseStatusException.class,()->db(()->ledger.visible(OTHER,a.id()))).getStatusCode().value());
    }
    @Test void draftEditAndCancelAreVersionedAndPastSchedulesAreRejected(){
        configured("LIVE",100);UUID d=destination("GROUP","-1001");var a=create(d,UUID.randomUUID(),"Draft",true);
        var edited=db(()->ledger.edit(OP,a.id(),a.version(),d,"Tomorrow",clock.instant().plusSeconds(3600),false));assertEquals("SCHEDULED",edited.state());
        assertEquals(409,assertThrows(ResponseStatusException.class,()->db(()->ledger.cancel(OP,a.id(),a.version()))).getStatusCode().value());
        assertEquals("CANCELLED",db(()->ledger.cancel(OP,a.id(),edited.version())).state());
        assertEquals(400,assertThrows(ResponseStatusException.class,()->db(()->ledger.create(OP,UUID.randomUUID(),d,"Late",clock.instant().minusSeconds(1),false))).getStatusCode().value());
    }
    @Test void onlyOneConcurrentReservationCanSubmitTheSameClaim() throws Exception {
        configured("LIVE",100);var m=create(destination("GROUP","-1001"),UUID.randomUUID(),"Hello",false);var claim=db(ledger::claim).orElseThrow();
        try(var pool=Executors.newFixedThreadPool(2)){
            var a=pool.submit(()->db(()->ledger.reserve(claim,true,123456,FP)));var b=pool.submit(()->db(()->ledger.reserve(claim,true,123456,FP)));
            assertEquals(1,(a.get().isPresent()?1:0)+(b.get().isPresent()?1:0));
        }
        assertEquals("SUBMITTING",db(()->ledger.visible(OP,m.id())).state());assertEquals(1,owner.sql("SELECT count(*) FROM notification.telegram_attempts").query(Integer.class).single());
    }
    @Test void expiredSubmissionBecomesUnknownWithoutAnotherReservation(){
        configured("LIVE",100);var m=create(destination("GROUP","-1001"),UUID.randomUUID(),"Hello",false);var claim=db(ledger::claim).orElseThrow();db(()->ledger.reserve(claim,true,123456,FP)).orElseThrow();
        clock.advance(121);assertTrue(db(ledger::claim).isEmpty());assertEquals("UNKNOWN",db(()->ledger.visible(OP,m.id())).state());
        assertEquals(1,owner.sql("SELECT count(*) FROM notification.telegram_attempts").query(Integer.class).single());
    }
    @Test void modeChangesAndOldActivationNeverReplayQueuedMessages(){
        configured("LIVE",100);var m=create(destination("GROUP","-1001"),UUID.randomUUID(),"Hello",false);var claim=db(ledger::claim).orElseThrow();
        db(()->ledger.changeMode("DISABLED",100,2,99,FP));db(()->ledger.changeMode("LIVE",100,3,99,FP));
        assertTrue(db(()->ledger.reserve(claim,true,123456,FP)).isEmpty());assertEquals("PAUSED",db(()->ledger.visible(OP,m.id())).state());
    }
    @Test void revokedAccessAndCurrentActorDenialCannotReachASend(){
        configured("LIVE",100);UUID d=destination("GROUP","-1001");var m=create(d,UUID.randomUUID(),"Hello",false);var claim=db(ledger::claim).orElseThrow();
        owner.sql("DELETE FROM notification.telegram_grants WHERE destination_id=:id").param("id",d).update();
        assertTrue(db(()->ledger.reserve(claim,true,123456,FP)).isEmpty());assertEquals("SUPPRESSED",db(()->ledger.visible(OP,m.id())).state());
        owner.sql("INSERT INTO notification.telegram_grants VALUES(:id,77)").param("id",d).update();
        create(d,UUID.randomUUID(),"Again",false);var denied=db(ledger::claim).orElseThrow();assertTrue(db(()->ledger.reserve(denied,false,123456,FP)).isEmpty());
        assertEquals(0,owner.sql("SELECT count(*) FROM notification.telegram_attempts").query(Integer.class).single());
    }
    @Test void dailyLimitAndPhysicalGroupRateAreReservedAtomically(){
        configured("LIVE",1);UUID d=destination("GROUP","-1001");create(d,UUID.randomUUID(),"First",false);create(d,UUID.randomUUID(),"Second",false);
        var first=db(ledger::claim).orElseThrow();assertTrue(db(()->ledger.reserve(first,true,123456,FP)).isPresent());
        clock.advance(4);var second=db(ledger::claim).orElseThrow();assertTrue(db(()->ledger.reserve(second,true,123456,FP)).isEmpty());assertEquals("PAUSED",db(()->ledger.visible(OP,second.id())).state());
    }
    @Test void knownRateLimitCanRetryButUnknownAndAcceptedOutcomesCannot(){
        configured("LIVE",100);var m=create(destination("GROUP","-1001"),UUID.randomUUID(),"Hello",false);var c=db(ledger::claim).orElseThrow();var attempt=db(()->ledger.reserve(c,true,123456,FP)).orElseThrow();
        db(()->{ledger.finish(attempt.id(),new Outcome("RATE_LIMIT",null,"RATE_LIMIT",20));return null;});assertTrue(db(ledger::claim).isEmpty());clock.advance(21);
        var retry=db(ledger::claim).orElseThrow();var second=db(()->ledger.reserve(retry,true,123456,FP)).orElseThrow();assertEquals(2,second.number());
        db(()->{ledger.finish(second.id(),new Outcome("UNKNOWN",null,"SUBMISSION_UNCONFIRMED",0));return null;});clock.advance(500);
        assertTrue(db(ledger::claim).isEmpty());assertEquals("UNKNOWN",db(()->ledger.visible(OP,m.id())).state());
    }
    @Test void registrationIsOneUseBotBoundAndOffsetCommitsWithTheResult(){
        configured("DISABLED",100);
        var spec=new LinkSpec("PERSON","STAFF",77L,"OPERATIONS","My Telegram",null,null);
        String secret="a".repeat(32);db(()->ledger.issueLink(OP,spec,TelegramRepository.hash(secret)));
        var poll=db(()->ledger.beginPoll(123456,FP)).orElseThrow();
        assertTrue(db(()->ledger.beginPoll(123456,FP)).isEmpty());
        var link=db(()->ledger.link(TelegramRepository.hash(secret),123456)).orElseThrow();
        assertEquals("REGISTERED",db(()->ledger.register(poll,10,link,"1234","Person",true)));
        assertEquals("DUPLICATE",db(()->ledger.register(poll,10,link,"1234","Person",true)));
        assertEquals("LINK_UNAVAILABLE",db(()->ledger.register(poll,11,link,"9999","Other",true)));
        assertEquals(12,db(ledger::settings).pollOffset());
        assertEquals(1,db(()->ledger.destinations(OP)).size());
        db(()->{ledger.stop(poll,12,"1234");return null;});
        assertFalse(db(()->ledger.destinations(OP)).getFirst().active());
        db(()->{ledger.endPoll(poll,null);return null;});assertTrue(db(()->ledger.beginPoll(123456,FP)).isPresent());
    }
    @Test void anIdenticalLostResponseRetryStillReturnsTheMessageAfterItsScheduleHasPassed(){
        configured("LIVE",100);var d=destination("GROUP","-1001");var key=UUID.randomUUID();var due=clock.instant().plusSeconds(60);
        var first=db(()->ledger.create(OP,key,d,"Scheduled",due,false));clock.advance(120);
        assertEquals(first.id(),db(()->ledger.create(OP,key,d,"Scheduled",due,false)).id());
    }
    @Test void cancellationAfterClaimButBeforeSubmissionPreventsReservation(){
        configured("LIVE",100);var m=create(destination("GROUP","-1001"),UUID.randomUUID(),"Cancel me",false);var claim=db(ledger::claim).orElseThrow();
        assertEquals("CANCELLED",db(()->ledger.cancel(OP,m.id(),claim.version())).state());assertTrue(db(()->ledger.reserve(claim,true,123456,FP)).isEmpty());
        assertEquals(0,owner.sql("SELECT count(*) FROM notification.telegram_attempts").query(Integer.class).single());
    }
    @Test void staffStopCannotBeOverriddenByAnAdministrativeActivation(){
        configured("DISABLED",100);var d=destination("PERSON","1234");var original=db(()->ledger.destination(d));
        var disabled=db(()->ledger.updateDestination(OSA,d,original.version(),"Contact",null,null,false,Set.of()));
        assertEquals(409,assertThrows(ResponseStatusException.class,()->db(()->ledger.updateDestination(OSA,d,disabled.version(),"Contact",null,null,true,Set.of()))).getStatusCode().value());
    }
    @Test void aLateOldAuthenticationRejectionCannotDisableANewActivation(){
        configured("LIVE",100);create(destination("GROUP","-1001"),UUID.randomUUID(),"Hello",false);var claim=db(ledger::claim).orElseThrow();var attempt=db(()->ledger.reserve(claim,true,123456,FP)).orElseThrow();
        db(()->ledger.changeMode("DISABLED",100,2,99,FP));var current=db(()->ledger.changeMode("LIVE",100,3,99,FP));
        db(()->{ledger.finish(attempt.id(),new Outcome("REJECTED",null,"BOT_UNAUTHORIZED",0));return null;});
        assertEquals("LIVE",db(ledger::settings).mode());assertEquals(current.activationId(),db(ledger::settings).activationId());
    }
    @Test void lateDestinationRejectionCannotDeactivateAFreshEnrollment(){
        configured("LIVE",100);var d=destination("GROUP","-1001");create(d,UUID.randomUUID(),"Hello",false);var claim=db(ledger::claim).orElseThrow();var attempt=db(()->ledger.reserve(claim,true,123456,FP)).orElseThrow();
        db(()->ledger.updateDestination(OSA,d,0,"Renamed",null,null,true,Set.of(77L)));
        db(()->{ledger.finish(attempt.id(),new Outcome("REJECTED",null,"DESTINATION_REJECTED",0));return null;});
        assertTrue(db(()->ledger.destination(d)).active());
    }
    @Test void aKnownProviderRateLimitAlsoDefersOtherChatsForThatBot(){
        configured("LIVE",100);create(destination("PERSON","1234"),UUID.randomUUID(),"First",false);var first=db(ledger::claim).orElseThrow();var attempt=db(()->ledger.reserve(first,true,123456,FP)).orElseThrow();
        db(()->{ledger.finish(attempt.id(),new Outcome("RATE_LIMIT",null,"RATE_LIMIT",30));return null;});clock.advance(2);
        create(destination("PERSON","5678"),UUID.randomUUID(),"Second",false);var second=db(ledger::claim).orElseThrow();
        assertTrue(db(()->ledger.reserve(second,true,123456,FP)).isEmpty());assertEquals("RATE_LIMIT_WAIT",db(()->ledger.visible(OP,second.id())).reason());
    }
    @Test void invalidOrExpiredRegistrationCannotReplaceAnExistingBinding(){
        configured("DISABLED",100);var spec=new LinkSpec("PERSON","STAFF",77L,"OPERATIONS","My Telegram",null,null);
        db(()->ledger.issueLink(OP,spec,"b".repeat(64)));var link=db(()->ledger.link("b".repeat(64),123456)).orElseThrow();
        var poll=db(()->ledger.beginPoll(123456,FP)).orElseThrow();
        assertEquals("INVALID_REGISTRATION",db(()->ledger.register(poll,1,link,"-1001","Group",true)));
        assertEquals("AUTHORITY_REVOKED",db(()->ledger.register(poll,2,link,"1234","Person",false)));
        clock.advance(1801);assertTrue(db(()->ledger.link("b".repeat(64),123456)).isEmpty());
        assertTrue(db(()->ledger.destinations(OP)).isEmpty());
        assertEquals(403,assertThrows(ResponseStatusException.class,()->db(()->ledger.issueLink(OP,new LinkSpec("PERSON","STAFF",78L,"OPERATIONS","Other",null,null),"c".repeat(64)))).getStatusCode().value());
    }
    @Test void destinationAndGrantEditsAreVersionedAndInvalidateQueuedBindings(){
        configured("LIVE",100);var id=destination("GROUP","-1001");var original=db(()->ledger.destination(id));
        var m=create(id,UUID.randomUUID(),"Queued",false);
        var edited=db(()->ledger.updateDestination(OSA,id,original.version(),"Factory",null,9L,false,Set.of(78L)));
        assertFalse(edited.active());assertTrue(edited.bindingVersion()>original.bindingVersion());
        assertFalse(db(()->ledger.access(OP,edited)));assertTrue(db(()->ledger.access(OTHER,edited)));
        assertEquals(409,assertThrows(ResponseStatusException.class,()->db(()->ledger.updateDestination(OSA,id,0,"Stale",null,null,true,Set.of()))).getStatusCode().value());
        var c=db(ledger::claim).orElseThrow();assertTrue(db(()->ledger.reserve(c,true,123456,FP)).isEmpty());assertEquals("SUPPRESSED",db(()->ledger.visible(OP,m.id())).state());
    }
    @Test void dryRunAndDisabledDraftsNeverReserveProviderAttempts(){
        configured("DRY_RUN",100);var m=create(destination("PERSON","1234"),UUID.randomUUID(),"Hello",false);var c=db(ledger::claim).orElseThrow();
        assertTrue(db(()->ledger.reserve(c,true,123456,FP)).isEmpty());assertEquals("DRY_RUN",db(()->ledger.visible(OP,m.id())).state());
        db(()->ledger.changeMode("DISABLED",100,2,99,FP));var draft=create(m.destinationId(),UUID.randomUUID(),"Draft",true);assertEquals("DRAFT",draft.state());
        assertEquals(0,owner.sql("SELECT count(*) FROM notification.telegram_attempts").query(Integer.class).single());
    }
    com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.DateAlertEvent dateEvent(){return new com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.DateAlertEvent(UUID.randomUUID(),"CK-1",1,"TIES",5,"Planning",1,"2026-12-15","2026-12-18",99,clock.instant());}
    com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.DateAlertPolicy policy(com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.DateAlertEvent event,boolean eligible){
        return new com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.DateAlertPolicy(event.eventId(),event.orderId(),1,"TE-1","Synthetic School","Staff",List.of(
            new com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.Recipient("SCHOOL","SCHOOL",null,null,false,0,"CONSENT_REQUIRED",eligible),
            new com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.Recipient("OPERATOR:77","OPERATOR",77L,null,false,0,"MISSING_PHONE",eligible)),"ACTIVE");
    }
    UUID enrolled(String binding,long subject,String chat){
        var id=destination("PERSON",chat);owner.sql("UPDATE notification.telegram_destinations SET binding_type=:binding,subject_id=:subject,school_id=CASE WHEN :binding='SCHOOL' THEN :subject ELSE NULL END,created_at=:past,updated_at=:past WHERE id=:id")
            .param("binding",binding).param("subject",subject).param("past",clock.instant().minusSeconds(10).atOffset(ZoneOffset.UTC)).param("id",id).update();return id;
    }
    @Test void dateHandoffIsIdempotentAndDeduplicatesFixedEnrolledBindingsWithoutWhatsappConsent(){
        configured("LIVE",100);enrolled("SCHOOL",1,"1234");enrolled("STAFF",77,"1234");var event=dateEvent();
        assertEquals("QUEUED",db(()->ledger.captureDate(event)));assertEquals("QUEUED",db(()->ledger.captureDate(event)));
        var c=db(ledger::claimDate).orElseThrow();assertEquals(1,db(()->ledger.prepareDate(c,policy(event,true))));
        var message=db(ledger::claim).orElseThrow();assertEquals("SYSTEM",message.actorRole());assertEquals(event.eventId(),message.eventId());
        assertEquals(1,owner.sql("SELECT count(*) FROM notification.telegram_messages").query(Integer.class).single());
        assertEquals(2,owner.sql("SELECT jsonb_array_length(bindings) FROM notification.telegram_messages").query(Integer.class).single());
        var reserved=db(()->ledger.reserveDate(message,Set.of("SCHOOL","OPERATOR:77"),123456,FP)).orElseThrow();assertEquals("1234",reserved.chatId());
    }
    @Test void dateEventsCannotAddAContactEnrolledAfterTheChangeOrReplayAnOldActivation(){
        configured("LIVE",100);var event=dateEvent();db(()->ledger.captureDate(event));clock.advance(5);enrolled("SCHOOL",1,"1234");
        // The helper seeds ten seconds in the past; this fixture explicitly puts enrollment after the event.
        owner.sql("UPDATE notification.telegram_destinations SET updated_at=:now").param("now",clock.instant().atOffset(ZoneOffset.UTC)).update();
        var c=db(ledger::claimDate).orElseThrow();assertEquals(0,db(()->ledger.prepareDate(c,policy(event,true))));assertTrue(db(ledger::claim).isEmpty());
        var old=dateEvent();db(()->ledger.captureDate(old));db(()->ledger.changeMode("DISABLED",100,2,99,FP));db(()->ledger.changeMode("LIVE",100,3,99,FP));
        var prior=db(ledger::claimDate).orElseThrow();assertEquals(0,db(()->ledger.prepareDate(prior,policy(old,true))));assertEquals("PAUSED",db(()->ledger.dateState(old.eventId())));
    }
    @Test void dateBindingReplacementAndLogicalRevocationSuppressBeforeSubmission(){
        configured("LIVE",100);var d=enrolled("SCHOOL",1,"1234");var event=dateEvent();db(()->ledger.captureDate(event));var c=db(ledger::claimDate).orElseThrow();db(()->ledger.prepareDate(c,policy(event,true)));
        var message=db(ledger::claim).orElseThrow();db(()->ledger.updateDestination(OSA,d,0,"Changed",null,null,true,Set.of()));
        assertTrue(db(()->ledger.reserveDate(message,Set.of("SCHOOL"),123456,FP)).isEmpty());assertEquals("SUPPRESSED",db(()->ledger.visible(OSA,message.id())).state());
        clock.advance(1);var next=dateEvent();db(()->ledger.captureDate(next));var second=db(ledger::claimDate).orElseThrow();db(()->ledger.prepareDate(second,policy(next,true)));var denied=db(ledger::claim).orElseThrow();
        assertTrue(db(()->ledger.reserveDate(denied,Set.of(),123456,FP)).isEmpty());assertEquals(0,owner.sql("SELECT count(*) FROM notification.telegram_attempts").query(Integer.class).single());
    }
    @Test void disabledDatesAreRetainedWithoutAJobAndDryRunDatesCannotBecomeLive(){
        configured("DISABLED",100);var disabled=dateEvent();assertEquals("SUPPRESSED",db(()->ledger.captureDate(disabled)));assertTrue(db(ledger::claimDate).isEmpty());
        db(()->ledger.changeMode("DRY_RUN",100,2,99,FP));enrolled("SCHOOL",1,"1234");var event=dateEvent();db(()->ledger.captureDate(event));var c=db(ledger::claimDate).orElseThrow();assertEquals(1,db(()->ledger.prepareDate(c,policy(event,true))));
        db(()->ledger.changeMode("LIVE",100,3,99,FP));var message=db(ledger::claim).orElseThrow();assertTrue(db(()->ledger.reserveDate(message,Set.of("SCHOOL"),123456,FP)).isEmpty());assertEquals("DRY_RUN",db(()->ledger.visible(OSA,message.id())).state());
    }
    @Test void fixedDateContentAndBindingsCannotBeRewrittenByTheRuntimeRole(){
        configured("LIVE",100);enrolled("SCHOOL",1,"1234");var event=dateEvent();db(()->ledger.captureDate(event));var c=db(ledger::claimDate).orElseThrow();db(()->ledger.prepareDate(c,policy(event,true)));
        assertThrows(org.springframework.dao.DataAccessException.class,()->db(()->app.sql("UPDATE notification.telegram_messages SET text='Changed' WHERE event_id=:id").param("id",event.eventId()).update()));
        assertThrows(org.springframework.dao.DataAccessException.class,()->db(()->app.sql("UPDATE notification.telegram_messages SET bindings='[]'::jsonb WHERE event_id=:id").param("id",event.eventId()).update()));
    }
    @Test void dateHistoryIsOrderScopedAndExposesRecipientRolesWithoutChatAddresses(){
        configured("LIVE",100);enrolled("SCHOOL",1,"1234");var event=dateEvent();db(()->ledger.captureDate(event));var c=db(ledger::claimDate).orElseThrow();db(()->ledger.prepareDate(c,policy(event,true)));
        var status=db(()->ledger.dateStatus(event.eventId(),"CK-1"));assertEquals("LIVE",status.recordedMode());assertEquals("PREPARED",status.status());assertEquals(List.of("SCHOOL"),status.messages().getFirst().recipientKeys());
        assertEquals(404,assertThrows(ResponseStatusException.class,()->db(()->ledger.dateStatus(event.eventId(),"OTHER"))).getStatusCode().value());
    }
    @Test void manualSchedulesPauseAfterTheApprovedFifteenMinuteWindowAndCanBeReviewed(){
        configured("LIVE",100);var m=create(destination("GROUP","-1001"),UUID.randomUUID(),"Hello",false);clock.advance(901);var claim=db(ledger::claim).orElseThrow();
        assertTrue(db(()->ledger.reserve(claim,true,123456,FP)).isEmpty());var paused=db(()->ledger.visible(OP,m.id()));assertEquals("PAUSED",paused.state());assertEquals("SCHEDULE_MISSED",paused.reason());
        var reviewed=db(()->ledger.edit(OP,m.id(),paused.version(),m.destinationId(),m.text(),null,false));assertEquals("QUEUED",reviewed.state());
        var ready=db(ledger::claim).orElseThrow();assertTrue(db(()->ledger.reserve(ready,true,123456,FP)).isPresent());
    }
    @Test void lateDateHandoffsAndPreparedAlertsCannotResetTheOriginalFifteenMinuteWindow(){
        configured("LIVE",100);enrolled("SCHOOL",1,"1234");var delayed=dateEvent();clock.advance(901);
        assertEquals("PAUSED",db(()->ledger.captureDate(delayed)));assertTrue(db(ledger::claimDate).isEmpty());
        var fresh=dateEvent();db(()->ledger.captureDate(fresh));var c=db(ledger::claimDate).orElseThrow();db(()->ledger.prepareDate(c,policy(fresh,true)));clock.advance(901);
        var job=db(ledger::claim).orElseThrow();assertTrue(db(()->ledger.reserveDate(job,Set.of("SCHOOL"),123456,FP)).isEmpty());assertEquals("SCHEDULE_MISSED",db(()->ledger.visible(OSA,job.id())).reason());
    }
    @Test void legacyDateHistoryReportsNoTelegramRecordWithoutHidingNewerEvents(){
        configured("DISABLED",100);var event=dateEvent();var old=new OperationalWhatsappRepository(app,tools.jackson.databind.json.JsonMapper.builder().build(),clock);db(()->old.enqueue(event));
        var legacy=db(()->ledger.dateStatus(event.eventId(),event.orderId()));assertEquals("NOT_RECORDED",legacy.recordedMode());assertEquals("NOT_RECORDED",legacy.status());assertTrue(legacy.messages().isEmpty());
        assertEquals(404,assertThrows(ResponseStatusException.class,()->db(()->ledger.dateStatus(event.eventId(),"OTHER"))).getStatusCode().value());
        db(()->ledger.captureDate(event));assertEquals("DISABLED",db(()->ledger.dateStatus(event.eventId(),event.orderId())).recordedMode());
    }
    @Test void sameBotTokenRotationPreservesItsCursorAndADuplicateBatchCannotStrandStop(){
        configured("DISABLED",100);var d=destination("PERSON","1234");var first=db(()->ledger.beginPoll(123456,FP)).orElseThrow();
        for(long id=100;id<110;id++){long update=id;db(()->ledger.recordUpdate(first,update,"IGNORED_MESSAGE"));}
        db(()->{ledger.endPoll(first,null);return null;});String rotated="b".repeat(64);db(()->ledger.verifyBot(123456,"CustokingOpsBot",rotated,2,99));
        assertEquals(110,db(ledger::settings).pollOffset());var second=db(()->ledger.beginPoll(123456,rotated)).orElseThrow();
        // Recovery also repairs an older cursor when every returned update was already committed.
        owner.sql("UPDATE notification.telegram_settings SET poll_offset=0").update();
        for(long id=100;id<110;id++){long update=id;assertEquals("DUPLICATE",db(()->ledger.recordUpdate(second,update,"IGNORED_MESSAGE")));}
        assertEquals(110,db(ledger::settings).pollOffset());db(()->{ledger.stop(second,110,"1234");return null;});assertFalse(db(()->ledger.destination(d)).active());assertEquals(111,db(ledger::settings).pollOffset());
    }
    @Test void anUnseenProviderUpdateAfterAQuietWeekMayStartALowerSequence(){
        configured("DISABLED",100);var d=destination("PERSON","1234");var before=db(()->ledger.beginPoll(123456,FP)).orElseThrow();db(()->ledger.recordUpdate(before,899999999,"IGNORED_MESSAGE"));
        db(()->{ledger.endPoll(before,null);return null;});clock.advance(8*86400);var poll=db(()->ledger.beginPoll(123456,FP)).orElseThrow();assertEquals(900000000,poll.pollOffset());
        db(()->{ledger.stop(poll,100000000,"1234");return null;});assertFalse(db(()->ledger.destination(d)).active());assertEquals(100000001,db(ledger::settings).pollOffset());
        assertEquals("DUPLICATE",db(()->ledger.recordUpdate(poll,100000000,"DESTINATION_STOPPED")));assertEquals(100000001,db(ledger::settings).pollOffset());
    }
    @Test void schoolInvitationsCannotContradictTheirFixedSchoolIdentity(){
        configured("DISABLED",100);assertEquals(400,assertThrows(ResponseStatusException.class,()->db(()->ledger.issueLink(OSA,new LinkSpec("PERSON","SCHOOL",1L,null,"School A",2L,null),"d".repeat(64)))).getStatusCode().value());
        var link=db(()->ledger.issueLink(OSA,new LinkSpec("PERSON","SCHOOL",1L,null,"School A",null,null),"e".repeat(64)));assertEquals(1L,link.spec().schoolId());
        var poll=db(()->ledger.beginPoll(123456,FP)).orElseThrow();assertEquals("REGISTERED",db(()->ledger.register(poll,1,link,"1234","Contact",true)));
        var d=db(()->ledger.destinations(OSA)).getFirst();assertEquals(d.subjectId(),d.schoolId());
    }
    @Test void aSchoolContactCannotBeReassignedByEditingItsSchoolMetadata(){
        configured("DISABLED",100);var id=enrolled("SCHOOL",1,"1234");
        assertEquals(400,assertThrows(ResponseStatusException.class,()->db(()->ledger.updateDestination(OSA,id,0,"School B",2L,null,true,Set.of()))).getStatusCode().value());
        var renamed=db(()->ledger.updateDestination(OSA,id,0,"Renamed contact",null,null,true,Set.of()));assertEquals(1L,renamed.subjectId());assertEquals(1L,renamed.schoolId());
        assertThrows(org.springframework.dao.DataAccessException.class,()->owner.sql("UPDATE notification.telegram_destinations SET school_id=2 WHERE id=:id").param("id",id).update());
    }
}
