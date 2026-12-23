package com.custoking.ims.platformservice.application.telegram;

import com.custoking.ims.platformservice.application.telegram.Telegram.*;
import com.custoking.ims.platformservice.infrastructure.telegram.*;
import com.custoking.ims.platformservice.persistence.TelegramRepository;
import org.junit.jupiter.api.*;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TelegramDispatchTest {
    TelegramStore store;TelegramRepository ledger;TelegramIdentityClient identity;TelegramBotClient bot;TelegramConfiguration config;
    Settings poll=new Settings("DISABLED",1,123456L,"CustokingOpsBot","a".repeat(64),null,null,100,0,UUID.randomUUID(),Instant.now().plusSeconds(180),null);
    @BeforeEach void setup(){
        store=mock(TelegramStore.class);ledger=mock(TelegramRepository.class);identity=mock(TelegramIdentityClient.class);bot=mock(TelegramBotClient.class);config=mock(TelegramConfiguration.class);
        when(store.db(any())).thenAnswer(i->((Supplier<?>)i.getArgument(0)).get());when(store.outside(any())).thenAnswer(i->((Supplier<?>)i.getArgument(0)).get());
        when(config.configured()).thenReturn(true);when(config.fingerprint()).thenReturn("a".repeat(64));when(ledger.settings()).thenReturn(poll);when(ledger.beginPoll(123456,"a".repeat(64))).thenReturn(Optional.of(poll));
        when(bot.hasNoWebhook()).thenReturn(true);when(identity.allowed(anyLong(),anyString(),anyString())).thenReturn(true);
    }
    @Test void absentCredentialsAndExistingWebhookNeverPoll(){
        var worker=new TelegramPoller(store,ledger,config,bot,identity);when(config.configured()).thenReturn(false);assertEquals(0,worker.sync());verifyNoInteractions(bot);
        when(config.configured()).thenReturn(true);when(bot.hasNoWebhook()).thenReturn(false);assertEquals(0,worker.sync());verify(bot,never()).updates(anyLong());verify(ledger).endPoll(poll,"EXISTING_WEBHOOK");
    }
    @Test void groupLinkRequiresChatAdministratorAndCurrentPortalIssuer() throws Exception {
        var spec=new LinkSpec("GROUP","GROUP",null,null,"Factory",null,9L);var link=new Link(UUID.randomUUID(),123456,spec,99,"OPERATOR_SUPERADMIN",Instant.now().plusSeconds(1800));
        when(ledger.link(anyString(),eq(123456L))).thenReturn(Optional.of(link));
        var update=JsonMapper.builder().build().readTree("{\"update_id\":10,\"message\":{\"from\":{\"id\":81,\"is_bot\":false},\"chat\":{\"id\":-1001,\"type\":\"supergroup\",\"title\":\"Factory\"},\"text\":\"/start "+"a".repeat(32)+"\"}}");
        when(bot.updates(0)).thenReturn(List.of(update));when(bot.isGroupAdmin("-1001",81)).thenReturn(false);
        assertEquals(1,new TelegramPoller(store,ledger,config,bot,identity).sync());verify(ledger).register(poll,10,link,"-1001","Factory",false);
        verify(identity).allowed(99,"OPERATOR_SUPERADMIN","telegram:manage");verify(ledger).endPoll(poll,null);
    }
    @Test void arbitraryMessagesAreNotRetainedAndPrivateStopInvalidatesBindings() throws Exception {
        var json=JsonMapper.builder().build();when(bot.updates(0)).thenReturn(List.of(
            json.readTree("{\"update_id\":1,\"message\":{\"from\":{\"id\":81},\"chat\":{\"id\":81,\"type\":\"private\"},\"text\":\"/stop\"}}"),
            json.readTree("{\"update_id\":2,\"message\":{\"from\":{\"id\":81},\"chat\":{\"id\":81,\"type\":\"private\"},\"text\":\"private conversation\"}}")));
        assertEquals(2,new TelegramPoller(store,ledger,config,bot,identity).sync());verify(ledger).stop(poll,1,"81");verify(ledger).recordUpdate(poll,2,"IGNORED_MESSAGE");verifyNoInteractions(identity);
    }
    Message message(String mode){return new Message(UUID.randomUUID(),1,77,"OPERATIONS",UUID.randomUUID(),UUID.randomUUID(),"-1001",0,"Hello",Instant.now(),"CLAIMED",mode,UUID.randomUUID(),123456,null,null,"[]",1,UUID.randomUUID(),Instant.now().plusSeconds(30),0,Instant.now(),null,null,Instant.now(),Instant.now());}
    @Test void dryRunNeverCallsProviderOrAuthority(){
        var m=message("DRY_RUN");when(ledger.claim()).thenReturn(Optional.of(m),Optional.empty());when(ledger.reserve(m,true,123456,"a".repeat(64))).thenReturn(Optional.empty());
        assertEquals(0,new TelegramWorker(store,ledger,identity,bot,config).drainBatch());verifyNoInteractions(bot,identity);verify(ledger).reserve(m,true,123456,"a".repeat(64));
    }
    @Test void unavailableAuthorityLeavesWorkRetryableAndDoesNotSend(){
        var m=message("LIVE");when(config.liveAdmission()).thenReturn(true);when(ledger.claim()).thenReturn(Optional.of(m),Optional.empty());when(identity.allowed(77,"OPERATIONS","telegram:send")).thenThrow(new TelegramBotClient.Failure("AUTHORITY_UNAVAILABLE"));
        assertEquals(0,new TelegramWorker(store,ledger,identity,bot,config).drainBatch());verifyNoInteractions(bot);verify(ledger,never()).reserve(any(),anyBoolean(),anyLong(),anyString());verify(ledger).release(m);
    }
    @Test void providerExceptionAfterReservationIsUnknownAndNeverReplayed(){
        var m=message("LIVE");var attempt=new Attempt(UUID.randomUUID(),m.id(),m.chatId(),m.text(),m.botId(),1);when(config.liveAdmission()).thenReturn(true);
        when(ledger.claim()).thenReturn(Optional.of(m),Optional.empty());when(ledger.reserve(m,true,123456,"a".repeat(64))).thenReturn(Optional.of(attempt));when(bot.send("-1001","Hello",123456)).thenThrow(new IllegalStateException("transport"));
        assertEquals(1,new TelegramWorker(store,ledger,identity,bot,config).drainBatch());verify(bot,times(1)).send("-1001","Hello",123456);verify(ledger).finish(attempt.id(),new TelegramBotClient.Outcome("UNKNOWN",null,"SUBMISSION_UNCONFIRMED",0));
    }
    @Test void aSlowSendLeavesTheRestForTheNextSchedulerRequest(){
        var nanos=new java.util.concurrent.atomic.AtomicLong();var m=message("LIVE");var attempt=new Attempt(UUID.randomUUID(),m.id(),m.chatId(),m.text(),m.botId(),1);
        when(config.liveAdmission()).thenReturn(true);when(ledger.claim()).thenReturn(Optional.of(m));when(ledger.reserve(m,true,123456,"a".repeat(64))).thenReturn(Optional.of(attempt));
        when(bot.send(anyString(),anyString(),anyLong())).thenAnswer(call->{nanos.addAndGet(java.time.Duration.ofSeconds(21).toNanos());return new TelegramBotClient.Outcome("ACCEPTED","17","TELEGRAM_ACCEPTED",0);});
        assertEquals(1,new TelegramWorker(store,ledger,identity,bot,config,nanos::get).drainBatch());verify(ledger,times(1)).claim();verify(bot,times(1)).send(anyString(),anyString(),anyLong());
    }
    @Test void slowRegistrationProcessingLeavesLaterUpdatesUnacknowledgedForTheNextPoll()throws Exception{
        var nanos=new java.util.concurrent.atomic.AtomicLong();var json=JsonMapper.builder().build();
        when(bot.updates(0)).thenReturn(List.of(json.readTree("{\"update_id\":1}"),json.readTree("{\"update_id\":2}")));
        when(ledger.recordUpdate(poll,1,"IGNORED_UPDATE")).thenAnswer(call->{nanos.addAndGet(java.time.Duration.ofSeconds(16).toNanos());return "IGNORED_UPDATE";});
        assertEquals(1,new TelegramPoller(store,ledger,config,bot,identity,nanos::get).sync());verify(ledger,never()).recordUpdate(eq(poll),eq(2L),anyString());verify(ledger).endPoll(poll,null);
    }
    @Test void dateMessagesRecheckOwnerPolicyInsteadOfOriginalActorsSendingPermission(){
        var original=message("LIVE");var m=new Message(original.id(),1,99,"SYSTEM",original.requestId(),original.destinationId(),original.chatId(),0,original.text(),original.dueAt(),"CLAIMED","LIVE",original.activationId(),123456,UUID.randomUUID(),"CK-1","[]",1,original.claimToken(),original.claimUntil(),0,original.nextAttemptAt(),null,null,original.createdAt(),original.updatedAt());
        var dates=mock(TelegramDateAlerts.class);when(dates.currentKeys(m)).thenReturn(Set.of("SCHOOL"));when(config.liveAdmission()).thenReturn(true);when(ledger.claim()).thenReturn(Optional.of(m),Optional.empty());when(ledger.reserveDate(m,Set.of("SCHOOL"),123456,"a".repeat(64))).thenReturn(Optional.empty());
        var worker=new TelegramWorker(store,ledger,identity,bot,config);worker.configureDateAlerts(dates);assertEquals(0,worker.drainBatch());verifyNoInteractions(identity,bot);verify(ledger).reserveDate(m,Set.of("SCHOOL"),123456,"a".repeat(64));verify(dates).prepareBatch();
    }
    @Test void aRemovedDeploymentGatePausesWorkInsteadOfReplayingWhenItReturns(){
        var m=message("LIVE");when(config.liveAdmission()).thenReturn(false);when(ledger.claim()).thenReturn(Optional.of(m),Optional.empty());
        assertEquals(0,new TelegramWorker(store,ledger,identity,bot,config).drainBatch());verify(ledger).pauseForDeployment(m);verifyNoInteractions(identity,bot);
    }
    @Test void aReturnedUnseenStopBelowTheSavedOffsetIsStillHandled()throws Exception{
        poll=new Settings("DISABLED",1,123456L,"CustokingOpsBot","a".repeat(64),null,null,100,900000000,UUID.randomUUID(),Instant.now().plusSeconds(180),null);
        when(ledger.settings()).thenReturn(poll);when(ledger.beginPoll(123456,"a".repeat(64))).thenReturn(Optional.of(poll));
        when(bot.updates(900000000)).thenReturn(List.of(JsonMapper.builder().build().readTree("{\"update_id\":100000000,\"message\":{\"from\":{\"id\":81},\"chat\":{\"id\":81,\"type\":\"private\"},\"text\":\"/stop\"}}")));
        assertEquals(1,new TelegramPoller(store,ledger,config,bot,identity).sync());verify(ledger).stop(poll,100000000,"81");
    }
    @Test void managedDispatchReservesAndSendsWithOnePinnedCredentialSnapshot(){
        var credentials=mock(TelegramCredentials.class);var snapshot=new TelegramConfiguration("123456:"+"b".repeat(35),true);var pinned=mock(TelegramBotClient.class);
        var m=message("LIVE");var attempt=new Attempt(UUID.randomUUID(),m.id(),m.chatId(),m.text(),m.botId(),1);when(ledger.claim()).thenReturn(Optional.of(m),Optional.empty());
        when(credentials.snapshot(poll)).thenReturn(snapshot);when(bot.using(snapshot)).thenReturn(pinned);when(ledger.reserve(m,true,123456,snapshot.fingerprint())).thenReturn(Optional.of(attempt));when(pinned.send("-1001","Hello",123456)).thenReturn(new TelegramBotClient.Outcome("ACCEPTED","17","TELEGRAM_ACCEPTED",0));
        var worker=new TelegramWorker(store,ledger,identity,bot,config);worker.configureCredentials(credentials);assertEquals(1,worker.drainBatch());verify(credentials,times(1)).snapshot(poll);verify(pinned).send("-1001","Hello",123456);verify(bot,never()).send(anyString(),anyString(),anyLong());
    }
    @Test void managedDryRunDoesNotResolveSecretOrContactProvider(){
        var credentials=mock(TelegramCredentials.class);var m=message("DRY_RUN");when(ledger.claim()).thenReturn(Optional.of(m),Optional.empty());
        var worker=new TelegramWorker(store,ledger,identity,bot,config);worker.configureCredentials(credentials);assertEquals(0,worker.drainBatch());verifyNoInteractions(credentials,bot,identity);
    }
    @Test void managedPollerPinsCredentialForWebhookAndUpdates(){
        var credentials=mock(TelegramCredentials.class);var snapshot=new TelegramConfiguration("123456:"+"b".repeat(35),false);var pinned=mock(TelegramBotClient.class);
        poll=new Settings("DISABLED",1,123456L,"CustokingOpsBot",snapshot.fingerprint(),null,null,100,0,UUID.randomUUID(),Instant.now().plusSeconds(180),null,"MANAGED","projects/1087017280590/secrets/company-bot/versions/7");
        when(ledger.settings()).thenReturn(poll);when(credentials.snapshot(poll)).thenReturn(snapshot);when(bot.using(snapshot)).thenReturn(pinned);when(ledger.beginPoll(123456,snapshot.fingerprint())).thenReturn(Optional.of(poll));when(pinned.hasNoWebhook()).thenReturn(true);when(pinned.updates(0)).thenReturn(List.of());
        var poller=new TelegramPoller(store,ledger,config,bot,identity);poller.configureCredentials(credentials);assertEquals(0,poller.sync());verify(pinned).hasNoWebhook();verify(pinned).updates(0);verify(credentials,times(1)).snapshot(poll);verify(bot,never()).updates(anyLong());
    }
}
