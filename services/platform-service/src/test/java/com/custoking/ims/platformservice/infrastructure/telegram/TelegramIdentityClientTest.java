package com.custoking.ims.platformservice.infrastructure.telegram;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class TelegramIdentityClientTest {
    HttpServer server;
    String reply="{\"userId\":77,\"role\":\"OPERATIONS\",\"permission\":\"telegram:send\",\"allowed\":true}";
    int status=200;
    AtomicInteger tokens=new AtomicInteger();
    String path,authorization,metadataQuery;
    Set<String> headers;
    @BeforeEach void start() throws Exception {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{
            String body=reply;int code=status;
            if(exchange.getRequestURI().getPath().equals("/metadata")){tokens.incrementAndGet();metadataQuery=exchange.getRequestURI().getQuery();body="signed-local-token";code=200;}
            else {path=exchange.getRequestMethod()+" "+exchange.getRequestURI().getPath();authorization=exchange.getRequestHeaders().getFirst("Authorization");headers=Set.copyOf(exchange.getRequestHeaders().keySet());}
            byte[] bytes=body.getBytes(StandardCharsets.UTF_8);exchange.sendResponseHeaders(code,bytes.length);exchange.getResponseBody().write(bytes);exchange.close();
        });server.start();
    }
    @AfterEach void stop(){server.stop(0);}
    TelegramIdentityClient client(){String base="http://127.0.0.1:"+server.getAddress().getPort();return new TelegramIdentityClient(base,"always",URI.create(base+"/metadata"),Clock.systemUTC(),Duration.ofSeconds(2));}
    @Test void usesTheExactPlatformMachineCapabilityAndCachesItsBoundAudience() {
        var client=client();assertTrue(client.allowed(77,"OPERATIONS","telegram:send"));assertTrue(client.allowed(77,"OPERATIONS","telegram:send"));
        assertEquals("POST /api/v1/internal/operator-directory/telegram-authority",path);assertEquals("Bearer signed-local-token",authorization);
        assertEquals(1,tokens.get());assertTrue(metadataQuery.contains("audience="));assertTrue(metadataQuery.contains("format=full"));
        assertTrue(headers.stream().noneMatch(h->h.toLowerCase().startsWith("x-authenticated-")||h.toLowerCase().endsWith("-service-token")));
    }
    @Test void currentDenialIsNotMistakenForUnavailableAuthority() {
        reply=reply.replace("true","false");assertFalse(client().allowed(77,"OPERATIONS","telegram:send"));
    }
    @Test void missingMismatchedDuplicateAndUnavailableEvidenceCannotAuthorize() {
        var client=client();
        reply=reply.replace("77","78");assertThrows(TelegramBotClient.Failure.class,()->client.allowed(77,"OPERATIONS","telegram:send"));
        reply="{\"userId\":77,\"role\":\"OPERATIONS\",\"permission\":\"telegram:send\",\"allowed\":true,\"allowed\":false}";
        assertThrows(TelegramBotClient.Failure.class,()->client.allowed(77,"OPERATIONS","telegram:send"));
        reply="{}";assertThrows(TelegramBotClient.Failure.class,()->client.allowed(77,"OPERATIONS","telegram:send"));
        status=503;assertThrows(TelegramBotClient.Failure.class,()->client.allowed(77,"OPERATIONS","telegram:send"));
    }
}
