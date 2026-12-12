package com.custoking.ims.operationsservice.infrastructure;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Asks identity-service's internal operator directory whether a user is an eligible operator for an order's school and
 * catalogue category (every item the order workflows serve, design D42), and for the names of the staff the workflows
 * show. Identity's Cloud Run IAM and MachineCallerFilter admit only operations-service's service account, proven by the
 * identity token {@link PeerHttp} adds. Eligibility is never cached: an assignment or a "Take this order" must reflect
 * the operator's current access. Names are cached by {@code StaffNames}, not here.
 */
@Component
public class OperatorDirectoryClient implements OperatorEligibility, StaffDirectory {
    private static final ParameterizedTypeReference<Map<String, Object>> BODY = new ParameterizedTypeReference<>() { };
    private static final ParameterizedTypeReference<List<Map<String, Object>>> NAMES = new ParameterizedTypeReference<>() { };

    private final PeerHttp http;

    @Autowired
    public OperatorDirectoryClient(
            @Value("${operations.identity.base-url:}") String baseUrl,
            @Value("${operations.identity.cloud-run-auth:auto}") String cloudRunAuthMode,
            @Value("${operations.identity.connect-timeout-ms:3000}") int connectTimeoutMs,
            @Value("${operations.identity.read-timeout-ms:5000}") int readTimeoutMs) {
        this(new PeerHttp(baseUrl, cloudRunAuthMode, connectTimeoutMs, readTimeoutMs));
    }

    OperatorDirectoryClient(PeerHttp http) {
        this.http = http;
    }

    @Override
    public boolean eligible(long userId, long schoolId, String catalogCategory) {
        // Every workflow order has a category, and eligibility is per category (D42): asking without one is a bug.
        if (catalogCategory == null || catalogCategory.isBlank()) throw new IllegalArgumentException("An order's catalogue category is required");
        if (!http.configured()) throw new IllegalStateException("operator directory is not configured");
        try {
            Map<String, Object> body = http.client.get()
                    .uri(uri -> uri.path("/api/v1/internal/operator-directory/eligible")
                            .queryParam("userId", userId).queryParam("schoolId", schoolId)
                            .queryParam("catalogCategory", catalogCategory).build())
                    .headers(http::authorize)
                    .retrieve()
                    .body(BODY);
            return body != null && Boolean.TRUE.equals(body.get("eligible"));
        } catch (RestClientException failure) {
            throw new IllegalStateException("operator directory is unavailable", failure);
        }
    }

    /**
     * One POST to identity's names route for up to {@link #MAX_IDS} ids. Only well-formed answers for ids that were asked
     * about are kept; identity leaves out anyone who is not staff.
     */
    @Override
    public Map<Long, String> fullNames(Collection<Long> userIds) {
        List<Long> ids = userIds == null ? List.of() : userIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.size() > MAX_IDS) throw new IllegalArgumentException("At most " + MAX_IDS + " user ids per names call");
        if (ids.isEmpty()) return Map.of();
        if (!http.configured()) throw new IllegalStateException("operator directory is not configured");
        List<Map<String, Object>> rows;
        try {
            rows = http.client.post().uri("/api/v1/internal/operator-directory/names").contentType(MediaType.APPLICATION_JSON)
                    .headers(http::authorize).body(new NamesBody(ids)).retrieve().body(NAMES);
        } catch (RestClientException failure) {
            throw new IllegalStateException("operator directory is unavailable", failure);
        }
        Set<Long> asked = Set.copyOf(ids);
        Map<Long, String> names = new HashMap<>();
        if (rows != null) {
            for (Map<String, Object> row : rows) {
                if (row != null && row.get("userId") instanceof Number id && row.get("fullName") instanceof String name
                        && asked.contains(id.longValue())) {
                    names.put(id.longValue(), name);
                }
            }
        }
        return names;
    }

    private record NamesBody(List<Long> userIds) { }

    public record WhatsappContact(long userId,String fullName,String role,String phone,boolean enabled,long version,java.time.OffsetDateTime consentedAt) { }
    private record WhatsappRequest(long schoolId,String catalogCategory,Long operatorUserId) { }
    public List<WhatsappContact> whatsappRecipients(long schoolId,String category,Long operatorUserId) {
        if(!http.configured()) throw new IllegalStateException("operator directory is not configured");
        try {
            List<WhatsappContact> result=http.client.post().uri("/api/v1/internal/operator-directory/whatsapp-recipients")
                    .headers(http::authorize).contentType(MediaType.APPLICATION_JSON)
                    .body(new WhatsappRequest(schoolId,category,operatorUserId)).retrieve()
                    .body(new ParameterizedTypeReference<List<WhatsappContact>>() { });
            if(result==null || result.size()>200 || result.stream().anyMatch(c->c==null || c.userId()<=0 || c.version()<0
                    || !("OPERATIONS".equals(c.role()) && Objects.equals(operatorUserId,c.userId()) || "OPERATOR_SUPERADMIN".equals(c.role())))
                    || result.stream().map(WhatsappContact::userId).distinct().count()!=result.size())
                throw new IllegalStateException("Invalid operational recipient response");
            return List.copyOf(result);
        } catch(RestClientException failure) {throw new IllegalStateException("Operational recipients unavailable");}
    }
}
