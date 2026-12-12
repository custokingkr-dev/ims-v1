package com.custoking.ims.platformservice.infrastructure.whatsapp;

import com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.time.*;
import java.time.format.TextStyle;
import java.util.*;
import java.util.concurrent.*;

/** Fixed Graph host, one bounded POST, and no transport retries after an uncertain result. */
@Component
public class MetaWhatsappClient {
    private static final URI GRAPH=URI.create("https://graph.facebook.com");
    private static final Set<Integer> CONFIGURATION_REJECTIONS=Set.of(0,3,10,100,190,200,131005,131008,131009,131021,131031,131042,131045,131047,131048,131050,
            132000,132001,132005,132007,132012,132015,132016);
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final MetaWhatsappConfiguration configuration;
    private final URI origin;
    private final Duration deadline;
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build();
    private final Semaphore capacity=new Semaphore(2);
    @Autowired public MetaWhatsappClient(MetaWhatsappConfiguration configuration) {this(configuration,GRAPH,Duration.ofSeconds(8));}
    /** Package-only local fixture injection; production has no origin or timeout property from requests. */
    MetaWhatsappClient(MetaWhatsappConfiguration configuration,URI origin,Duration deadline) {this.configuration=configuration;this.origin=origin;this.deadline=deadline;}
    static URI productionUri(MetaWhatsappConfiguration configuration) {return GRAPH.resolve("/"+configuration.version()+"/"+configuration.senderId()+"/messages");}
    public Outcome submit(Attempt attempt,DateAlertEvent event,DateAlertPolicy policy) {
        if(!configuration.ready()) return new Outcome("REJECTED",null,"CONFIGURATION_DISABLED");
        if(!configuration.accountId().equals(attempt.accountId()) || !configuration.senderId().equals(attempt.senderId())) return new Outcome("REJECTED",null,"CONFIGURATION_CHANGED");
        if(!capacity.tryAcquire()) return new Outcome("REJECTED",null,"TRANSPORT_CAPACITY");
        CompletableFuture<HttpResponse<byte[]>> pending=null;
        try {
            if(!event.eventId().equals(attempt.eventId()) || !event.eventId().equals(policy.eventId()) || !event.orderId().equals(policy.orderId())
                    || event.schoolId()!=policy.schoolId() || !attempt.phone().matches("\\+[1-9][0-9]{7,14}")) return new Outcome("REJECTED",null,"INVALID_SUBMISSION_BINDING");
            List<String> values=List.of(text(policy.orderNumber(),event.orderId()),text(policy.schoolName(),"School #"+event.schoolId()),
                    text(event.stepTitle(),"Workflow"),date(event.oldDate()),date(event.newDate()),text(policy.actorName(),"Staff #"+event.actorId()));
            var parameters=values.stream().map(value->Map.of("type","text","text",value)).toList();
            var template=Map.of("name",configuration.template(),"language",Map.of("code",configuration.language()),
                    "components",List.of(Map.of("type","body","parameters",parameters)));
            var payload=Map.of("messaging_product","whatsapp","recipient_type","individual","to",attempt.phone().substring(1),
                    "type","template","template",template,"biz_opaque_callback_data",attempt.attemptId().toString());
            URI endpoint=origin.resolve("/"+configuration.version()+"/"+configuration.senderId()+"/messages");
            HttpRequest request=HttpRequest.newBuilder(endpoint).timeout(deadline).header("Content-Type","application/json")
                    .header("Authorization","Bearer "+configuration.accessToken()).POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(payload))).build();
            pending=client.sendAsync(request,ignored->new BoundedBody());
            HttpResponse<byte[]> response=pending.get(deadline.toMillis(),TimeUnit.MILLISECONDS);
            var body=JSON.readTree(response.body());
            if(response.statusCode()>=500) return new Outcome("UNKNOWN",null,"PROVIDER_SERVER_ERROR");
            if(!body.isObject() || body.has("error") && body.has("messages")
                    || body.has("messaging_product") && !"whatsapp".equals(body.path("messaging_product").asText()))
                return new Outcome("UNKNOWN",null,"CONTRADICTORY_PROVIDER_RESPONSE");
            if(response.statusCode()>=200 && response.statusCode()<300) {
                var contacts=body.path("contacts");
                if(body.has("contacts") && (!contacts.isArray() || contacts.size()!=1 || !attempt.phone().substring(1).equals(contacts.get(0).path("wa_id").asText())))
                    return new Outcome("UNKNOWN",null,"ACCEPTANCE_DESTINATION_MISMATCH");
                var messages=body.path("messages");String id=messages.isArray() && messages.size()==1?messages.get(0).path("id").asText(""):"";
                if(!id.matches("[A-Za-z0-9._:=+/-]{1,512}")) return new Outcome("UNKNOWN",null,"INVALID_ACCEPTANCE_RESPONSE");
                return new Outcome("ACCEPTED",id,"PROVIDER_ACCEPTED");
            }
            var error=body.path("error");
            if((response.statusCode()==400 || response.statusCode()==429) && error.isObject() && error.path("code").isIntegralNumber()) {
                int code=error.path("code").asInt();
                if(code==130429 || code==131056) return new Outcome("RATE_LIMIT",null,"RATE_LIMIT");
                return CONFIGURATION_REJECTIONS.contains(code)?new Outcome("REJECTED",null,"PROVIDER_CONFIGURATION_REJECTED")
                        :new Outcome("UNKNOWN",null,"PROVIDER_ERROR_UNCERTAIN");
            }
            if((response.statusCode()==401 || response.statusCode()==403) && error.isObject() && error.path("code").isIntegralNumber()
                    && CONFIGURATION_REJECTIONS.contains(error.path("code").asInt()))
                return new Outcome("REJECTED",null,"PROVIDER_CONFIGURATION_REJECTED");
            return new Outcome("UNKNOWN",null,"UNCLASSIFIED_PROVIDER_RESPONSE");
        } catch(InterruptedException interrupted) {Thread.currentThread().interrupt();return new Outcome("UNKNOWN",null,"SUBMISSION_INTERRUPTED");}
        catch(Exception uncertain) {return new Outcome("UNKNOWN",null,"SUBMISSION_UNCERTAIN");}
        finally {if(pending!=null && !pending.isDone()) pending.cancel(true);capacity.release();}
    }
    private static String text(String value,String fallback) {
        String result=value==null || value.isBlank()?fallback:value;
        result=result.replaceAll("[\\p{Cntrl}]"," ").strip();return result.length()<=200?result:result.substring(0,200);
    }
    private static String date(String value) {
        if(value==null) return "No target set";
        if(!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw new IllegalArgumentException("Invalid captured date");
        int month=Integer.parseInt(value.substring(5,7));
        return Integer.parseInt(value.substring(8,10))+" "+Month.of(month).getDisplayName(TextStyle.FULL,Locale.ENGLISH)+" "+value.substring(0,4);
    }
    /** Completion plus a future deadline bounds dribbling and oversized replies without retaining a servlet stream. */
    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> result=new CompletableFuture<>();
        private final ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        private Flow.Subscription subscription;
        public CompletionStage<byte[]> getBody() {return result;}
        public void onSubscribe(Flow.Subscription value) {subscription=value;value.request(1);}
        public void onNext(List<ByteBuffer> buffers) {
            for(ByteBuffer buffer:buffers) {
                if(bytes.size()+buffer.remaining()>65536) {subscription.cancel();result.completeExceptionally(new IllegalStateException("Provider response exceeds limit"));return;}
                byte[] part=new byte[buffer.remaining()];buffer.get(part);bytes.writeBytes(part);
            }
            subscription.request(1);
        }
        public void onError(Throwable failure) {result.completeExceptionally(failure);}
        public void onComplete() {result.complete(bytes.toByteArray());}
    }
}
