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
        actor("OPERATIONS","telegram:read");assertEquals("DISABLED",service.settings().mode());assertTrue(service.settings().readiness().contains("Create the company bot in @BotFather and configure its server token"));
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
}
