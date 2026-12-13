package com.custoking.ims.platformservice.infrastructure.whatsapp;

import com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.DateAlertEvent;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class OperationsDateAlertPolicyClientTest {
    HttpServer server;
    String path,metadataQuery,authorization;
    Set<String> headers;
    final AtomicInteger identities=new AtomicInteger();
    final UUID id=UUID.fromString("00000000-0000-0000-0000-000000000001");
    DateAlertEvent event() {return new DateAlertEvent(id,"CK-1",1,"TIES",5,"Planning",1,"2026-12-15","2026-12-18",99,Instant.now());}
    String policy() {return "{\"eventId\":\""+id+"\",\"orderId\":\"CK-1\",\"schoolId\":1,\"orderNumber\":\"TE-SYNTHETIC\",\"schoolName\":\"Synthetic School\",\"actorName\":\"Synthetic Operator\",\"recipients\":[{\"key\":\"SCHOOL\",\"role\":\"SCHOOL\",\"userId\":null,\"phone\":null,\"enabled\":false,\"contactVersion\":0,\"reason\":\"CONSENT_REQUIRED\"}],\"disposition\":\"ACTIVE\"}";}
    @AfterEach void close() {if(server!=null) server.stop(0);}
    OperationsDateAlertPolicyClient client(int status,String response) throws Exception {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{
            String reply=response;int code=status;
            if(exchange.getRequestURI().getPath().equals("/metadata")) {identities.incrementAndGet();metadataQuery=exchange.getRequestURI().getQuery();reply="signed-local-policy-token";code=200;}
            else {path=exchange.getRequestMethod()+" "+exchange.getRequestURI();authorization=exchange.getRequestHeaders().getFirst("Authorization");headers=Set.copyOf(exchange.getRequestHeaders().keySet());}
            byte[] bytes=reply.getBytes(StandardCharsets.UTF_8);exchange.getResponseHeaders().set("Content-Type",code==200 && reply.startsWith("signed")?"text/plain":"application/json");
            try {exchange.sendResponseHeaders(code,bytes.length);exchange.getResponseBody().write(bytes);}finally {exchange.close();}
        });server.start();String base="http://127.0.0.1:"+server.getAddress().getPort();
        return new OperationsDateAlertPolicyClient(base,"always",URI.create(base+"/metadata"),Clock.systemUTC(),Duration.ofSeconds(2));
    }
    @Test void exactEventPolicyUsesOnlyTheCachedSignedServiceIdentity() throws Exception {
        var client=client(200,policy());assertEquals(id,client.resolve(event()).eventId());assertEquals(id,client.resolve(event()).eventId());
        assertEquals("GET /api/v1/internal/order-workflows/CK-1/date-alerts/"+id+"/policy",path);assertEquals("Bearer signed-local-policy-token",authorization);
        assertEquals(1,identities.get());assertTrue(metadataQuery.contains("format=full"));assertTrue(metadataQuery.contains("audience="));
        assertTrue(headers.stream().noneMatch(h->h.toLowerCase(Locale.ROOT).startsWith("x-authenticated-") || h.toLowerCase(Locale.ROOT).endsWith("-service-token")));
    }
    @Test void aResponseForAnotherOrderIsNotARecipientPolicy() throws Exception {
        var client=client(200,policy().replace("\"orderId\":\"CK-1\"","\"orderId\":\"CK-OTHER\""));assertThrows(IllegalStateException.class,()->client.resolve(event()));
    }
    @Test void duplicateJsonKeysAndUnknownRolesFailClosed() throws Exception {
        var client=client(200,policy().replace("\"disposition\":\"ACTIVE\"","\"disposition\":\"SUPPRESSED\",\"disposition\":\"ACTIVE\""));assertThrows(IllegalStateException.class,()->client.resolve(event()));
    }
    @Test void aProviderPurposeCannotBeExpandedToAProtectedPlatformRole() throws Exception {
        var client=client(200,policy().replace("\"role\":\"SCHOOL\"","\"role\":\"SUPERADMIN\""));assertThrows(IllegalStateException.class,()->client.resolve(event()));
    }
    @Test void unavailableOwnerAndOversizedRepliesAreNotEligibilityEvidence() throws Exception {
        var client=client(503,"{\"message\":\"synthetic unavailable\"}");assertThrows(IllegalStateException.class,()->client.resolve(event()));
    }
    @Test void oversizedOwnerRepliesAreBounded() throws Exception {
        var client=client(200," ".repeat(2*1024*1024+1));assertThrows(IllegalStateException.class,()->client.resolve(event()));
    }
    @Test void aLegacyPolicyCanStillDecodeWithoutGrantingTelegramEligibility(){
        var decoded=tools.jackson.databind.json.JsonMapper.builder().build().readValue(policy(),com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.DateAlertPolicy.class);
        assertFalse(decoded.recipients().getFirst().identityEligible());
    }
    @Test void explicitTelegramEligibilitySurvivesTheSignedPolicyTransport()throws Exception{
        var client=client(200,policy().replace("\"contactVersion\":0","\"contactVersion\":0,\"identityEligible\":true"));
        assertTrue(client.resolve(event()).recipients().getFirst().identityEligible());assertFalse(client.resolve(event()).recipients().getFirst().enabled());
    }
}
