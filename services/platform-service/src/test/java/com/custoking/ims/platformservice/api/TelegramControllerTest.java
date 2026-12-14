package com.custoking.ims.platformservice.api;

import com.custoking.ims.platformservice.application.telegram.TelegramService;
import com.custoking.ims.platformservice.security.TenantContext;
import org.junit.jupiter.api.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class TelegramControllerTest {
    TelegramService service;MockMvc api;
    String base="/api/v1/notifications/telegram";
    @BeforeEach void setup(){service=mock(TelegramService.class);api=MockMvcBuilders.standaloneSetup(new TelegramController(service,"gateway-token")).build();}
    @AfterEach void clear(){TenantContext.clear();}
    void actor(String role){TenantContext.set(new TenantContext(77L,"fixture@example.invalid",role,1L,null,Set.of("telegram:read","telegram:send","telegram:manage")));}
    @Test void everyReadAndCommandRequiresGatewayCredential()throws Exception{
        actor("OPERATOR_SUPERADMIN");String id=UUID.randomUUID().toString();
        for(String path:List.of("/settings","/destinations","/messages","/messages/"+id))api.perform(get(base+path)).andExpect(status().isUnauthorized());
        for(String path:List.of("/sync","/verify","/invitations","/messages","/messages/"+id+"/cancel","/bot/disconnect"))api.perform(post(base+path).contentType("application/json").content("{}")).andExpect(status().isUnauthorized());
        for(String path:List.of("/settings","/destinations/"+id,"/messages/"+id,"/bot"))api.perform(put(base+path).contentType("application/json").content("{}")).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }
    @Test void forgedSuperadminPermissionDoesNotGrantTelegramAccess()throws Exception{
        actor("SUPERADMIN");api.perform(get(base+"/settings").header("X-Notification-Service-Token","gateway-token")).andExpect(status().isForbidden());verifyNoInteractions(service);
    }
    @Test void operatorReadUsesAuthenticatedOwnerService()throws Exception{
        actor("OPERATIONS");when(service.history(0)).thenReturn(List.of());api.perform(get(base+"/messages").header("X-Notification-Service-Token","gateway-token")).andExpect(status().isOk()).andExpect(content().json("[]"));verify(service).history(0);
    }
    @Test void botCredentialDeserializesWriteOnlyAndMalformedBodyIsSanitized()throws Exception{
        actor("OPERATOR_SUPERADMIN");String credential="123456:"+"a".repeat(35);
        api.perform(put(base+"/bot").header("X-Notification-Service-Token","gateway-token").contentType("application/json").content("{\"token\":\""+credential+"\",\"expectedVersion\":7}")).andExpect(status().isOk());
        var captured=org.mockito.ArgumentCaptor.forClass(TelegramService.BotChange.class);verify(service).connectBot(captured.capture());org.junit.jupiter.api.Assertions.assertEquals(credential,captured.getValue().token());org.junit.jupiter.api.Assertions.assertEquals(7L,captured.getValue().expectedVersion());org.junit.jupiter.api.Assertions.assertFalse(captured.getValue().toString().contains(credential));
        org.junit.jupiter.api.Assertions.assertFalse(tools.jackson.databind.json.JsonMapper.builder().disable(tools.jackson.databind.SerializationFeature.FAIL_ON_EMPTY_BEANS).build().writeValueAsString(captured.getValue()).contains(credential));
        api.perform(put(base+"/bot").header("X-Notification-Service-Token","gateway-token").contentType("application/json").content("{\"token\":\""+credential+"\",\"expectedVersion\":{}}")).andExpect(status().isBadRequest()).andExpect(content().json("{\"message\":\"Invalid Telegram request body\"}"));
    }
}
