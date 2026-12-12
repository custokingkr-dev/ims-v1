package com.custoking.ims.operationsservice.infrastructure;

import com.custoking.ims.operationsservice.application.whatsapp.OrderDateAlertEvent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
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
}
