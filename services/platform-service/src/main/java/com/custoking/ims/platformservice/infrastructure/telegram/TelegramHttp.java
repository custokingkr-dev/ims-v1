package com.custoking.ims.platformservice.infrastructure.telegram;

import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.io.ByteArrayOutputStream;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.*;

/** No HTTP instrumentation, URI logging, redirects or retries; provider URLs contain credentials. */
final class TelegramHttp {
    static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    record Reply(int status,JsonNode body) { }
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build();
    private final Semaphore capacity=new Semaphore(2);
    Reply exchange(HttpRequest request,Duration deadline) {
        var reply=bytes(request,deadline);
        try {return new Reply(reply.statusCode(),JSON.readTree(reply.body()));}
        catch(RuntimeException malformed) {throw new TelegramBotClient.Failure("PROVIDER_UNAVAILABLE");}
    }
    HttpResponse<byte[]> bytes(HttpRequest request,Duration deadline) {
        if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Provider HTTP must run outside SQL transactions");
        if(!capacity.tryAcquire()) throw new TelegramBotClient.Failure("TRANSPORT_CAPACITY");
        CompletableFuture<HttpResponse<byte[]>> pending=null;
        try {
            pending=http.sendAsync(request,ignored->new Body());
            var response=pending.get(deadline.toMillis(),TimeUnit.MILLISECONDS);
            return response;
        } catch(InterruptedException interrupted) {Thread.currentThread().interrupt();throw new TelegramBotClient.Failure("PROVIDER_UNAVAILABLE");}
        catch(Exception unavailable) {throw new TelegramBotClient.Failure("PROVIDER_UNAVAILABLE");}
        finally {if(pending!=null&&!pending.isDone()) pending.cancel(true);capacity.release();}
    }
    private static final class Body implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> result=new CompletableFuture<>();
        private final ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        private Flow.Subscription subscription;
        public CompletionStage<byte[]> getBody() {return result;}
        public void onSubscribe(Flow.Subscription value) {subscription=value;value.request(1);}
        public void onNext(List<ByteBuffer> buffers) {
            for(var buffer:buffers) {
                if(bytes.size()+buffer.remaining()>262144) {subscription.cancel();result.completeExceptionally(new IllegalStateException("Response exceeds limit"));return;}
                var part=new byte[buffer.remaining()];buffer.get(part);bytes.writeBytes(part);
            }
            subscription.request(1);
        }
        public void onError(Throwable error) {result.completeExceptionally(error);}
        public void onComplete() {result.complete(bytes.toByteArray());}
    }
}
