package com.custoking.ims.platformservice.infrastructure.telegram;

import com.custoking.ims.platformservice.application.telegram.TelegramAutomation.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import java.io.ByteArrayOutputStream;
import java.net.*;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** Dedicated Platform identity and current owner policy; no user context or generic guardian token. */
@Component
public class OperationsAutomationPolicyClient {
    private static final URI METADATA=URI.create("http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/identity");
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build();
    private final URI base,metadata;
    private final String authMode;
    private final boolean configured;
    private final Clock clock;
    private final Duration deadline;
    private final Semaphore capacity=new Semaphore(2);
    private volatile Cached cached;
    private record Cached(String token,Instant expiresAt) { }
    @Autowired public OperationsAutomationPolicyClient(@Value("${operations.base-url:}") String base,@Value("${operations.cloud-run-auth:auto}") String authMode) {
        this(base,authMode,METADATA,Clock.systemUTC(),Duration.ofSeconds(5));
    }
    OperationsAutomationPolicyClient(String base,String authMode,URI metadata,Clock clock,Duration deadline) {
        String value=base==null?"":base.trim().replaceAll("/+$","");configured=!value.isBlank();this.base=URI.create(configured?value:"http://localhost");
        if(!Set.of("http","https").contains(this.base.getScheme()) || this.base.getHost()==null || this.base.getRawUserInfo()!=null
                || this.base.getRawQuery()!=null || this.base.getRawFragment()!=null || !this.base.getPath().isEmpty()) throw new IllegalArgumentException("Invalid Operations origin");
        this.authMode=authMode==null?"auto":authMode;if(!Set.of("auto","always","never").contains(this.authMode)) throw new IllegalArgumentException("Invalid peer identity mode");
        this.metadata=metadata;this.clock=clock;this.deadline=deadline;
    }
    public Policy resolve(Event event) {
        if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Policy HTTP must run outside SQL transactions");
        if(!configured || event==null || event.eventId()==null || event.orderId()==null || !event.orderId().matches("[A-Za-z0-9_-]{1,255}")) throw new IllegalStateException("Operations policy unavailable");
        if(!capacity.tryAcquire()) throw new IllegalStateException("Operations policy capacity unavailable");
        try {
            URI endpoint=base.resolve("/api/v1/internal/order-workflows/"+event.orderId()+"/automation-policy");
            var request=HttpRequest.newBuilder(endpoint).timeout(deadline).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(Map.of("occurredAt",event.occurredAt().toString(),"eventType",event.eventType(),"schoolId",event.schoolId()))));
            if(!"never".equals(authMode) && ("always".equals(authMode) || base.getHost().endsWith(".run.app"))) request.header("Authorization","Bearer "+identity());
            var response=send(request.build(),2*1024*1024,deadline);
            if(response.statusCode()!=200) throw new IllegalStateException("Operations policy unavailable");
            Policy policy=JSON.readValue(response.body(),Policy.class);
            if(policy==null || !event.orderId().equals(policy.orderId()) || event.schoolId()!=policy.schoolId()
                    || policy.status()==null || !event.categoryCode().equals(policy.categoryCode()) || policy.recipients()==null || policy.recipients().size()>202)
                throw new IllegalStateException("Operations policy scope mismatch");
            Set<String> keys=new HashSet<>();
            for(Recipient recipient:policy.recipients()) {
                if(recipient==null || recipient.key()==null || recipient.key().length()>80 || !keys.add(recipient.key()) || recipient.role()==null
                        || !Set.of("SCHOOL","OPERATOR","OPERATOR_SUPERADMIN").contains(recipient.role()))
                    throw new IllegalStateException("Invalid operational recipient");
            }
            return policy;
        } catch(InterruptedException interrupted) {Thread.currentThread().interrupt();throw new IllegalStateException("Operations policy interrupted");}
        catch(Exception unavailable) {throw new IllegalStateException("Operations policy unavailable");}
        finally {capacity.release();}
    }
    private synchronized String identity() throws Exception {
        if(cached!=null && clock.instant().isBefore(cached.expiresAt())) return cached.token();
        URI endpoint=URI.create(metadata+"?audience="+URLEncoder.encode(base.toString(),StandardCharsets.UTF_8)+"&format=full");
        var response=send(HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(2)).header("Metadata-Flavor","Google").GET().build(),16384,Duration.ofSeconds(2));
        String token=new String(response.body(),StandardCharsets.UTF_8).trim();
        if(response.statusCode()!=200 || !token.matches("[A-Za-z0-9._-]{1,16384}")) throw new IllegalStateException("Peer identity unavailable");
        cached=new Cached(token,clock.instant().plus(Duration.ofMinutes(45)));return token;
    }
    private HttpResponse<byte[]> send(HttpRequest request,int limit,Duration timeout) throws Exception {
        CompletableFuture<HttpResponse<byte[]>> pending=http.sendAsync(request,ignored->new BoundedBody(limit));
        try {return pending.get(timeout.toMillis(),TimeUnit.MILLISECONDS);}
        finally {if(!pending.isDone()) pending.cancel(true);}
    }
    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        final CompletableFuture<byte[]> result=new CompletableFuture<>();final ByteArrayOutputStream bytes=new ByteArrayOutputStream();final int limit;
        Flow.Subscription subscription;
        BoundedBody(int limit) {this.limit=limit;}
        public CompletionStage<byte[]> getBody() {return result;}
        public void onSubscribe(Flow.Subscription value) {subscription=value;value.request(1);}
        public void onNext(List<ByteBuffer> buffers) {
            for(ByteBuffer buffer:buffers) {
                if(bytes.size()+buffer.remaining()>limit) {subscription.cancel();result.completeExceptionally(new IllegalStateException("Peer response exceeds limit"));return;}
                byte[] part=new byte[buffer.remaining()];buffer.get(part);bytes.writeBytes(part);
            }subscription.request(1);
        }
        public void onError(Throwable error) {result.completeExceptionally(error);}
        public void onComplete() {result.complete(bytes.toByteArray());}
    }
}
