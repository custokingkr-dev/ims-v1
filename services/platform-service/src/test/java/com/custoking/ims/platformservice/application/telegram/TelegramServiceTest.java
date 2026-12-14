package com.custoking.ims.platformservice.application.telegram;

import com.custoking.ims.platformservice.application.telegram.Telegram.*;
import com.custoking.ims.platformservice.infrastructure.telegram.*;
import com.custoking.ims.platformservice.persistence.TelegramRepository;
import com.custoking.ims.platformservice.security.TenantContext;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TelegramServiceTest {
    TelegramStore store;TelegramRepository ledger;TelegramConfiguration config;TelegramBotClient bot;TelegramPoller poller;TelegramService service;
    Settings state=new Settings("DISABLED",0,null,null,null,null,null,100,0,null,null,null);
    void actor(String role,String... permissions){TenantContext.set(new TenantContext(77L,"synthetic@example.invalid",role,1L,null,Set.of(permissions)));}
    @BeforeEach void setup(){
        store=mock(TelegramStore.class);ledger=mock(TelegramRepository.class);config=mock(TelegramConfiguration.class);bot=mock(TelegramBotClient.class);poller=mock(TelegramPoller.class);
        when(store.db(any())).thenAnswer(i->((Supplier<?>)i.getArgument(0)).get());when(store.outside(any())).thenAnswer(i->((Supplier<?>)i.getArgument(0)).get());
        when(ledger.settings()).thenReturn(state);service=new TelegramService(store,ledger,config,bot,poller);
    }
    @AfterEach void clear(){TenantContext.clear();}
    @Test void onlyOperationalRolesWithExplicitPermissionCanRead(){
        for(String role:List.of("SUPERADMIN","SCHOOL_ADMIN","VENDOR")){actor(role,"telegram:read","telegram:manage");assertEquals(403,assertThrows(ResponseStatusException.class,service::settings).getStatusCode().value());}
        actor("OPERATIONS");assertThrows(ResponseStatusException.class,service::settings);verifyNoInteractions(ledger);
        actor("OPERATIONS","telegram:read");assertEquals("DISABLED",service.settings().mode());assertTrue(service.settings().readiness().contains("Create the company bot in @BotFather and connect its token here"));
    }
    @Test void operationsCannotManageOrCreateOtherPeoplesRegistration(){
        actor("OPERATIONS","telegram:read","telegram:send","telegram:manage");assertEquals(403,assertThrows(ResponseStatusException.class,()->service.changeMode(new TelegramService.ModeChange("LIVE",100,0L))).getStatusCode().value());
        assertEquals(403,assertThrows(ResponseStatusException.class,()->service.invite(new LinkSpec("GROUP","GROUP",null,null,"Factory",null,null))).getStatusCode().value());verifyNoInteractions(bot);
    }
    @Test void liveAdmissionRequiresConfiguredVerifiedMatchingBot(){
        actor("OPERATOR_SUPERADMIN","telegram:read","telegram:manage");assertEquals(409,assertThrows(ResponseStatusException.class,()->service.changeMode(new TelegramService.ModeChange("LIVE",100,0L))).getStatusCode().value());verify(ledger,never()).changeMode(anyString(),anyInt(),anyLong(),anyLong(),any());
    }
    @Test void verificationCannotStealAnExistingWebhook(){
        actor("OPERATOR_SUPERADMIN","telegram:read","telegram:manage");when(config.configured()).thenReturn(true);when(bot.identity()).thenReturn(new TelegramBotClient.Bot(123456,"CustokingOpsBot"));when(bot.hasNoWebhook()).thenReturn(false);
        assertEquals(409,assertThrows(ResponseStatusException.class,()->service.verify(0)).getStatusCode().value());verify(ledger,never()).verifyBot(anyLong(),anyString(),anyString(),anyLong(),anyLong());
    }
    @Test void onlyOperatorSuperadminCanConnectOrDisconnectEvenWithForgedManagePermission(){
        for(String role:List.of("OPERATIONS","SUPERADMIN")){
            actor(role,"telegram:read","telegram:manage");
            assertEquals(403,assertThrows(ResponseStatusException.class,()->service.connectBot(new TelegramService.BotChange("123456:"+"a".repeat(35),0L))).getStatusCode().value());
            assertEquals(403,assertThrows(ResponseStatusException.class,()->service.disconnectBot(new TelegramService.Version(0L))).getStatusCode().value());
        }verifyNoInteractions(bot);verifyNoInteractions(ledger);
    }
    @Test void connectChecksCurrentAuthorityAfterSecretWriteAndNeverBindsWhenRevoked(){
        actor("OPERATOR_SUPERADMIN","telegram:read","telegram:manage");var credentials=mock(TelegramCredentials.class);var authority=mock(TelegramIdentityClient.class);var candidate=mock(TelegramBotClient.class);service.configureCredentials(credentials,authority);
        when(credentials.setupAvailable()).thenReturn(true);when(authority.allowed(77,"OPERATOR_SUPERADMIN","telegram:manage")).thenReturn(true,false);when(bot.using(any())).thenReturn(candidate);when(candidate.identity()).thenReturn(new TelegramBotClient.Bot(123456,"CompanyOpsBot"));when(candidate.hasNoWebhook()).thenReturn(true);when(credentials.save(any())).thenReturn("projects/1087017280590/secrets/company-bot/versions/7");
        var change=new TelegramService.BotChange("123456:"+"a".repeat(35),0L);assertFalse(change.toString().contains(change.token()));
        assertEquals(403,assertThrows(ResponseStatusException.class,()->service.connectBot(change)).getStatusCode().value());verify(credentials).save(any());verify(ledger,never()).connectBot(anyLong(),anyString(),anyString(),anyString(),anyLong(),anyLong());
    }
    @Test void connectUsesExpectedVersionAfterExternalWorkAndReturnsOnlySanitizedSettings(){
        actor("OPERATOR_SUPERADMIN","telegram:read","telegram:manage");var credentials=mock(TelegramCredentials.class);var authority=mock(TelegramIdentityClient.class);var candidate=mock(TelegramBotClient.class);service.configureCredentials(credentials,authority);
        when(credentials.setupAvailable()).thenReturn(true);when(authority.allowed(77,"OPERATOR_SUPERADMIN","telegram:manage")).thenReturn(true);when(bot.using(any())).thenReturn(candidate);when(candidate.identity()).thenReturn(new TelegramBotClient.Bot(123456,"CompanyOpsBot"));when(candidate.hasNoWebhook()).thenReturn(true);when(credentials.save(any())).thenReturn("projects/1087017280590/secrets/company-bot/versions/7");
        when(ledger.connectBot(eq(123456L),eq("CompanyOpsBot"),anyString(),eq("projects/1087017280590/secrets/company-bot/versions/7"),eq(0L),eq(77L))).thenThrow(TelegramRepository.conflict());
        assertEquals(409,assertThrows(ResponseStatusException.class,()->service.connectBot(new TelegramService.BotChange("123456:"+"a".repeat(35),0L))).getStatusCode().value());verify(authority,times(2)).allowed(77,"OPERATOR_SUPERADMIN","telegram:manage");
    }
    @Test void settingsDoesNotResolveCredentialsOrExposeManagedReference(){
        actor("OPERATOR_SUPERADMIN","telegram:read","telegram:manage");var credentials=mock(TelegramCredentials.class);service.configureCredentials(credentials,mock(TelegramIdentityClient.class));when(credentials.setupAvailable()).thenReturn(true);
        service.settings();verify(credentials,never()).snapshot(any());verify(credentials,never()).save(any());
    }
    @Test void managedBotCanIssueInvitationWithoutResolvingItsSecretAndPinsSettingsVersion(){
        actor("OPERATIONS","telegram:read","telegram:send");var credentials=mock(TelegramCredentials.class);service.configureCredentials(credentials,mock(TelegramIdentityClient.class));
        state=new Settings("DISABLED",7,123456L,"CompanyOpsBot","b".repeat(64),null,null,100,0,null,null,null,"MANAGED","projects/1087017280590/secrets/company-bot/versions/7");when(ledger.settings()).thenReturn(state);when(credentials.configured(state)).thenReturn(true);when(credentials.fingerprint(state)).thenReturn(state.fingerprint());
        var spec=new LinkSpec("PERSON","STAFF",77L,"OPERATIONS","My Telegram",null,null);when(ledger.issueLink(any(),eq(spec),anyString(),eq(7L))).thenReturn(new Link(UUID.randomUUID(),123456,spec,77,"OPERATIONS",java.time.Instant.now().plusSeconds(1800)));
        assertTrue(service.invite(spec).url().startsWith("https://t.me/CompanyOpsBot?start="));verify(credentials,never()).snapshot(any());verify(ledger).issueLink(any(),eq(spec),anyString(),eq(7L));
    }
}
