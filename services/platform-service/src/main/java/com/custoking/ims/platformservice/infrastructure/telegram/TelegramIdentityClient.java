package com.custoking.ims.platformservice.infrastructure.telegram;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.net.*;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

/** Current sender authority from Identity, authenticated with the Platform runtime's signed ID token. */
@Component
public class TelegramIdentityClient {
    private static final URI METADATA=URI.create("http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/identity");
    private final TelegramHttp http=new TelegramHttp();
    private final URI base,metadata;
    private final String auth;
    private final boolean configured;
    private final Clock clock;
    private final Duration deadline;
    private volatile Cached cached;
    private record Cached(String token,Instant expiresAt) { @Override public String toString(){return "CachedIdentity[redacted]";} }
    @Autowired public TelegramIdentityClient(@Value("${identity.base-url:}") String base,@Value("${identity.cloud-run-auth:auto}") String auth) {
        this(base,auth,METADATA,Clock.systemUTC(),Duration.ofSeconds(5));
    }
    TelegramIdentityClient(String base,String auth,URI metadata,Clock clock,Duration deadline) {
        String value=base==null?"":base.trim().replaceAll("/+$","");configured=!value.isBlank();this.base=URI.create(configured?value:"http://localhost");
        if(!Set.of("http","https").contains(this.base.getScheme())||this.base.getHost()==null||this.base.getRawUserInfo()!=null||this.base.getRawQuery()!=null||this.base.getRawFragment()!=null||!this.base.getPath().isEmpty())
            throw new IllegalArgumentException("Invalid Identity origin");
        this.auth=auth==null?"auto":auth;if(!Set.of("auto","always","never").contains(this.auth))throw new IllegalArgumentException("Invalid Identity authentication mode");
        this.metadata=metadata;this.clock=clock;this.deadline=deadline;
    }
    public boolean allowed(long userId,String role,String permission) {
        if(!configured||userId<=0||!Set.of("OPERATIONS","OPERATOR_SUPERADMIN").contains(role==null?"":role)
                ||!Set.of("telegram:read","telegram:send","telegram:manage").contains(permission==null?"":permission)) throw new TelegramBotClient.Failure("AUTHORITY_UNAVAILABLE");
        try {
            var request=HttpRequest.newBuilder(base.resolve("/api/v1/internal/operator-directory/telegram-authority")).timeout(deadline)
                    .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofByteArray(TelegramHttp.JSON.writeValueAsBytes(Map.of("userId",userId,"role",role,"permission",permission))));
            if(!auth.equals("never")&&(auth.equals("always")||base.getHost().endsWith(".run.app")))request.header("Authorization","Bearer "+identity());
            var reply=http.exchange(request.build(),deadline);var body=reply.body();
            if(reply.status()!=200||!body.isObject()||!body.path("userId").isIntegralNumber()||body.path("userId").asLong()!=userId
                    ||!role.equals(body.path("role").asText())||!permission.equals(body.path("permission").asText())||!body.path("allowed").isBoolean())
                throw new TelegramBotClient.Failure("AUTHORITY_UNAVAILABLE");
            return body.path("allowed").asBoolean();
        }catch(TelegramBotClient.Failure unavailable) {throw new TelegramBotClient.Failure("AUTHORITY_UNAVAILABLE");}
    }
    private synchronized String identity() {
        if(cached!=null&&clock.instant().isBefore(cached.expiresAt()))return cached.token();
        var uri=URI.create(metadata+"?audience="+URLEncoder.encode(base.toString(),StandardCharsets.UTF_8)+"&format=full");
        var reply=http.bytes(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(2)).header("Metadata-Flavor","Google").GET().build(),Duration.ofSeconds(2));
        if(reply.statusCode()!=200||reply.body().length>16384)throw new TelegramBotClient.Failure("AUTHORITY_UNAVAILABLE");
        String token=new String(reply.body(),StandardCharsets.UTF_8).trim();if(!token.matches("[A-Za-z0-9._-]{1,16384}"))throw new TelegramBotClient.Failure("AUTHORITY_UNAVAILABLE");
        cached=new Cached(token,clock.instant().plus(Duration.ofMinutes(45)));return token;
    }
}
