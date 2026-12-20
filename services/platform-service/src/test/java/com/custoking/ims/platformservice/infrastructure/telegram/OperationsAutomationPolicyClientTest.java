package com.custoking.ims.platformservice.infrastructure.telegram;

import com.custoking.ims.platformservice.application.telegram.TelegramAutomation.Event;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class OperationsAutomationPolicyClientTest {
    HttpServer server;String path,body,authorization;AtomicInteger identities=new AtomicInteger();
    Event event(){return new Event(UUID.randomUUID(),"OPERATIONS_IMAGE_UPLOADED","ORDER-1",1,"FLEX",null,null,null,Instant.parse("2026-12-15T06:00:00Z"),77L,"OPERATIONS",4,4L,4L,"1","design.png",null,"Asia/Kolkata",null,null);}
    String policy(){return "{\"orderId\":\"ORDER-1\",\"schoolId\":1,\"categoryCode\":\"FLEX\",\"orderNumber\":\"FLX-1\",\"schoolName\":\"School\",\"itemLabel\":\"Flex\",\"status\":\"PLACED\",\"completionDate\":null,\"timeZone\":\"Asia/Kolkata\",\"recipients\":[{\"key\":\"SCHOOL\",\"role\":\"SCHOOL\",\"userId\":null,\"identityEligible\":true}]}";}
    OperationsAutomationPolicyClient client(String response)throws Exception{
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);server.createContext("/",exchange->{String reply=response;if(exchange.getRequestURI().getPath().equals("/metadata")){identities.incrementAndGet();reply="signed-local-policy-token";}else{path=exchange.getRequestMethod()+" "+exchange.getRequestURI();body=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);authorization=exchange.getRequestHeaders().getFirst("Authorization");}var bytes=reply.getBytes(StandardCharsets.UTF_8);try{exchange.sendResponseHeaders(200,bytes.length);exchange.getResponseBody().write(bytes);}finally{exchange.close();}});server.start();String base="http://127.0.0.1:"+server.getAddress().getPort();return new OperationsAutomationPolicyClient(base,"always",URI.create(base+"/metadata"),Clock.systemUTC(),Duration.ofSeconds(2));
    }
    @AfterEach void close(){if(server!=null)server.stop(0);TransactionSynchronizationManager.setActualTransactionActive(false);}
    @Test void postsExactOccurrenceScopeWithCachedMachineIdentity()throws Exception{var client=client(policy());assertTrue(client.resolve(event()).recipients().getFirst().identityEligible());client.resolve(event());assertEquals("POST /api/v1/internal/order-workflows/ORDER-1/automation-policy",path);assertTrue(body.contains("\"schoolId\":1"));assertTrue(body.contains("\"eventType\":\"OPERATIONS_IMAGE_UPLOADED\""));assertTrue(body.contains("2026-12-15T06:00:00Z"));assertEquals("Bearer signed-local-policy-token",authorization);assertEquals(1,identities.get());}
    @Test void wrongSchoolAndCategoryFailClosed()throws Exception{var client=client(policy().replace("\"schoolId\":1","\"schoolId\":2"));assertThrows(IllegalStateException.class,()->client.resolve(event()));}
    @Test void malformedAndDuplicateKeysAreNotCurrentEligibilityEvidence()throws Exception{var client=client(policy().replace("\"status\":\"PLACED\"","\"status\":\"SUPPRESSED\",\"status\":\"PLACED\""));assertThrows(IllegalStateException.class,()->client.resolve(event()));}
    @Test void policyHttpCannotRunInsideSqlTransaction()throws Exception{var client=client(policy());TransactionSynchronizationManager.setActualTransactionActive(true);assertThrows(IllegalStateException.class,()->client.resolve(event()));assertEquals(0,identities.get());assertNull(path);}
}
