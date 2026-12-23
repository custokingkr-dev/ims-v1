package com.custoking.ims.platformservice.api;

import com.custoking.ims.platformservice.application.telegram.TelegramAutomations;
import com.custoking.ims.platformservice.security.TenantContext;
import org.junit.jupiter.api.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class TelegramAutomationControllerTest {
    TelegramAutomations service;MockMvc api;String base="/api/v1/notifications/telegram/automations";
    @BeforeEach void setup(){service=mock(TelegramAutomations.class);api=MockMvcBuilders.standaloneSetup(new TelegramAutomationController(service,"gateway-token")).build();}
    @AfterEach void clear(){TenantContext.clear();}
    void actor(String role){TenantContext.set(new TenantContext(99L,"fixture@example.invalid",role,1L,null,Set.of("telegram:read","telegram:send","telegram:manage")));}
    @Test void allRuleReadsAndWritesRequireGatewayCredential()throws Exception{
        actor("OPERATOR_SUPERADMIN");var id=UUID.randomUUID();api.perform(get(base)).andExpect(status().isUnauthorized());api.perform(get(base+"/"+id+"/history")).andExpect(status().isUnauthorized());
        api.perform(post(base).contentType("application/json").content("{}")).andExpect(status().isUnauthorized());api.perform(post(base+"/preview").contentType("application/json").content("{}")).andExpect(status().isUnauthorized());api.perform(put(base+"/"+id).contentType("application/json").content("{}")).andExpect(status().isUnauthorized());verifyNoInteractions(service);
    }
    @Test void forgedCapabilitiesCannotGrantOperationsOrSuperadminRuleManagement()throws Exception{
        for(String role:List.of("OPERATIONS","SUPERADMIN")){actor(role);api.perform(get(base).header("X-Notification-Service-Token","gateway-token")).andExpect(status().isForbidden());api.perform(post(base+"/preview").header("X-Notification-Service-Token","gateway-token").contentType("application/json").content("{}")).andExpect(status().isForbidden());}verifyNoInteractions(service);
    }
    @Test void exactOperatorSuperadminUsesRuleOwner()throws Exception{actor("OPERATOR_SUPERADMIN");when(service.list()).thenReturn(List.of());api.perform(get(base).header("X-Notification-Service-Token","gateway-token")).andExpect(status().isOk()).andExpect(content().json("[]"));verify(service).list();}
    @Test void pendingOrderPreviewHasAnActionableTypedResponse()throws Exception{
        actor("OPERATOR_SUPERADMIN");
        when(service.preview(any())).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"ORDER_PREVIEW_NOT_READY"));
        api.perform(post(base+"/preview").header("X-Notification-Service-Token","gateway-token").contentType("application/json").content("{}"))
            .andExpect(status().isConflict()).andExpect(header().string("Retry-After","5"))
            .andExpect(jsonPath("$.code").value("ORDER_PREVIEW_NOT_READY"))
            .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("syncing")));
    }
}
