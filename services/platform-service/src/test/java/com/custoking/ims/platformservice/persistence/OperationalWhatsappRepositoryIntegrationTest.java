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
        owner.sql("TRUNCATE notification.order_date_alert_attempts,notification.order_date_alert_recipients,notification.order_date_alert_events,notification.order_date_alert_usage CASCADE").update();
        owner.sql("UPDATE notification.order_date_alert_settings SET mode='DISABLED',daily_limit=100,monthly_budget_units=1000000,version=0,live_since=NULL").update();
    }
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
                attempt.attemptId(),"wamid.synthetic","123","456","919876543210","read",NOW.plusSeconds(1))));
        assertEquals("READ",db(()->ledger.status(event.eventId())).status());
        assertEquals(0,app.sql("SELECT count(*) FROM notification.order_date_alert_attempts").query(Integer.class).single());
    }
}
