package com.custoking.ims.platformservice.infrastructure.telegram;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.CRC32C;
import static org.junit.jupiter.api.Assertions.*;

class TelegramSecretStoreTest {
    static final String SECRET="projects/1087017280590/secrets/telegram-bot-dev",VERSION=SECRET+"/versions/7",TOKEN="123456:"+"a".repeat(35);
    HttpServer server;TelegramSecretStore secrets;String response;int status=200;List<String> paths=new ArrayList<>();String sent;AtomicInteger auth=new AtomicInteger();
    @BeforeEach void setup()throws Exception{
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{paths.add(exchange.getRequestURI().toString());sent=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);assertEquals("Bearer fixture-access",exchange.getRequestHeaders().getFirst("Authorization"));byte[] bytes=response.getBytes(StandardCharsets.UTF_8);exchange.sendResponseHeaders(status,bytes.length);exchange.getResponseBody().write(bytes);exchange.close();});server.start();
        secrets=new TelegramSecretStore(SECRET,URI.create("http://127.0.0.1:"+server.getAddress().getPort()),()->{auth.incrementAndGet();return "fixture-access";});
    }
    @AfterEach void stop(){server.stop(0);TransactionSynchronizationManager.setActualTransactionActive(false);}
    @Test void addsOnlyToDedicatedSecretAndAccessesExactNumericVersionWithChecksum(){
        var candidate=new TelegramConfiguration(TOKEN,false);response="{\"name\":\""+VERSION+"\",\"state\":\"ENABLED\"}";
        assertEquals(VERSION,secrets.add(candidate));assertEquals("/v1/"+SECRET+":addVersion",paths.getFirst());assertTrue(sent.contains(Base64.getEncoder().encodeToString(TOKEN.getBytes(StandardCharsets.UTF_8))));
        var crc=new CRC32C();crc.update(TOKEN.getBytes(StandardCharsets.UTF_8));
        response="{\"name\":\""+VERSION+"\",\"payload\":{\"data\":\""+Base64.getEncoder().encodeToString(TOKEN.getBytes(StandardCharsets.UTF_8))+"\",\"dataCrc32c\":\""+crc.getValue()+"\"}}";
        var restored=secrets.access(VERSION,true);assertEquals(candidate.fingerprint(),restored.fingerprint());assertTrue(restored.liveAdmission());assertEquals("/v1/"+VERSION+":access",paths.get(1));assertFalse(restored.toString().contains(TOKEN));
    }
    @Test void rejectsLatestForeignVersionsAndSqlBeforeAnyCredentialOrNetworkCall(){
        for(String ref:List.of(SECRET+"/versions/latest","projects/other-project/secrets/other/versions/7"))assertThrows(TelegramBotClient.Failure.class,()->secrets.access(ref,false));
        TransactionSynchronizationManager.setActualTransactionActive(true);assertThrows(IllegalStateException.class,()->secrets.access(VERSION,false));assertThrows(IllegalStateException.class,()->secrets.add(new TelegramConfiguration(TOKEN,false)));
        assertEquals(0,auth.get());assertTrue(paths.isEmpty());
    }
    @Test void malformedChecksumAndProviderErrorsAreSanitized(){
        response="{\"name\":\""+VERSION+"\",\"payload\":{\"data\":\""+Base64.getEncoder().encodeToString(TOKEN.getBytes(StandardCharsets.UTF_8))+"\",\"dataCrc32c\":\"0\"}}";
        assertEquals("SECURE_BOT_SETUP_UNAVAILABLE",assertThrows(TelegramBotClient.Failure.class,()->secrets.access(VERSION,false)).getMessage());
        status=403;response="{\"error\":\""+TOKEN+"\"}";var failure=assertThrows(TelegramBotClient.Failure.class,()->secrets.add(new TelegramConfiguration(TOKEN,false)));assertFalse(failure.toString().contains(TOKEN));assertNull(failure.getCause());
    }
    @Test void managedSetupRejectsJdkWireLogging(){
        String previous=System.getProperty("jdk.httpclient.HttpClient.log");try{System.setProperty("jdk.httpclient.HttpClient.log","all");assertThrows(IllegalStateException.class,()->new TelegramSecretStore(SECRET));}finally{if(previous==null)System.clearProperty("jdk.httpclient.HttpClient.log");else System.setProperty("jdk.httpclient.HttpClient.log",previous);}
    }
}
