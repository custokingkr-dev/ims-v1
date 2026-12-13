package com.custoking.ims.platformservice.infrastructure.telegram;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class TelegramBotClientTest {
    HttpServer server;
    String token;
    String reply;
    int status;
    AtomicInteger calls;
    Map<String,Object> payload;
    TelegramBotClient client;
    @BeforeEach void start() throws Exception {
        token="123456:"+UUID.randomUUID().toString().replace("-","");
        reply="{\"ok\":true,\"result\":{\"message_id\":17,\"from\":{\"id\":123456,\"is_bot\":true},\"chat\":{\"id\":-100123}}}";
        status=200;calls=new AtomicInteger();
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{
            calls.incrementAndGet();
            assertTrue(exchange.getRequestURI().getPath().startsWith("/bot"+token+"/"));
            assertEquals("POST",exchange.getRequestMethod());
            payload=JsonMapper.builder().build().readValue(exchange.getRequestBody().readAllBytes(),Map.class);
            byte[] body=reply.getBytes(StandardCharsets.UTF_8);exchange.sendResponseHeaders(status,body.length);
            exchange.getResponseBody().write(body);exchange.close();
        });server.start();
        client=new TelegramBotClient(new TelegramConfiguration(token,true),URI.create("http://127.0.0.1:"+server.getAddress().getPort()),Duration.ofSeconds(2));
    }
    @AfterEach void stop() {TransactionSynchronizationManager.setActualTransactionActive(false);server.stop(0);}
    @Test void acceptanceRequiresTheExactChatAndBotAndUsesPlainText() {
        var result=client.send("-100123","Order <ready> & waiting",123456);
        assertEquals("ACCEPTED",result.kind());assertEquals("17",result.messageId());
        assertEquals("-100123",payload.get("chat_id"));assertEquals("Order <ready> & waiting",payload.get("text"));
        assertFalse(payload.containsKey("parse_mode"));assertEquals(1,calls.get());
    }
    @Test void acceptanceForAnotherChatOrBotIsUnknownAndNeverRetried() {
        reply=reply.replace("-100123","-100999");assertEquals("UNKNOWN",client.send("-100123","Hello",123456).kind());
        reply=reply.replace("-100999","-100123").replace("123456,","999999,");
        assertEquals("UNKNOWN",client.send("-100123","Hello",123456).kind());assertEquals(2,calls.get());
    }
    @Test void explicitRateLimitHasBoundedRetryAfterAndOnePost() {
        status=429;reply="{\"ok\":false,\"error_code\":429,\"parameters\":{\"retry_after\":37}}";
        var r=client.send("-100123","Hello",123456);assertEquals("RATE_LIMIT",r.kind());assertEquals(37,r.retryAfterSeconds());assertEquals(1,calls.get());
    }
    @Test void knownAuthAndDestinationRejectionsStaySeparate() {
        status=401;reply="{\"ok\":false,\"error_code\":401,\"description\":\"secret "+token+"\"}";
        var r=client.send("-100123","Hello",123456);assertEquals("REJECTED",r.kind());assertEquals("BOT_UNAUTHORIZED",r.reason());assertFalse(r.toString().contains(token));
        status=403;reply="{\"ok\":false,\"error_code\":403}";assertEquals("DESTINATION_REJECTED",client.send("-100123","Hello",123456).reason());
    }
    @Test void serverErrorsMalformedDuplicateAndContradictoryRepliesAreUnknown() {
        status=503;assertEquals("UNKNOWN",client.send("-100123","Hello",123456).kind());
        status=200;reply="not json";assertEquals("UNKNOWN",client.send("-100123","Hello",123456).kind());
        reply="{\"ok\":true,\"ok\":false}";assertEquals("UNKNOWN",client.send("-100123","Hello",123456).kind());
        reply="{\"ok\":true,\"error_code\":429,\"result\":{}}";assertEquals("UNKNOWN",client.send("-100123","Hello",123456).kind());assertEquals(4,calls.get());
    }
    @Test void redirectIsNotFollowedAndOversizedReplyCannotBeAccepted() {
        status=302;assertEquals("UNKNOWN",client.send("-100123","Hello",123456).kind());assertEquals(1,calls.get());
        status=200;reply=" ".repeat(270000);assertEquals("UNKNOWN",client.send("-100123","Hello",123456).kind());assertEquals(2,calls.get());
    }
    @Test void missingTokenOrAdmissionAndInvalidInputNeverReachTheProvider() {
        var disabled=new TelegramBotClient(new TelegramConfiguration(token,false),URI.create("http://127.0.0.1:"+server.getAddress().getPort()),Duration.ofSeconds(1));
        assertEquals("REJECTED",disabled.send("-100123","Hello",123456).kind());
        assertEquals("REJECTED",client.send("@unregistered","Hello",123456).kind());
        assertEquals("REJECTED",client.send("-100123","x".repeat(4097),123456).kind());assertEquals(0,calls.get());
        assertFalse(new TelegramConfiguration(token,true).toString().contains(token));
    }
    @Test void botIdentityUsesCurrentBotFullInfoAndMissingUsernameIsRejected() {
        reply="{\"ok\":true,\"result\":{\"id\":123456,\"is_bot\":true,\"first_name\":\"Custoking\",\"username\":\"CustokingOpsBot\"}}";
        var bot=client.identity();assertEquals(123456,bot.id());assertEquals("CustokingOpsBot",bot.username());
        reply="{\"ok\":true,\"result\":{\"id\":123456,\"is_bot\":true}}";
        var error=assertThrows(TelegramBotClient.Failure.class,client::identity);assertFalse(error.toString().contains(token));
    }
    @Test void pollingUsesAPositiveBoundedTimeoutAndExplicitAllowedUpdates() {
        reply="{\"ok\":true,\"result\":[{\"update_id\":42,\"message\":{\"text\":\"/start\"}}]}";
        var updates=client.updates(41);assertEquals(1,updates.size());assertEquals(42,updates.getFirst().path("update_id").asLong());
        assertEquals(41,payload.get("offset"));assertEquals(1,payload.get("timeout"));assertEquals(10,payload.get("limit"));
        assertEquals(List.of("message","my_chat_member"),payload.get("allowed_updates"));
    }
    @Test void webhookAndGroupAdminChecksCannotBeSkipped() {
        reply="{\"ok\":true,\"result\":{\"url\":\"https://example.invalid/other\"}}";assertFalse(client.hasNoWebhook());
        reply="{\"ok\":true,\"result\":{\"url\":\"\"}}";assertTrue(client.hasNoWebhook());
        reply="{\"ok\":true,\"result\":[{\"status\":\"administrator\",\"user\":{\"id\":77,\"is_bot\":false}}]}";assertTrue(client.isGroupAdmin("-100123",77));
        reply="{\"ok\":true,\"result\":[]}";assertFalse(client.isGroupAdmin("-100123",77));
    }
    @Test void providerHttpNeverRunsInsideSqlTransactions() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        assertThrows(IllegalStateException.class,client::identity);assertEquals(0,calls.get());
    }
    @Test void groupAdminVerificationUsesTheAdministratorListWithoutPromotingTheBot(){
        reply="{\"ok\":true,\"result\":[{\"status\":\"administrator\",\"user\":{\"id\":77,\"is_bot\":false}}]}";
        assertTrue(client.isGroupAdmin("-100123",77));assertEquals(Map.of("chat_id","-100123"),payload);
        assertFalse(client.isGroupAdmin("-100123",78));
    }
    @Test void acceptedSenderMustHaveExactJsonTypes(){
        reply="{\"ok\":true,\"result\":{\"message_id\":17,\"from\":{\"id\":\"123456\",\"is_bot\":true},\"chat\":{\"id\":-100123}}}";
        assertEquals("UNKNOWN",client.send("-100123","Hello",123456).kind());
        reply="{\"ok\":true,\"result\":{\"message_id\":17,\"from\":{\"id\":123456,\"is_bot\":\"true\"},\"chat\":{\"id\":-100123}}}";
        assertEquals("UNKNOWN",client.send("-100123","Hello",123456).kind());
    }
}
