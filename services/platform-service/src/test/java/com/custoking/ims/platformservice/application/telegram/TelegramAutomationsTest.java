package com.custoking.ims.platformservice.application.telegram;

import com.custoking.ims.platformservice.application.telegram.TelegramAutomation.*;
import com.custoking.ims.platformservice.infrastructure.telegram.*;
import com.custoking.ims.platformservice.persistence.*;
import com.custoking.ims.platformservice.security.TenantContext;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TelegramAutomationsTest {
    TelegramStore store;TelegramAutomationRepository rules;TelegramRepository ledger;OperationsAutomationPolicyClient policy;TelegramIdentityClient identity;TelegramConfiguration config;TelegramCredentials credentials;TelegramAutomations service;
    @BeforeEach void setup(){store=mock(TelegramStore.class);rules=mock(TelegramAutomationRepository.class);ledger=mock(TelegramRepository.class);policy=mock(OperationsAutomationPolicyClient.class);identity=mock(TelegramIdentityClient.class);config=mock(TelegramConfiguration.class);credentials=mock(TelegramCredentials.class);when(store.db(any())).thenAnswer(i->((Supplier<?>)i.getArgument(0)).get());when(store.outside(any())).thenAnswer(i->((Supplier<?>)i.getArgument(0)).get());service=new TelegramAutomations(store,rules,ledger,policy,identity,config,credentials);}
    @AfterEach void clear(){TenantContext.clear();}
    void actor(String role){TenantContext.set(new TenantContext(99L,"fixture@example.invalid",role,1L,null,Set.of("telegram:read","telegram:manage")));}
    Change change(String mode){return new Change(UUID.randomUUID(),null,"Fourth image","OPERATIONS_IMAGE_UPLOADED",4,"SUB_ITEM",false,List.of(),List.of(),List.of(),List.of("OPERATOR"),"https://ims.example.test","{order_number} {order_link}",0,false,mode);}
    Work work(){var at=Instant.parse("2026-12-15T06:00:00Z");var rule=TelegramAutomationRules.rule(UUID.randomUUID(),2,at,at,change("DRY_RUN"));return new Work(UUID.randomUUID(),new Event(UUID.randomUUID(),"OPERATIONS_IMAGE_UPLOADED","ORDER-1",1,"FLEX",null,null,null,at.plusSeconds(1),77L,"OPERATIONS",4,4L,4L,"Sub Item 1","design.png",null,"Asia/Kolkata",4L,4L),rule,"DRY_RUN",null,123456L,at.plusSeconds(1),UUID.randomUUID());}
    @Test void listNeedsExactCurrentManagementAuthority(){for(String role:List.of("OPERATIONS","SUPERADMIN")){actor(role);assertEquals(403,assertThrows(ResponseStatusException.class,service::list).getStatusCode().value());}verifyNoInteractions(identity,rules);actor("OPERATOR_SUPERADMIN");when(identity.allowed(99,"OPERATOR_SUPERADMIN","telegram:manage")).thenReturn(false);assertEquals(403,assertThrows(ResponseStatusException.class,service::list).getStatusCode().value());verifyNoInteractions(rules);}
    @Test void liveRuleCannotSaveWithoutVerifiedGlobalAdmission(){actor("OPERATOR_SUPERADMIN");when(identity.allowed(99,"OPERATOR_SUPERADMIN","telegram:manage")).thenReturn(true);when(ledger.settings()).thenReturn(new Telegram.Settings("DRY_RUN",2,123456L,"CustokingOpsBot","a".repeat(64),null,null,100,0,null,null,null));assertEquals(409,assertThrows(ResponseStatusException.class,()->service.save(null,change("LIVE"))).getStatusCode().value());verify(rules,never()).save(anyLong(),any(),any(),any());}
    @Test void previewCarriesTheSubItemNumberIntoTheMessage(){
        actor("OPERATOR_SUPERADMIN");when(identity.allowed(99,"OPERATOR_SUPERADMIN","telegram:manage")).thenReturn(true);var sample=work().event();
        when(rules.previewEvent(eq("ORDER-1"),any())).thenReturn(sample);when(policy.resolve(sample)).thenReturn(new Policy("ORDER-1",1,"FLEX","FLX-1","School","Flex","PLACED",null,"Asia/Kolkata",List.of()));
        when(ledger.settings()).thenReturn(new Telegram.Settings("DRY_RUN",2,123456L,"CustokingOpsBot","a".repeat(64),null,null,100,0,null,null,null));when(rules.targets(any(),any(),any(),any())).thenReturn(new TelegramAutomationRepository.Targets(Map.of(),Map.of(),List.of()));
        var c=change("DRY_RUN");var draft=new Change(c.requestId(),null,c.name(),c.trigger(),4,"SUB_ITEM",false,List.of(),List.of(),List.of(),c.recipientRoles(),c.portalOrigin(),"{sub_item} upload {upload_number}",0,false,"DRY_RUN");
        assertEquals("Sub Item 1 upload 4",service.preview(new PreviewRequest(draft,"ORDER-1")).text());
    }
    @Test void authorityOutageDefersOnlyUnpreparedWorkWithOriginalDueTime(){var work=work();when(rules.claim()).thenReturn(Optional.of(work),Optional.empty());when(rules.publisher(work)).thenReturn(99L);when(identity.allowed(99,"OPERATOR_SUPERADMIN","telegram:manage")).thenThrow(new TelegramBotClient.Failure("AUTHORITY_UNAVAILABLE"));assertEquals(0,service.prepareBatch());verify(rules).release(work);verifyNoInteractions(policy);verify(rules,never()).prepare(any(),any(),anyBoolean());}
    @Test void revokedVersionCannotResolveNewRecipients(){var work=work();when(rules.claim()).thenReturn(Optional.of(work),Optional.empty());when(rules.publisher(work)).thenReturn(99L);when(identity.allowed(99,"OPERATOR_SUPERADMIN","telegram:manage")).thenReturn(true);when(rules.admitted(work,true)).thenReturn(false);assertEquals(0,service.prepareBatch());verifyNoInteractions(policy);verify(rules).release(work);}
}
