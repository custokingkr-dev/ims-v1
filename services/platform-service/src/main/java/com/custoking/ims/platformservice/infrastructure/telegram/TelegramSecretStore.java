package com.custoking.ims.platformservice.infrastructure.telegram;

import com.google.auth.oauth2.GoogleCredentials;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.function.Supplier;
import java.util.zip.CRC32C;

/** Only add/access on one preprovisioned secret. No credential, response or cause is logged. */
@Component
public class TelegramSecretStore {
    private final String secret;
    private final URI origin;
    private final Supplier<String> accessToken;
    private final TelegramHttp http=new TelegramHttp();
    private static final Duration DEADLINE=Duration.ofSeconds(8);
    private GoogleCredentials credentials;
    @Autowired public TelegramSecretStore(@Value("${telegram.managed-secret:}") String secret) {
        this(secret,URI.create("https://secretmanager.googleapis.com"),null);
    }
    TelegramSecretStore(String secret,URI origin,Supplier<String> accessToken) {
        this.secret=secret==null?"":secret.trim();this.origin=origin;this.accessToken=accessToken==null?this::token:accessToken;
        if(!this.secret.isEmpty()&&!this.secret.matches("projects/[0-9]{6,20}/secrets/[A-Za-z0-9_-]{1,255}"))throw new IllegalArgumentException("Telegram managed secret requires its canonical numeric project resource");
        if(available()&&!System.getProperty("jdk.httpclient.HttpClient.log","").isBlank())throw new IllegalStateException("Disable HTTP wire logging before configuring Telegram");
    }
    public boolean available(){return !secret.isEmpty();}
    public boolean owns(String version){return available()&&version!=null&&version.startsWith(secret+"/versions/")&&version.substring((secret+"/versions/").length()).matches("[1-9][0-9]{0,18}");}
    private synchronized String token(){
        try {
            if(credentials==null)credentials=GoogleCredentials.getApplicationDefault().createScoped("https://www.googleapis.com/auth/cloud-platform");
            credentials.refreshIfExpired();var token=credentials.getAccessToken();
            if(token==null||token.getTokenValue()==null)throw new IllegalStateException();return token.getTokenValue();
        }catch(Exception unavailable){throw failure();}
    }
    public String add(TelegramConfiguration candidate){
        outsideSql();
        if(!available()||!candidate.configured())throw failure();
        byte[] data=candidate.token().getBytes(StandardCharsets.UTF_8);var crc=new CRC32C();crc.update(data);
        try {
            var body=TelegramHttp.JSON.writeValueAsBytes(Map.of("payload",Map.of("data",Base64.getEncoder().encodeToString(data),"dataCrc32c",Long.toString(crc.getValue()))));
            var request=HttpRequest.newBuilder(origin.resolve("/v1/"+secret+":addVersion")).timeout(DEADLINE).header("Authorization","Bearer "+accessToken.get())
                    .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
            var reply=http.exchange(request,DEADLINE);String name=reply.body().path("name").asText("");
            if(reply.status()!=200||!owns(name)||!"ENABLED".equals(reply.body().path("state").asText()))throw failure();return name;
        }catch(RuntimeException unavailable){throw failure();}finally{Arrays.fill(data,(byte)0);}
    }
    public TelegramConfiguration access(String version,boolean admission){
        outsideSql();
        if(!owns(version))throw failure();
        try {
            var request=HttpRequest.newBuilder(origin.resolve("/v1/"+version+":access")).timeout(DEADLINE).header("Authorization","Bearer "+accessToken.get()).GET().build();
            var reply=http.exchange(request,DEADLINE);var payload=reply.body().path("payload");
            if(reply.status()!=200||!version.equals(reply.body().path("name").asText())||!payload.path("data").isString()||!payload.has("dataCrc32c"))throw failure();
            byte[] data=Base64.getDecoder().decode(payload.path("data").asText());
            try {
                if(data.length>512)throw failure();var crc=new CRC32C();crc.update(data);
                if(!Long.toString(crc.getValue()).equals(payload.path("dataCrc32c").asText()))throw failure();
                var value=new TelegramConfiguration(new String(data,StandardCharsets.UTF_8),admission);if(!value.configured())throw failure();return value;
            }finally{Arrays.fill(data,(byte)0);}
        }catch(RuntimeException unavailable){throw failure();}
    }
    private static TelegramBotClient.Failure failure(){return new TelegramBotClient.Failure("SECURE_BOT_SETUP_UNAVAILABLE");}
    private static void outsideSql(){if(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Secret access must run outside SQL transactions");}
    @Override public String toString(){return "TelegramSecretStore[configured="+available()+"]";}
}
