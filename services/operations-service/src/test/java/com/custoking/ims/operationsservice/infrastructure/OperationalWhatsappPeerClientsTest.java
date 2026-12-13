package com.custoking.ims.operationsservice.infrastructure;

import com.custoking.ims.operationsservice.application.whatsapp.OrderDateAlertEvent;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class OperationalWhatsappPeerClientsTest {
    HttpServer server;
    String requestPath,body;
    Set<String> headers;
    final UUID id=UUID.fromString("00000000-0000-0000-0000-000000000001");
    @AfterEach void stop() {if(server!=null) server.stop(0);}
    String serve(String response) throws Exception {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{
            requestPath=exchange.getRequestMethod()+" "+exchange.getRequestURI();
            body=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
            headers=Set.copyOf(exchange.getRequestHeaders().keySet());
            byte[] bytes=response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type","application/json");exchange.sendResponseHeaders(200,bytes.length);
            exchange.getResponseBody().write(bytes);exchange.close();
        });server.start();return "http://127.0.0.1:"+server.getAddress().getPort();
    }
    OrderDateAlertEvent event() {return new OrderDateAlertEvent(id,"CK-1",1,"TIES",5,"Planning",1,"2026-12-15","2026-12-18",99,Instant.parse("2026-12-12T10:00:00Z"));}
    @Test void immutableEventUsesTheDedicatedPlatformRouteWithoutUserOrSharedTokens() throws Exception {
        var client=new PlatformDateAlertClient(serve("{\"eventId\":\""+id+"\",\"status\":\"QUEUED\"}"),"never",1000,1000);
        client.enqueue(event());
        assertEquals("POST /api/v1/internal/notifications/order-date-alerts",requestPath);
        assertTrue(body.contains("\"stepVersion\":1"));assertFalse(body.contains("phone"));
        assertTrue(headers.stream().noneMatch(h->h.toLowerCase(Locale.ROOT).startsWith("x-authenticated-") || h.toLowerCase(Locale.ROOT).endsWith("-service-token")));
    }
    @Test void anotherEventCannotAcknowledgeThisHandoff() throws Exception {
        var client=new PlatformDateAlertClient(serve("{\"eventId\":\"00000000-0000-0000-0000-000000000002\",\"status\":\"QUEUED\"}"),"never",1000,1000);
        assertThrows(IllegalStateException.class,()->client.enqueue(event()));
    }
    @Test void anUnrecognizedOrEmptyStatusCannotAcknowledgeTheHandoff() throws Exception {
        var client=new PlatformDateAlertClient(serve("{\"eventId\":\""+id+"\",\"status\":\"\"}"),"never",1000,1000);
        assertThrows(IllegalStateException.class,()->client.enqueue(event()));
    }
    @Test void staffLookupUsesTheNarrowSchoolCategoryAndAssigneeBody() throws Exception {
        var client=new OperatorDirectoryClient(serve("[{\"userId\":42,\"fullName\":\"Operator\",\"role\":\"OPERATIONS\",\"phone\":null,\"enabled\":false,\"version\":0,\"consentedAt\":null}]"),"never",1000,1000);
        var contacts=client.whatsappRecipients(1,"TIES",42L);
        assertEquals("POST /api/v1/internal/operator-directory/whatsapp-recipients",requestPath);
        assertTrue(body.contains("\"operatorUserId\":42"));assertTrue(body.contains("\"catalogCategory\":\"TIES\""));
        assertEquals(42,contacts.getFirst().userId());assertFalse(contacts.getFirst().enabled());
    }
    @Test void aDifferentOperatorCannotBecomeARecipientFromAnOwnerResponse() throws Exception {
        var client=new OperatorDirectoryClient(serve("[{\"userId\":43,\"role\":\"OPERATIONS\",\"enabled\":true,\"version\":1}]"),"never",1000,1000);
        assertThrows(IllegalStateException.class,()->client.whatsappRecipients(1,"TIES",42L));
    }
    @Test void duplicateStaffIdentitiesCannotInflateTheFrozenAudience() throws Exception {
        var client=new OperatorDirectoryClient(serve("[{\"userId\":99,\"role\":\"OPERATOR_SUPERADMIN\"},{\"userId\":99,\"role\":\"OPERATOR_SUPERADMIN\"}]"),"never",1000,1000);
        assertThrows(IllegalStateException.class,()->client.whatsappRecipients(1,"TIES",42L));
    }
    String statusJson(String order,String phone,String reason) {
        return "{\"eventId\":\""+id+"\",\"orderId\":\""+order+"\",\"recordedMode\":\"LIVE\",\"status\":\"BLOCKED\",\"recipients\":[{\"key\":\"SCHOOL\",\"role\":\"SCHOOL\",\"state\":\"BLOCKED\",\"maskedPhone\":\""+phone+"\",\"reason\":\""+reason+"\",\"attempts\":0,\"updatedAt\":\"2026-12-12T10:00:00Z\"}]}";
    }
    @Test void statusesUseOneOrderScopedBatchAndReturnMaskedDestinations() throws Exception {
        var client=new PlatformDateAlertClient(serve("["+statusJson("CK-1","+********3210","CONSENT_REQUIRED")+"]"),"never",1000,1000);
        assertEquals("LIVE",client.statuses("CK-1",List.of(id)).getFirst().recordedMode());
        assertEquals("POST /api/v1/internal/notifications/order-date-alerts/status",requestPath);assertTrue(body.contains("\"orderId\":\"CK-1\""));
    }
    @Test void statusCannotExposeAnOwnerResponseForAnotherOrderOrAnUnmaskedPhone() throws Exception {
        var client=new PlatformDateAlertClient(serve("["+statusJson("OTHER","+919876543210","CONSENT_REQUIRED")+"]"),"never",1000,1000);
        assertThrows(IllegalStateException.class,()->client.statuses("CK-1",List.of(id)));
    }
    @Test void rawProviderErrorsCannotPassAsARecipientReason() throws Exception {
        var client=new PlatformDateAlertClient(serve("["+statusJson("CK-1","+********3210","Bearer synthetic-provider-secret")+"]"),"never",1000,1000);
        assertThrows(IllegalStateException.class,()->client.statuses("CK-1",List.of(id)));
    }
    @Test void explicitRetryCanTargetOnlyItsOwnEventAndOrder() throws Exception {
        var client=new PlatformDateAlertClient(serve("{\"eventId\":\""+id+"\",\"queued\":1,\"status\":"+statusJson("CK-1","+********3210","CONSENT_REQUIRED")+"}"),"never",1000,1000);
        assertEquals(1,client.retry("CK-1",id).queued());assertEquals("POST /api/v1/internal/notifications/order-date-alerts/"+id+"/retry",requestPath);
        assertEquals("{\"orderId\":\"CK-1\"}",body);
    }
    @Test void telegramHistoryUsesItsOwnOrderScopedRouteWithoutChatIds()throws Exception{
        var client=new PlatformDateAlertClient(serve("[{\"eventId\":\""+id+"\",\"orderId\":\"CK-1\",\"recordedMode\":\"LIVE\",\"status\":\"PREPARED\",\"reason\":null,\"messages\":[]}]"),"never",1000,1000);
        assertEquals("LIVE",client.telegramStatuses("CK-1",List.of(id)).getFirst().recordedMode());assertEquals("POST /api/v1/internal/notifications/order-date-alerts/telegram-status",requestPath);
    }
    @Test void telegramHistoryRejectsOtherOrdersAndRawProviderReasons()throws Exception{
        var client=new PlatformDateAlertClient(serve("[{\"eventId\":\""+id+"\",\"orderId\":\"OTHER\",\"recordedMode\":\"LIVE\",\"status\":\"UNKNOWN\",\"reason\":\"raw provider details\",\"messages\":[]}]"),"never",1000,1000);
        assertThrows(IllegalStateException.class,()->client.telegramStatuses("CK-1",List.of(id)));
    }
    @Test void existingDateEventsWithoutATelegramRecordRemainExplicitlyUnknown()throws Exception{
        var client=new PlatformDateAlertClient(serve("[{\"eventId\":\""+id+"\",\"orderId\":\"CK-1\",\"recordedMode\":\"NOT_RECORDED\",\"status\":\"NOT_RECORDED\",\"reason\":\"NO_TELEGRAM_RECORD\",\"messages\":[]}]"),"never",1000,1000);
        assertEquals("NOT_RECORDED",client.telegramStatuses("CK-1",List.of(id)).getFirst().recordedMode());
    }
}
