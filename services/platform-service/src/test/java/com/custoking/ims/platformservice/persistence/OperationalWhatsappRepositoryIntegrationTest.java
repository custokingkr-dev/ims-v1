package com.custoking.ims.platformservice.persistence;

import com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;

/** Real runtime-role transactions: a paid reservation precedes any external HTTP. */
class OperationalWhatsappRepositoryIntegrationTest {
    static PostgreSQLContainer<?> pg;
    static JdbcClient owner,app;
    static TransactionTemplate tx;
    static DataSourceTransactionManager manager;
    static OperationalWhatsappRepository ledger;
    static final Instant NOW=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
    @BeforeAll static void database() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker required");
        pg=new PostgreSQLContainer<>("postgres:16").withUsername("owner").withPassword("owner");pg.start();
        owner=JdbcClient.create(new DriverManagerDataSource(pg.getJdbcUrl(),"owner","owner"));
        owner.sql("CREATE ROLE app_rt LOGIN PASSWORD 'test' NOSUPERUSER NOBYPASSRLS NOINHERIT NOCREATEROLE NOCREATEDB").update();
        owner.sql("ALTER DEFAULT PRIVILEGES GRANT ALL ON TABLES TO app_rt").update();
        Flyway.configure().dataSource(pg.getJdbcUrl(),"owner","owner").schemas("notification").defaultSchema("notification")
                .locations("classpath:db/migration/notification").load().migrate();
        owner.sql("GRANT USAGE ON SCHEMA notification TO app_rt").update();
        var source=new DriverManagerDataSource(pg.getJdbcUrl(),"app_rt","test");app=JdbcClient.create(source);
        manager=new DataSourceTransactionManager(source);tx=new TransactionTemplate(manager);tx.setTimeout(10);
        ledger=new OperationalWhatsappRepository(app,new ObjectMapper(),Clock.fixed(NOW,ZoneOffset.UTC));
    }
    @AfterAll static void close() {if(pg!=null) pg.stop();}
    @BeforeEach void clean() {
        com.custoking.ims.platformservice.security.TenantContext.clear();
        owner.sql("TRUNCATE notification.order_date_alert_attempts,notification.order_date_alert_recipients,notification.order_date_alert_events,notification.order_date_alert_usage,notification.order_date_alert_settings_audit CASCADE").update();
        owner.sql("UPDATE notification.order_date_alert_settings SET mode='DISABLED',daily_limit=100,monthly_budget_units=1000000,version=0,live_since=NULL,activation_id=NULL,last_provider_failure=NULL").update();
    }
    @AfterEach void clearActor() {com.custoking.ims.platformservice.security.TenantContext.clear();}
    <T>T db(Supplier<T> action) {return tx.execute(status->{app.sql("SELECT set_config('app.bypass_rls','on',true)").query(String.class).single();return action.get();});}
    DateAlertEvent event(UUID id) {return new DateAlertEvent(id,"CK-"+id,1,"TIES",5,"Production Planning",1,"2026-12-15","2026-12-18",99,NOW);}
    DateAlertPolicy policy(DateAlertEvent event) {return new DateAlertPolicy(event.eventId(),event.orderId(),1,"TE-SYNTHETIC","Synthetic School","Synthetic Operator",
            List.of(new Recipient("SCHOOL","SCHOOL",null,"+919876543210",true,1,null)),"ACTIVE");}
    void live(int daily,long budget) {db(()->ledger.changeSettings(Mode.LIVE,daily,budget,0L,99));}
    EventClaim queued(DateAlertEvent event,DateAlertPolicy policy) {
        db(()->ledger.enqueue(event));var claim=db(()->ledger.claim()).orElseThrow();db(()->{ledger.prepare(claim,policy);return null;});return claim;
    }
    @Test void replayReturnsTheSameEventAndDifferentFactsConflict() {
        var event=event(UUID.randomUUID());assertEquals("DISABLED",db(()->ledger.enqueue(event)).status());
        assertEquals(event.eventId(),db(()->ledger.enqueue(event)).eventId());
        var changed=new DateAlertEvent(event.eventId(),event.orderId(),1,"TIES",5,"Production Planning",1,"2026-12-15","2026-12-20",99,NOW);
        var failure=assertThrows(org.springframework.web.server.ResponseStatusException.class,()->db(()->ledger.enqueue(changed)));
        assertEquals(409,failure.getStatusCode().value());
        assertEquals(1,owner.sql("SELECT count(*) FROM notification.order_date_alert_events").query(Integer.class).single());
    }
    @Test void concurrentReservationsCannotExceedTheGlobalDailyLimit() throws Exception {
        live(1,1000000);var a=event(UUID.randomUUID());var b=event(UUID.randomUUID());
        var ca=queued(a,policy(a));var cb=queued(b,policy(b));
        var start=new CountDownLatch(1);
        try(var workers=Executors.newFixedThreadPool(2)) {
            var first=workers.submit(()->{start.await();return db(()->ledger.reserve(ca,"SCHOOL",policy(a),1150,"123","456")).isPresent();});
            var second=workers.submit(()->{start.await();return db(()->ledger.reserve(cb,"SCHOOL",policy(b),1150,"123","456")).isPresent();});
            start.countDown();assertNotEquals(first.get(10,TimeUnit.SECONDS),second.get(10,TimeUnit.SECONDS));
        }
        assertEquals(1,owner.sql("SELECT count(*) FROM notification.order_date_alert_attempts").query(Integer.class).single());
        assertEquals(1150,db(()->ledger.usage()).reservedUnits());
    }
    @Test void anEstimatedFeeAboveTheRemainingBudgetNeverCreatesAnAttempt() {
        live(100,1000);var event=event(UUID.randomUUID());var claim=queued(event,policy(event));
        assertTrue(db(()->ledger.reserve(claim,"SCHOOL",policy(event),1150,"123","456")).isEmpty());
        assertEquals(0,db(()->ledger.usage()).attempts());assertEquals(0,db(()->ledger.usage()).reservedUnits());
    }
    @Test void aSharedPhoneHasOnePaidAttemptAcrossRecipientRoles() {
        live(100,1000000);var event=event(UUID.randomUUID());var original=policy(event);
        var policy=new DateAlertPolicy(event.eventId(),event.orderId(),1,original.orderNumber(),original.schoolName(),original.actorName(),List.of(original.recipients().getFirst(),
                new Recipient("OPERATOR_SUPERADMIN:99","OPERATOR_SUPERADMIN",99L,"+919876543210",true,2,null)),"ACTIVE");
        var claim=queued(event,policy);
        assertTrue(db(()->ledger.reserve(claim,"SCHOOL",policy,1150,"123","456")).isPresent());
        assertTrue(db(()->ledger.reserve(claim,"OPERATOR_SUPERADMIN:99",policy,1150,"123","456")).isEmpty());
        assertEquals(1,db(()->ledger.usage()).attempts());
    }
    @Test void earlyReadReceiptsSurviveTimeoutsReplaysAndLateFailures() {
        live(100,1000000);var event=event(UUID.randomUUID());var claim=queued(event,policy(event));
        var attempt=db(()->ledger.reserve(claim,"SCHOOL",policy(event),1150,"123","456")).orElseThrow();
        assertTrue(db(()->ledger.receipt(attempt.attemptId(),"wamid.synthetic","123","456","919876543210","read",NOW.plusSeconds(1))));
        db(()->{ledger.complete(attempt.attemptId(),new Outcome("UNKNOWN",null,"TIMEOUT"));return null;});
        assertTrue(db(()->ledger.receipt(attempt.attemptId(),"wamid.synthetic","123","456","919876543210","failed",NOW.plusSeconds(2))));
        assertEquals("READ",db(()->ledger.status(event.eventId())).status());assertEquals(1150,db(()->ledger.usage()).reservedUnits());
        assertFalse(db(()->ledger.receipt(attempt.attemptId(),"wamid.other","123","456","919876543210","delivered",NOW)));
        assertFalse(db(()->ledger.receipt(UUID.randomUUID(),"wamid.synthetic","123","456","919876543210","read",NOW)));
    }
    @Test void changingConsentBetweenPreparationAndReservationSuppressesTheOldDestination() {
        live(100,1000000);var event=event(UUID.randomUUID());var claim=queued(event,policy(event));
        var changed=new DateAlertPolicy(event.eventId(),event.orderId(),1,"TE-SYNTHETIC","Synthetic School","Synthetic Operator",
                List.of(new Recipient("SCHOOL","SCHOOL",null,"+919876543219",true,2,null)),"ACTIVE");
        assertTrue(db(()->ledger.reserve(claim,"SCHOOL",changed,1150,"123","456")).isEmpty());
        assertEquals("SUPPRESSED",db(()->ledger.status(event.eventId())).status());assertEquals(0,db(()->ledger.usage()).attempts());
    }
    @Test void dryRunsAndOldDisabledHistoryCannotAcquireLiveMeaning() {
        var old=event(UUID.randomUUID());db(()->ledger.enqueue(old));live(100,1000000);
        assertTrue(db(()->ledger.claim()).isEmpty());assertEquals("DISABLED",db(()->ledger.status(old.eventId())).status());
        db(()->ledger.changeSettings(Mode.DRY_RUN,100,1000000,1L,99));
        var dry=event(UUID.randomUUID());var claim=queued(dry,policy(dry));
        assertEquals("DRY_RUN",db(()->ledger.status(dry.eventId())).status());
        assertTrue(db(()->ledger.reserve(claim,"SCHOOL",policy(dry),1150,"123","456")).isEmpty());
        assertEquals(0,db(()->ledger.usage()).attempts());
    }
    @Test void unscopedRuntimeReadsCannotEnumerateOperationalData() {
        db(()->ledger.enqueue(event(UUID.randomUUID())));
        assertEquals(0,app.sql("SELECT count(*) FROM notification.order_date_alert_events").query(Integer.class).single());
        assertEquals(0,app.sql("SELECT count(*) FROM notification.order_date_alert_settings").query(Integer.class).single());
    }

    @Test void anAbandonedSubmittingAttemptBecomesUnknownWithoutASecondReservation() {
        live(100,1000000);var event=event(UUID.randomUUID());var claim=queued(event,policy(event));
        db(()->ledger.reserve(claim,"SCHOOL",policy(event),1150,"123","456")).orElseThrow();
        owner.sql("UPDATE notification.order_date_alert_events SET claim_until=:past WHERE event_id=:id")
                .param("past",NOW.minusSeconds(1).atOffset(ZoneOffset.UTC)).param("id",event.eventId()).update();
        assertTrue(db(()->ledger.claim()).isEmpty());assertEquals("UNKNOWN",db(()->ledger.status(event.eventId())).status());
        assertEquals(1,db(()->ledger.usage()).attempts());assertEquals(1150,db(()->ledger.usage()).reservedUnits());
    }

    @Test void queuedEventsExpireWithoutConsumingTheBudget() {
        live(100,1000000);var event=event(UUID.randomUUID());db(()->ledger.enqueue(event));
        owner.sql("UPDATE notification.order_date_alert_events SET occurred_at=:past WHERE event_id=:id")
                .param("past",NOW.minusSeconds(90000).atOffset(ZoneOffset.UTC)).param("id",event.eventId()).update();
        assertTrue(db(()->ledger.claim()).isEmpty());assertEquals("EXPIRED",db(()->ledger.status(event.eventId())).status());
        assertEquals(0,db(()->ledger.usage()).attempts());
    }

    @Test void concurrentReservationsCannotExceedTheMonthlyEstimate() throws Exception {
        live(100,1150);var a=event(UUID.randomUUID());var b=event(UUID.randomUUID());var ca=queued(a,policy(a));var cb=queued(b,policy(b));
        var start=new CountDownLatch(1);
        try(var workers=Executors.newFixedThreadPool(2)) {
            var first=workers.submit(()->{start.await();return db(()->ledger.reserve(ca,"SCHOOL",policy(a),1150,"123","456")).isPresent();});
            var second=workers.submit(()->{start.await();return db(()->ledger.reserve(cb,"SCHOOL",policy(b),1150,"123","456")).isPresent();});
            start.countDown();assertNotEquals(first.get(10,TimeUnit.SECONDS),second.get(10,TimeUnit.SECONDS));
        }
        assertEquals(1150,db(()->ledger.usage()).reservedUnits());assertEquals(1,db(()->ledger.usage()).attempts());
    }

    @Test void laterChangesOfOneOrderWaitForTheFirstPendingSubmission() {
        live(100,1000000);var first=event(UUID.randomUUID());
        var second=new DateAlertEvent(UUID.randomUUID(),first.orderId(),1,"TIES",5,"Production Planning",2,"2026-12-18","2026-12-19",99,NOW.plusMillis(1));
        db(()->ledger.enqueue(first));db(()->ledger.enqueue(second));
        var claimed=db(()->ledger.claim()).orElseThrow();assertEquals(first.eventId(),claimed.event().eventId());
        assertTrue(db(()->ledger.claim()).isEmpty(),"A second worker must not overtake the first date event");
    }

    @Test void explicitRateRejectionsRefundTheEstimateOnceAndStopAfterFiveAttempts() {
        live(100,1000000);var event=event(UUID.randomUUID());var claim=queued(event,policy(event));
        for(int number=1;number<=5;number++) {
            var attempt=db(()->ledger.reserve(claim,"SCHOOL",policy(event),1150,"123","456")).orElseThrow();assertEquals(number,attempt.number());
            db(()->{ledger.complete(attempt.attemptId(),new Outcome("RATE_LIMIT",null,"RATE_LIMIT"));return null;});
            db(()->{ledger.complete(attempt.attemptId(),new Outcome("RATE_LIMIT",null,"RATE_LIMIT"));return null;});
            assertEquals(0,db(()->ledger.usage()).reservedUnits());
            owner.sql("UPDATE notification.order_date_alert_events SET next_attempt_at=:now WHERE event_id=:id").param("now",NOW.atOffset(ZoneOffset.UTC)).param("id",event.eventId()).update();
        }
        assertEquals("BLOCKED",db(()->ledger.status(event.eventId())).status());assertEquals(5,db(()->ledger.usage()).attempts());
        assertTrue(db(()->ledger.reserve(claim,"SCHOOL",policy(event),1150,"123","456")).isEmpty());
    }

    @Test void aRolledBackReservationDoesNotConsumeACounterOrLeaveAnAttempt() {
        live(100,1000000);var event=event(UUID.randomUUID());var claim=queued(event,policy(event));
        assertThrows(IllegalStateException.class,()->db(()->{
            assertTrue(ledger.reserve(claim,"SCHOOL",policy(event),1150,"123","456").isPresent());throw new IllegalStateException("synthetic rollback");
        }));
        assertEquals(0,db(()->ledger.usage()).attempts());assertEquals(0,db(()->ledger.usage()).reservedUnits());
        assertTrue(db(()->ledger.reserve(claim,"SCHOOL",policy(event),1150,"123","456")).isPresent());
    }

    @Test void receiptServiceAppliesAndClearsItsOwnRuntimeScope() {
        live(100,1000000);var event=event(UUID.randomUUID());var claim=queued(event,policy(event));
        var attempt=db(()->ledger.reserve(claim,"SCHOOL",policy(event),1150,"123","456")).orElseThrow();
        var receiver=new com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsappReceiptService(ledger,app,manager);
        receiver.record(List.of(new com.custoking.ims.platformservice.infrastructure.whatsapp.MetaWhatsappReports.Receipt(
                attempt.attemptId(),"wamid.synthetic","123","456","919876543210","read",NOW.plusSeconds(1),null)));
        assertEquals("READ",db(()->ledger.status(event.eventId())).status());
        assertEquals(0,app.sql("SELECT count(*) FROM notification.order_date_alert_attempts").query(Integer.class).single());
    }

    private final class WorkerFixture {
        final com.custoking.ims.platformservice.infrastructure.whatsapp.OperationsDateAlertPolicyClient policy=org.mockito.Mockito.mock(com.custoking.ims.platformservice.infrastructure.whatsapp.OperationsDateAlertPolicyClient.class);
        final com.custoking.ims.platformservice.infrastructure.whatsapp.MetaWhatsappClient provider=org.mockito.Mockito.mock(com.custoking.ims.platformservice.infrastructure.whatsapp.MetaWhatsappClient.class);
        final java.util.concurrent.atomic.AtomicInteger sent=new java.util.concurrent.atomic.AtomicInteger();
        final com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsappWorker worker;
        final com.custoking.ims.platformservice.infrastructure.whatsapp.MetaWhatsappConfiguration configuration;
        WorkerFixture(boolean ready) {
            var env=new org.springframework.mock.env.MockEnvironment();
            if(ready) env.withProperty("notification.meta.live-admission","true").withProperty("notification.meta.business-account-id","123")
                    .withProperty("notification.meta.phone-number-id","456").withProperty("notification.meta.template-approved","true")
                    .withProperty("notification.meta.access-token","synthetic-system-token-for-local-fixture-only")
                    .withProperty("notification.meta.app-secret","abcdef0123456789abcdef0123456789")
                    .withProperty("notification.meta.verify-token","synthetic-verify-token-for-local-fixture-only");
            org.mockito.Mockito.when(policy.resolve(org.mockito.ArgumentMatchers.any())).thenAnswer(call->OperationalWhatsappRepositoryIntegrationTest.this.policy(call.getArgument(0)));
            org.mockito.Mockito.when(provider.submit(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any())).thenAnswer(call->{
                assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive(),"Provider HTTP must be outside SQL transactions");
                Attempt attempt=call.getArgument(0);assertEquals("SUBMITTING",owner.sql("SELECT state FROM notification.order_date_alert_attempts WHERE attempt_id=:id").param("id",attempt.attemptId()).query(String.class).single());
                sent.incrementAndGet();return new Outcome("ACCEPTED","wamid."+attempt.attemptId(),"PROVIDER_ACCEPTED");
            });
            configuration=new com.custoking.ims.platformservice.infrastructure.whatsapp.MetaWhatsappConfiguration(env);
            worker=new com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsappWorker(ledger,app,manager,policy,provider,configuration);
        }
    }
    @Test void workerDisabledHistoryUsesNoPeerOrProvider() {
        var event=event(UUID.randomUUID());db(()->ledger.enqueue(event));var fixture=new WorkerFixture(false);
        assertEquals(0,fixture.worker.drainBatch());org.mockito.Mockito.verifyNoInteractions(fixture.policy,fixture.provider);
    }
    @Test void workerDryRunPreparesPolicyWithoutAPaidReservation() {
        db(()->ledger.changeSettings(Mode.DRY_RUN,100,1000000,0L,99));var event=event(UUID.randomUUID());db(()->ledger.enqueue(event));
        var fixture=new WorkerFixture(false);assertEquals(0,fixture.worker.drainBatch());
        assertEquals("DRY_RUN",db(()->ledger.status(event.eventId())).status());assertEquals(0,db(()->ledger.usage()).attempts());org.mockito.Mockito.verifyNoInteractions(fixture.provider);
    }
    @Test void workerCommitsBeforeHttpAndRechecksPolicyBeforeASubmission() {
        live(100,1000000);var event=event(UUID.randomUUID());db(()->ledger.enqueue(event));var fixture=new WorkerFixture(true);
        assertEquals(1,fixture.worker.drainBatch());assertEquals(1,fixture.sent.get());
        org.mockito.Mockito.verify(fixture.policy,org.mockito.Mockito.times(2)).resolve(event);
        assertEquals("ACCEPTED",db(()->ledger.status(event.eventId())).status());assertEquals(1150,db(()->ledger.usage()).reservedUnits());
    }
    @Test void workerMissingConfigurationBlocksWithoutAnySubmission() {
        live(100,1000000);var event=event(UUID.randomUUID());db(()->ledger.enqueue(event));var fixture=new WorkerFixture(false);
        assertEquals(0,fixture.worker.drainBatch());assertEquals("BLOCKED",db(()->ledger.status(event.eventId())).status());org.mockito.Mockito.verifyNoInteractions(fixture.provider);
        assertEquals(0,db(()->ledger.usage()).attempts());
    }
    @Test void workerRecheckSuppressesAChangedDestination() {
        live(100,1000000);var event=event(UUID.randomUUID());db(()->ledger.enqueue(event));var fixture=new WorkerFixture(true);
        var changed=new DateAlertPolicy(event.eventId(),event.orderId(),1,"TE-SYNTHETIC","Synthetic School","Synthetic Operator",
                List.of(new Recipient("SCHOOL","SCHOOL",null,"+919876543219",true,2,null)),"ACTIVE");
        org.mockito.Mockito.when(fixture.policy.resolve(event)).thenReturn(policy(event),changed);
        assertEquals(0,fixture.worker.drainBatch());assertEquals("SUPPRESSED",db(()->ledger.status(event.eventId())).status());org.mockito.Mockito.verifyNoInteractions(fixture.provider);
    }
    @Test void workerPeerFailuresRemainQueuedForABoundedLaterRetry() {
        live(100,1000000);var event=event(UUID.randomUUID());db(()->ledger.enqueue(event));var fixture=new WorkerFixture(true);
        org.mockito.Mockito.when(fixture.policy.resolve(event)).thenThrow(new IllegalStateException("synthetic unavailable"));
        assertEquals(0,fixture.worker.drainBatch());assertEquals("QUEUED",db(()->ledger.status(event.eventId())).status());
        org.mockito.Mockito.verify(fixture.policy,org.mockito.Mockito.times(1)).resolve(event);org.mockito.Mockito.verifyNoInteractions(fixture.provider);
        owner.sql("UPDATE notification.order_date_alert_events SET next_attempt_at=:now WHERE event_id=:id").param("now",NOW.atOffset(ZoneOffset.UTC)).param("id",event.eventId()).update();
        org.mockito.Mockito.doReturn(policy(event)).when(fixture.policy).resolve(event);assertEquals(1,fixture.worker.drainBatch());
    }
    @Test void anUncertainProviderResultCannotCauseASecondWorkerSubmission() {
        live(100,1000000);var event=event(UUID.randomUUID());db(()->ledger.enqueue(event));var fixture=new WorkerFixture(true);
        org.mockito.Mockito.doReturn(new Outcome("UNKNOWN",null,"TIMEOUT")).when(fixture.provider).submit(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        assertEquals(1,fixture.worker.drainBatch());assertEquals(0,fixture.worker.drainBatch());
        assertEquals("UNKNOWN",db(()->ledger.status(event.eventId())).status());assertEquals(1,db(()->ledger.usage()).attempts());
        org.mockito.Mockito.verify(fixture.provider,org.mockito.Mockito.times(1)).submit(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
    }
    @Test void workerBatchIsTenTotalAttemptsAcrossEvents() {
        live(100,1000000);for(int i=0;i<12;i++) db(()->ledger.enqueue(event(UUID.randomUUID())));var fixture=new WorkerFixture(true);
        assertEquals(10,fixture.worker.drainBatch());assertEquals(10,fixture.sent.get());assertEquals(2,fixture.worker.drainBatch());assertEquals(12,fixture.sent.get());
    }
    @Test void workerBatchIsAlsoTenForOneLargeRecipientSet() {
        live(100,1000000);var event=event(UUID.randomUUID());db(()->ledger.enqueue(event));var fixture=new WorkerFixture(true);
        List<Recipient> recipients=new ArrayList<>();for(int i=0;i<12;i++) recipients.add(new Recipient("OPERATOR_SUPERADMIN:"+(100+i),"OPERATOR_SUPERADMIN",100L+i,
                "+9198765"+String.format(Locale.ROOT,"%05d",i),true,1,null));
        org.mockito.Mockito.when(fixture.policy.resolve(event)).thenReturn(new DateAlertPolicy(event.eventId(),event.orderId(),1,"TE-SYNTHETIC","Synthetic School","Synthetic Operator",recipients,"ACTIVE"));
        assertEquals(10,fixture.worker.drainBatch());assertEquals(10,fixture.sent.get());assertEquals(2,fixture.worker.drainBatch());assertEquals(12,fixture.sent.get());
    }
    @Test void knownLateAcceptanceCanResolveCrashRecoveryUncertaintyWithoutResubmitting() {
        live(100,1000000);var event=event(UUID.randomUUID());var claim=queued(event,policy(event));
        var attempt=db(()->ledger.reserve(claim,"SCHOOL",policy(event),1150,"123","456")).orElseThrow();
        owner.sql("UPDATE notification.order_date_alert_events SET claim_until=:past WHERE event_id=:id").param("past",NOW.minusSeconds(1).atOffset(ZoneOffset.UTC)).param("id",event.eventId()).update();
        db(()->ledger.claim());assertEquals("UNKNOWN",db(()->ledger.status(event.eventId())).status());
        db(()->{ledger.complete(attempt.attemptId(),new Outcome("ACCEPTED","wamid.synthetic","PROVIDER_ACCEPTED"));return null;});
        assertEquals("ACCEPTED",db(()->ledger.status(event.eventId())).status());assertEquals(1,db(()->ledger.usage()).attempts());
    }
    @Test void releasingWorkCannotRemoveTheRecoveryLeaseOfAnUnfinishedSubmission() {
        live(100,1000000);var event=event(UUID.randomUUID());var claim=queued(event,policy(event));
        db(()->ledger.reserve(claim,"SCHOOL",policy(event),1150,"123","456")).orElseThrow();db(()->{ledger.release(claim);return null;});
        assertTrue(owner.sql("SELECT claim_until IS NOT NULL FROM notification.order_date_alert_events WHERE event_id=:id").param("id",event.eventId()).query(Boolean.class).single());
        owner.sql("UPDATE notification.order_date_alert_events SET claim_until=:past WHERE event_id=:id").param("past",NOW.minusSeconds(1).atOffset(ZoneOffset.UTC)).param("id",event.eventId()).update();
        db(()->ledger.claim());assertEquals("UNKNOWN",db(()->ledger.status(event.eventId())).status());
    }
    @Test void cancelledOrdersStaySuppressedEvenWhenProviderSetupIsMissing() {
        live(100,1000000);var event=event(UUID.randomUUID());db(()->ledger.enqueue(event));var fixture=new WorkerFixture(false);
        org.mockito.Mockito.doReturn(new DateAlertPolicy(event.eventId(),event.orderId(),1,null,null,null,List.of(),"SUPPRESSED")).when(fixture.policy).resolve(event);
        assertEquals(0,fixture.worker.drainBatch());assertEquals("SUPPRESSED",db(()->ledger.status(event.eventId())).status());org.mockito.Mockito.verifyNoInteractions(fixture.provider);
    }
    @Test void repeatedPolicySuppressionAlsoConsumesTheTenItemWorkBudget() {
        live(100,1000000);var event=event(UUID.randomUUID());db(()->ledger.enqueue(event));var fixture=new WorkerFixture(true);
        List<Recipient> before=new ArrayList<>(),after=new ArrayList<>();
        for(int i=0;i<12;i++) {
            before.add(new Recipient("OPERATOR_SUPERADMIN:"+(100+i),"OPERATOR_SUPERADMIN",100L+i,"+9198765"+String.format(Locale.ROOT,"%05d",i),true,1,null));
            after.add(new Recipient("OPERATOR_SUPERADMIN:"+(100+i),"OPERATOR_SUPERADMIN",100L+i,null,false,2,"NO_LONGER_ELIGIBLE"));
        }
        var first=new DateAlertPolicy(event.eventId(),event.orderId(),1,"TE-SYNTHETIC","Synthetic School","Synthetic Operator",before,"ACTIVE");
        var changed=new DateAlertPolicy(event.eventId(),event.orderId(),1,"TE-SYNTHETIC","Synthetic School","Synthetic Operator",after,"ACTIVE");
        org.mockito.Mockito.doReturn(first,changed).when(fixture.policy).resolve(event);
        assertEquals(0,fixture.worker.drainBatch());
        org.mockito.Mockito.verify(fixture.policy,org.mockito.Mockito.atMost(11)).resolve(event);org.mockito.Mockito.verifyNoInteractions(fixture.provider);
    }
    @Test void incompleteProviderSetupDoesNotEraseAMissingContactReason() {
        live(100,1000000);var event=event(UUID.randomUUID());db(()->ledger.enqueue(event));var fixture=new WorkerFixture(false);
        org.mockito.Mockito.doReturn(new DateAlertPolicy(event.eventId(),event.orderId(),1,"TE-SYNTHETIC","Synthetic School","Synthetic Operator",
                List.of(new Recipient("SCHOOL","SCHOOL",null,null,false,0,"MISSING_PHONE")),"ACTIVE")).when(fixture.policy).resolve(event);
        assertEquals(0,fixture.worker.drainBatch());assertEquals("MISSING_PHONE",db(()->ledger.status(event.eventId())).recipients().getFirst().reason());
    }

    private void osa() {com.custoking.ims.platformservice.security.TenantContext.set(new com.custoking.ims.platformservice.security.TenantContext(99L,"staff@example.test","OPERATOR_SUPERADMIN",null,null,Set.of("notification:read","notification:send")));}
    private com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsappAdministration administration() {
        return new com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsappAdministration(ledger,app,manager,new WorkerFixture(false).configuration);
    }
    @Test void administrationExposesDefaultsAndVersionedDryRunWithoutSecrets() {
        osa();var admin=administration();var view=admin.settings();
        assertEquals(100,view.dailyAttemptLimit());assertEquals(0,new java.math.BigDecimal("100").compareTo(view.monthlyBudgetInr()));assertFalse(view.readiness().isEmpty());
        var change=new com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsappAdministration.SettingsChange(Mode.DRY_RUN,10,new java.math.BigDecimal("25"),0L);
        var saved=admin.update(change);assertEquals(Mode.DRY_RUN,saved.mode());assertEquals(1,saved.version());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->admin.update(change));
        assertFalse(new ObjectMapper().writeValueAsString(saved).contains("synthetic-system-token"));
    }
    @Test void administrationCannotEnableLiveWithoutProviderAndDeploymentReadiness() {
        osa();var admin=administration();
        var failure=assertThrows(org.springframework.web.server.ResponseStatusException.class,()->admin.update(
                new com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsappAdministration.SettingsChange(Mode.LIVE,100,new java.math.BigDecimal("100"),0L)));
        assertEquals(409,failure.getStatusCode().value());assertEquals(Mode.DISABLED,admin.settings().mode());
    }
    @Test void administrationRequiresOperatorSuperadminAndItsCurrentGrant() {
        var admin=administration();
        for(String role:List.of("SUPERADMIN","OPERATIONS","ADMIN")) {
            com.custoking.ims.platformservice.security.TenantContext.set(new com.custoking.ims.platformservice.security.TenantContext(50L,"other@example.test",role,null,null,Set.of("notification:read","notification:send")));
            assertThrows(org.springframework.web.server.ResponseStatusException.class,admin::settings);
        }
        com.custoking.ims.platformservice.security.TenantContext.set(new com.custoking.ims.platformservice.security.TenantContext(99L,"staff@example.test","OPERATOR_SUPERADMIN",null,null));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,admin::settings);
    }
    private com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsappCommands commands(WorkerFixture fixture) {
        return new com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsappCommands(ledger,app,manager,fixture.policy,fixture.configuration);
    }
    @Test void commandStatusBatchCannotCrossOrdersOrExposeFullPhones() {
        live(100,1000000);var event=event(UUID.randomUUID());queued(event,policy(event));var fixture=new WorkerFixture(true);var commands=commands(fixture);
        var status=commands.statuses(event.orderId(),List.of(event.eventId()));assertEquals(1,status.size());
        assertTrue(status.getFirst().recipients().getFirst().maskedPhone().endsWith("3210"));assertFalse(new ObjectMapper().writeValueAsString(status).contains("919876543210"));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->commands.statuses("OTHER",List.of(event.eventId())));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->commands.statuses(event.orderId(),Collections.nCopies(21,event.eventId())));
    }
    @Test void retryCorrectsOnlyExistingUnsubmittedLogicalRecipients() {
        live(100,1000000);var event=event(UUID.randomUUID());
        var missing=new DateAlertPolicy(event.eventId(),event.orderId(),1,"TE-SYNTHETIC","Synthetic School","Synthetic Operator",List.of(new Recipient("SCHOOL","SCHOOL",null,null,false,0,"MISSING_PHONE")),"ACTIVE");
        var claim=queued(event,missing);db(()->{ledger.release(claim);return null;});var fixture=new WorkerFixture(true);var commands=commands(fixture);
        var extra=new DateAlertPolicy(event.eventId(),event.orderId(),1,"TE-SYNTHETIC","Synthetic School","Synthetic Operator",List.of(policy(event).recipients().getFirst(),
                new Recipient("OPERATOR_SUPERADMIN:100","OPERATOR_SUPERADMIN",100L,"+919876543219",true,1,null)),"ACTIVE");
        org.mockito.Mockito.doReturn(extra).when(fixture.policy).resolve(event);
        var retried=commands.retry(event.eventId(),event.orderId());assertEquals(1,retried.queued());assertEquals(1,retried.status().recipients().size());assertEquals(0,db(()->ledger.usage()).attempts());
        assertEquals(1,fixture.worker.drainBatch());assertThrows(org.springframework.web.server.ResponseStatusException.class,()->commands.retry(event.eventId(),event.orderId()));
    }
    @Test void uncertainSubmissionsAndDisabledHistoryCannotBeRetriedIntoAnotherSend() {
        live(100,1000000);var event=event(UUID.randomUUID());var claim=queued(event,policy(event));
        var attempt=db(()->ledger.reserve(claim,"SCHOOL",policy(event),1150,"123","456")).orElseThrow();db(()->{ledger.complete(attempt.attemptId(),new Outcome("UNKNOWN",null,"TIMEOUT"));ledger.release(claim);return null;});
        var fixture=new WorkerFixture(true);assertThrows(org.springframework.web.server.ResponseStatusException.class,()->commands(fixture).retry(event.eventId(),event.orderId()));
        assertEquals(1,db(()->ledger.usage()).attempts());
        db(()->ledger.changeSettings(Mode.DISABLED,100,1000000,1L,99));var old=event(UUID.randomUUID());db(()->ledger.enqueue(old));
        db(()->ledger.changeSettings(Mode.LIVE,100,1000000,2L,99));assertThrows(org.springframework.web.server.ResponseStatusException.class,()->commands(fixture).retry(old.eventId(),old.orderId()));
        org.mockito.Mockito.verifyNoInteractions(fixture.provider);
    }
    @Test void correctingAMissingContactCannotResendToAnAlreadySubmittedPhone() {
        live(100,1000000);var event=event(UUID.randomUUID());var first=policy(event);
        var missing=new DateAlertPolicy(event.eventId(),event.orderId(),1,first.orderNumber(),first.schoolName(),first.actorName(),List.of(first.recipients().getFirst(),
                new Recipient("OPERATOR_SUPERADMIN:99","OPERATOR_SUPERADMIN",99L,null,false,0,"MISSING_PHONE")),"ACTIVE");
        var claim=queued(event,missing);var attempt=db(()->ledger.reserve(claim,"SCHOOL",missing,1150,"123","456")).orElseThrow();
        db(()->{ledger.complete(attempt.attemptId(),new Outcome("ACCEPTED","wamid.synthetic","PROVIDER_ACCEPTED"));ledger.release(claim);return null;});
        var fixture=new WorkerFixture(true);var now=new DateAlertPolicy(event.eventId(),event.orderId(),1,first.orderNumber(),first.schoolName(),first.actorName(),List.of(first.recipients().getFirst(),
                new Recipient("OPERATOR_SUPERADMIN:99","OPERATOR_SUPERADMIN",99L,"+919876543210",true,1,null)),"ACTIVE");
        org.mockito.Mockito.doReturn(now).when(fixture.policy).resolve(event);var result=commands(fixture).retry(event.eventId(),event.orderId());
        assertEquals(0,result.queued());assertEquals(1,db(()->ledger.usage()).attempts());org.mockito.Mockito.verifyNoInteractions(fixture.provider);
    }
    @Test void aNewLiveActivationCannotAdoptAnEarlierLiveEventEvenWhenTheClockIsUnchanged() {
        live(100,1000000);var event=event(UUID.randomUUID());
        var missing=new DateAlertPolicy(event.eventId(),event.orderId(),1,"TE-SYNTHETIC","Synthetic School","Synthetic Operator",List.of(new Recipient("SCHOOL","SCHOOL",null,null,false,0,"MISSING_PHONE")),"ACTIVE");
        var claim=queued(event,missing);db(()->{ledger.release(claim);return null;});
        db(()->ledger.changeSettings(Mode.DISABLED,100,1000000,1L,99));db(()->ledger.changeSettings(Mode.LIVE,100,1000000,2L,99));
        var fixture=new WorkerFixture(true);
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->commands(fixture).retry(event.eventId(),event.orderId()));
        assertEquals(0,db(()->ledger.usage()).attempts());
    }
    @Test void blockedDryRunStatusRetainsItsRecordedModeForTheBrowser() {
        db(()->ledger.changeSettings(Mode.DRY_RUN,100,1000000,0L,99));var event=event(UUID.randomUUID());
        var missing=new DateAlertPolicy(event.eventId(),event.orderId(),1,"TE-SYNTHETIC","Synthetic School","Synthetic Operator",List.of(new Recipient("SCHOOL","SCHOOL",null,null,false,0,"MISSING_PHONE")),"ACTIVE");
        queued(event,missing);var status=db(()->ledger.status(event.eventId()));assertEquals("BLOCKED",status.status());assertEquals(Mode.DRY_RUN,status.recordedMode());
    }
    @Test void aKnownProviderConfigurationFailurePausesAllFurtherAutomaticSubmissions() {
        live(100,1000000);db(()->ledger.enqueue(event(UUID.randomUUID())));db(()->ledger.enqueue(event(UUID.randomUUID())));var fixture=new WorkerFixture(true);
        org.mockito.Mockito.doReturn(new Outcome("REJECTED",null,"PROVIDER_CONFIGURATION_REJECTED")).when(fixture.provider)
                .submit(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        assertEquals(1,fixture.worker.drainBatch());assertEquals(Mode.DISABLED,db(()->ledger.settings()).mode());
        assertEquals(1,db(()->ledger.usage()).attempts());assertEquals(0,db(()->ledger.usage()).reservedUnits());
        assertEquals(0,fixture.worker.drainBatch());org.mockito.Mockito.verify(fixture.provider,org.mockito.Mockito.times(1))
                .submit(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        assertEquals(1,owner.sql("SELECT count(*) FROM notification.order_date_alert_settings_audit WHERE change_source='SYSTEM' AND reason='PROVIDER_CONFIGURATION_REJECTED' AND actor_id=0")
                .query(Integer.class).single());
    }
    private byte[] configFailureReport(Attempt attempt) {
        var status=Map.of("id","wamid.synthetic","status","failed","timestamp",Long.toString(NOW.plusSeconds(1).getEpochSecond()),
                "recipient_id","919876543210","biz_opaque_callback_data",attempt.attemptId().toString(),"errors",List.of(Map.of("code",132016)));
        var value=Map.of("metadata",Map.of("phone_number_id","456"),"statuses",List.of(status));
        var entry=Map.of("id","123","changes",List.of(Map.of("field","messages","value",value)));
        return new ObjectMapper().writeValueAsBytes(Map.of("object","whatsapp_business_account","entry",List.of(entry)));
    }
    @Test void aBoundAsynchronousTemplateFailureAlsoPausesSending() {
        live(100,1000000);var event=event(UUID.randomUUID());var claim=queued(event,policy(event));var attempt=db(()->ledger.reserve(claim,"SCHOOL",policy(event),1150,"123","456")).orElseThrow();
        var receiver=new com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsappReceiptService(ledger,app,manager);
        receiver.record(com.custoking.ims.platformservice.infrastructure.whatsapp.MetaWhatsappReports.parse(configFailureReport(attempt)));
        assertEquals(Mode.DISABLED,db(()->ledger.settings()).mode());assertEquals("DELIVERY_FAILED",db(()->ledger.status(event.eventId())).status());
    }
    @Test void aContradictoryLateFailedReportCannotPauseAnAlreadyReadSubmission() {
        live(100,1000000);var event=event(UUID.randomUUID());var claim=queued(event,policy(event));var attempt=db(()->ledger.reserve(claim,"SCHOOL",policy(event),1150,"123","456")).orElseThrow();
        db(()->ledger.receipt(attempt.attemptId(),"wamid.synthetic","123","456","919876543210","read",NOW));
        var receiver=new com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsappReceiptService(ledger,app,manager);
        receiver.record(com.custoking.ims.platformservice.infrastructure.whatsapp.MetaWhatsappReports.parse(configFailureReport(attempt)));
        assertEquals(Mode.LIVE,db(()->ledger.settings()).mode());assertEquals("READ",db(()->ledger.status(event.eventId())).status());
    }
    @Test void anUnboundConfigurationReportCannotPauseSending() {
        live(100,1000000);var event=event(UUID.randomUUID());var claim=queued(event,policy(event));
        var attempt=db(()->ledger.reserve(claim,"SCHOOL",policy(event),1150,"123","789")).orElseThrow();
        var receiver=new com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsappReceiptService(ledger,app,manager);
        receiver.record(com.custoking.ims.platformservice.infrastructure.whatsapp.MetaWhatsappReports.parse(configFailureReport(attempt)));
        assertEquals(Mode.LIVE,db(()->ledger.settings()).mode());
    }
    @Test void anOldInFlightRejectionCannotDisableANewerLiveActivation() {
        live(100,1000000);var event=event(UUID.randomUUID());db(()->ledger.enqueue(event));var fixture=new WorkerFixture(true);
        org.mockito.Mockito.doAnswer(call->{
            db(()->ledger.changeSettings(Mode.DISABLED,100,1000000,1L,99));db(()->ledger.changeSettings(Mode.LIVE,100,1000000,2L,99));
            return new Outcome("REJECTED",null,"PROVIDER_CONFIGURATION_REJECTED");
        }).when(fixture.provider).submit(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        assertEquals(1,fixture.worker.drainBatch());assertEquals(Mode.LIVE,db(()->ledger.settings()).mode());
    }
    @Test void aMixedReceiptBatchLocksSettingsBeforeAnyEventToAvoidReservationDeadlocks() throws Exception {
        live(100,1000000);var a=event(UUID.randomUUID());var b=event(UUID.randomUUID());var ca=queued(a,policy(a));var cb=queued(b,policy(b));
        var aa=db(()->ledger.reserve(ca,"SCHOOL",policy(a),1150,"123","456")).orElseThrow();
        var ab=db(()->ledger.reserve(cb,"SCHOOL",policy(b),1150,"123","456")).orElseThrow();
        var observed=org.mockito.Mockito.spy(ledger);
        try(var workers=Executors.newSingleThreadExecutor()) {
            org.mockito.Mockito.doAnswer(call->{
                if(aa.attemptId().equals(call.getArgument(0))) {
                    boolean acquired=workers.submit(()->{
                        try {return db(()->{app.sql("SELECT singleton FROM notification.order_date_alert_settings FOR UPDATE NOWAIT").query(Integer.class).single();return true;});}
                        catch(org.springframework.dao.DataAccessException failure) {
                            for(Throwable cause=failure;cause!=null;cause=cause.getCause()) if(cause instanceof java.sql.SQLException sql && "55P03".equals(sql.getSQLState())) return false;
                            throw failure;
                        }
                    }).get(3,TimeUnit.SECONDS);
                    assertFalse(acquired,"The mixed batch must hold settings before its first event lock");
                }
                return call.callRealMethod();
            }).when(observed).receiptAndPause(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString(),
                    org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyBoolean());
            var receiver=new com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsappReceiptService(observed,app,manager);
            receiver.record(List.of(new com.custoking.ims.platformservice.infrastructure.whatsapp.MetaWhatsappReports.Receipt(aa.attemptId(),"wamid.a","123","456","919876543210","read",NOW,null),
                    new com.custoking.ims.platformservice.infrastructure.whatsapp.MetaWhatsappReports.Receipt(ab.attemptId(),"wamid.b","123","456","919876543210","failed",NOW,132016)));
        }
    }
}
