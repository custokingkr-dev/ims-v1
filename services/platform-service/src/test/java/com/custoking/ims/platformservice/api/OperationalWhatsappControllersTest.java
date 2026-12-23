package com.custoking.ims.platformservice.api;

import com.custoking.ims.platformservice.api.internal.OrderDateAlertCommandController;
import com.custoking.ims.platformservice.application.whatsapp.*;
import com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.*;
import org.junit.jupiter.api.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class OperationalWhatsappControllersTest {
    OperationalWhatsappAdministration admin;
    OperationalWhatsappCommands commands;
    MockMvc publicApi,internalApi;
    final UUID id=UUID.fromString("00000000-0000-0000-0000-000000000001");
    @BeforeEach void setup() {
        admin=mock(OperationalWhatsappAdministration.class);commands=mock(OperationalWhatsappCommands.class);
        publicApi=MockMvcBuilders.standaloneSetup(new OperationalWhatsappSettingsController(admin,"notification-token")).build();
        internalApi=MockMvcBuilders.standaloneSetup(new OrderDateAlertCommandController(commands)).build();
    }
    @Test void browserSettingsAlwaysRequireTheGatewayServiceCredential() throws Exception {
        String path="/api/v1/notifications/order-date-alerts/settings";
        publicApi.perform(get(path)).andExpect(status().isUnauthorized());
        publicApi.perform(put(path).contentType("application/json").content("{\"mode\":\"DRY_RUN\",\"dailyAttemptLimit\":10,\"monthlyBudgetInr\":25,\"expectedVersion\":0}"))
                .andExpect(status().isUnauthorized());verifyNoInteractions(admin);
    }
    @Test void versionedSettingsPayloadReachesTheRoleGuardedService() throws Exception {
        var change=new OperationalWhatsappAdministration.SettingsChange(Mode.DRY_RUN,10,new BigDecimal("25"),0L);
        publicApi.perform(put("/api/v1/notifications/order-date-alerts/settings").header("X-Notification-Service-Token","notification-token")
                .contentType("application/json").content(new ObjectMapper().writeValueAsString(change))).andExpect(status().isOk());verify(admin).update(change);
    }
    @Test void immutableEventIsAcknowledgedForTheSameId() throws Exception {
        var event=new DateAlertEvent(id,"CK-1",1,"TIES",5,"Planning",1,"2026-12-15","2026-12-18",99,Instant.now());
        when(commands.enqueue(event)).thenReturn(new Enqueued(id,"QUEUED"));
        internalApi.perform(post("/api/v1/internal/notifications/order-date-alerts").contentType("application/json").content(new ObjectMapper().writeValueAsString(event)))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.eventId").value(id.toString()));verify(commands).enqueue(event);
    }
    @Test void scopedBatchStatusAndExplicitRetryUseFixedPurposeRequests() throws Exception {
        var status=new EventStatus(id,"CK-1",Mode.LIVE,"BLOCKED",List.of());when(commands.statuses("CK-1",List.of(id))).thenReturn(List.of(status));
        when(commands.retry(id,"CK-1")).thenReturn(new RetryResult(id,0,status));
        internalApi.perform(post("/api/v1/internal/notifications/order-date-alerts/status").contentType("application/json")
                .content("{\"orderId\":\"CK-1\",\"eventIds\":[\""+id+"\"]}")).andExpect(status().isOk()).andExpect(jsonPath("$[0].orderId").value("CK-1"));
        internalApi.perform(get("/api/v1/internal/notifications/order-date-alerts/"+id).param("orderId","CK-1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.eventId").value(id.toString()));
        internalApi.perform(post("/api/v1/internal/notifications/order-date-alerts/"+id+"/retry").contentType("application/json").content("{\"orderId\":\"CK-1\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.queued").value(0));verify(commands).retry(id,"CK-1");
    }
    @Test void acknowledgementWaitsForBothIndependentLedgersAndRetriesTheSameFacts()throws Exception{
        var dates=mock(com.custoking.ims.platformservice.application.telegram.TelegramDateAlerts.class);
        var controller=new OrderDateAlertCommandController(commands);controller.configureTelegram(dates);var api=MockMvcBuilders.standaloneSetup(controller).build();
        var event=new DateAlertEvent(id,"CK-1",1,"TIES",5,"Planning",1,"2026-12-15","2026-12-18",99,Instant.now());when(commands.enqueue(event)).thenReturn(new Enqueued(id,"QUEUED"));
        when(dates.capture(event)).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,"Owner unavailable")).thenReturn("QUEUED");
        String body=new ObjectMapper().writeValueAsString(event);String path="/api/v1/internal/notifications/order-date-alerts";
        api.perform(post(path).contentType("application/json").content(body)).andExpect(status().isServiceUnavailable());
        api.perform(post(path).contentType("application/json").content(body)).andExpect(status().isAccepted());
        verify(commands,times(2)).enqueue(event);verify(dates,times(2)).capture(event);
    }
    @Test void telegramHistoryHasAnIndependentOrderScopedBatch()throws Exception{
        var dates=mock(com.custoking.ims.platformservice.application.telegram.TelegramDateAlerts.class);var controller=new OrderDateAlertCommandController(commands);controller.configureTelegram(dates);
        var api=MockMvcBuilders.standaloneSetup(controller).build();when(dates.statuses("CK-1",List.of(id))).thenReturn(List.of());
        api.perform(post("/api/v1/internal/notifications/order-date-alerts/telegram-status").contentType("application/json").content("{\"orderId\":\"CK-1\",\"eventIds\":[\""+id+"\"]}"))
            .andExpect(status().isOk()).andExpect(content().json("[]"));verify(dates).statuses("CK-1",List.of(id));verifyNoInteractions(commands);
    }
}
