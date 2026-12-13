package com.custoking.ims.operationsservice.infrastructure;

import com.custoking.ims.operationsservice.application.whatsapp.OrderDateAlertEvent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Dedicated operational purpose, carrying only this service's signed identity and immutable facts. */
@Component
public class PlatformDateAlertClient {
    private final PeerHttp http;
    private static final java.util.Set<String> STATES=java.util.Set.of("QUEUED","BLOCKED","DISABLED","DRY_RUN","SUBMITTING","ACCEPTED","DELIVERED","READ","DELIVERY_FAILED","UNKNOWN","SUPPRESSED","EXPIRED");
    private record Enqueued(UUID eventId,String status) { }
    @Autowired
    public PlatformDateAlertClient(@Value("${operations.platform.base-url:}") String baseUrl,
                                   @Value("${operations.platform.cloud-run-auth:auto}") String auth,
                                   @Value("${operations.platform.connect-timeout-ms:3000}") int connectMs,
                                   @Value("${operations.platform.read-timeout-ms:5000}") int readMs) {
        this(new PeerHttp(baseUrl,auth,connectMs,readMs));
    }
    PlatformDateAlertClient(PeerHttp http) {this.http=http;}
    public void enqueue(OrderDateAlertEvent event) {
        if(!http.configured()) throw new IllegalStateException("Operational delivery owner is not configured");
        try {
            Enqueued result=http.client.post().uri("/api/v1/internal/notifications/order-date-alerts").headers(http::authorize)
                    .contentType(MediaType.APPLICATION_JSON).body(event).retrieve().body(Enqueued.class);
            if(result==null || !event.eventId().equals(result.eventId()) || !STATES.contains(result.status()==null?"":result.status()))
                throw new IllegalStateException("Invalid operational delivery acknowledgement");
        } catch(RestClientException failure) {throw new IllegalStateException("Operational delivery owner unavailable");}
    }
    public record RecipientStatus(String key,String role,String state,String maskedPhone,String reason,int attempts,Instant updatedAt) { }
    public record EventStatus(UUID eventId,String orderId,String recordedMode,String status,List<RecipientStatus> recipients) { }
    public record RetryResult(UUID eventId,int queued,EventStatus status) { }
    private record StatusBatch(String orderId,List<UUID> eventIds) { }
    private record RetryCommand(String orderId) { }
    public record TelegramMessageStatus(UUID id,List<String> recipientKeys,String state,String reason,int attempts,Instant updatedAt) { }
    public record TelegramEventStatus(UUID eventId,String orderId,String recordedMode,String status,String reason,List<TelegramMessageStatus> messages) { }
    private static final java.util.Set<String> TELEGRAM_STATES=java.util.Set.of("QUEUED","CLAIMED","PREPARED","DRY_RUN","SUPPRESSED","PAUSED","SCHEDULED","SUBMITTING","SENT","REJECTED","UNKNOWN","CANCELLED","DRAFT","NOT_RECORDED");
    private static boolean safeReason(String reason){return reason==null||reason.matches("[A-Z][A-Z0-9_]{0,63}");}
    public List<TelegramEventStatus> telegramStatuses(String order,List<UUID> events){
        if(order==null||!order.matches("[A-Za-z0-9_-]{1,255}")||events==null||events.isEmpty()||events.size()>20||events.stream().anyMatch(java.util.Objects::isNull)||events.stream().distinct().count()!=events.size())throw new IllegalArgumentException("Order and up to 20 distinct events required");
        if(!http.configured())throw new IllegalStateException("Telegram delivery owner is not configured");
        try{
            var result=http.client.post().uri("/api/v1/internal/notifications/order-date-alerts/telegram-status").headers(http::authorize).contentType(MediaType.APPLICATION_JSON)
                .body(new StatusBatch(order,events)).retrieve().body(new ParameterizedTypeReference<List<TelegramEventStatus>>(){});
            if(result==null||result.size()!=events.size()||result.stream().anyMatch(java.util.Objects::isNull)||result.stream().map(TelegramEventStatus::eventId).distinct().count()!=result.size())throw new IllegalStateException("Invalid Telegram event batch");
            for(var status:result){
                if(!events.contains(status.eventId())||!order.equals(status.orderId())||!java.util.Set.of("DISABLED","DRY_RUN","LIVE","NOT_RECORDED").contains(status.recordedMode()==null?"":status.recordedMode())
                    ||!TELEGRAM_STATES.contains(status.status()==null?"":status.status())||!safeReason(status.reason())||status.messages()==null||status.messages().size()>202)throw new IllegalStateException("Invalid Telegram event scope");
                if("NOT_RECORDED".equals(status.status())!= "NOT_RECORDED".equals(status.recordedMode())||"NOT_RECORDED".equals(status.status())&&!status.messages().isEmpty())throw new IllegalStateException("Contradictory Telegram history");
                var ids=new java.util.HashSet<UUID>();
                for(var message:status.messages())if(message==null||message.id()==null||!ids.add(message.id())||!TELEGRAM_STATES.contains(message.state()==null?"":message.state())||!safeReason(message.reason())||message.attempts()<0||message.attempts()>5||message.updatedAt()==null
                    ||message.recipientKeys()==null||message.recipientKeys().isEmpty()||message.recipientKeys().size()>202||message.recipientKeys().stream().anyMatch(key->key==null||!key.matches("SCHOOL|(?:OPERATOR|OPERATOR_SUPERADMIN):[1-9][0-9]{0,18}")))throw new IllegalStateException("Invalid Telegram recipient status");
            }
            return List.copyOf(result);
        }catch(RestClientException unavailable){throw new IllegalStateException("Telegram delivery status unavailable");}
    }
    public List<EventStatus> statuses(String order,List<UUID> events) {
        if(events==null || events.isEmpty() || events.size()>20 || events.stream().anyMatch(java.util.Objects::isNull)
                || events.stream().distinct().count()!=events.size()) throw new IllegalArgumentException("Supply up to20 distinct events");
        if(!http.configured()) throw new IllegalStateException("Operational delivery owner is not configured");
        try {
            List<EventStatus> result=http.client.post().uri("/api/v1/internal/notifications/order-date-alerts/status").headers(http::authorize)
                    .contentType(MediaType.APPLICATION_JSON).body(new StatusBatch(order,events)).retrieve().body(new ParameterizedTypeReference<List<EventStatus>>() { });
            if(result==null || result.size()!=events.size() || result.stream().map(EventStatus::eventId).distinct().count()!=result.size()) throw new IllegalStateException("Invalid event status response");
            for(EventStatus status:result) {validate(status,order);if(!events.contains(status.eventId())) throw new IllegalStateException("Unexpected event status");}
            return List.copyOf(result);
        } catch(RestClientException unavailable) {throw new IllegalStateException("Operational delivery status unavailable");}
    }
    public RetryResult retry(String order,UUID event) {
        if(!http.configured()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Operational delivery owner unavailable");
        try {
            RetryResult result=http.client.post().uri("/api/v1/internal/notifications/order-date-alerts/"+event+"/retry").headers(http::authorize)
                    .contentType(MediaType.APPLICATION_JSON).body(new RetryCommand(order)).retrieve().body(RetryResult.class);
            if(result==null || !event.equals(result.eventId()) || result.queued()<0 || result.queued()>202) throw new IllegalStateException("Invalid retry acknowledgement");
            validate(result.status(),order);if(!event.equals(result.status().eventId())) throw new IllegalStateException("Unexpected retry event");
            return result;
        } catch(RestClientResponseException rejected) {
            if(rejected.getStatusCode().value()==409 || rejected.getStatusCode().value()==404)
                throw new ResponseStatusException(HttpStatus.CONFLICT,"This delivery cannot safely be retried; reread its status");
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Operational delivery owner unavailable");
        } catch(RestClientException | IllegalStateException unavailable) {throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Operational delivery owner unavailable");}
    }
    private static void validate(EventStatus status,String order) {
        if(status==null || status.eventId()==null || !order.equals(status.orderId()) || !java.util.Set.of("DISABLED","DRY_RUN","LIVE").contains(status.recordedMode()==null?"":status.recordedMode())
                || !STATES.contains(status.status()==null?"":status.status()) || status.recipients()==null || status.recipients().size()>202) throw new IllegalStateException("Invalid event status scope");
        java.util.Set<String> keys=new java.util.HashSet<>();
        for(RecipientStatus recipient:status.recipients()) if(recipient==null || recipient.key()==null || recipient.key().length()>80 || !recipient.key().matches("[A-Z_]+(?::[A-Za-z0-9_]+)?") || !keys.add(recipient.key())
                || !java.util.Set.of("SCHOOL","OPERATOR","OPERATOR_SUPERADMIN").contains(recipient.role()==null?"":recipient.role()) || !STATES.contains(recipient.state()==null?"":recipient.state())
                || recipient.attempts()<0 || recipient.attempts()>5 || recipient.updatedAt()==null || recipient.reason()!=null && !recipient.reason().matches("[A-Z_]{1,64}")
                || recipient.maskedPhone()!=null && (recipient.maskedPhone().length()>20 || !recipient.maskedPhone().matches("\\+\\*{4,}[0-9]{4}")))
            throw new IllegalStateException("Invalid masked recipient status");
    }
}
