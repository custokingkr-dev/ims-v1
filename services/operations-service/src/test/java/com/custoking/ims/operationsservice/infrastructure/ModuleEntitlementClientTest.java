package com.custoking.ims.operationsservice.infrastructure;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Exercises the operations -> school-core module-entitlement lookup over a real local
 * HTTP server (mirrors identity's TenantSchoolClientTest style), including the in-memory
 * TTL cache that avoids re-fetching on every firefighting request.
 */
class ModuleEntitlementClientTest {

    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        server.start();
    }

    @AfterEach
    void stopServer() {
        RequestContextHolder.resetRequestAttributes();
        if (server != null) {
            server.stop(0);
        }
    }

    // cloud-run-auth = "never" so the metadata server is never contacted in tests.
    private ModuleEntitlementClient client(long ttlMs) {
        return new ModuleEntitlementClient(baseUrl, "tok", "never", ttlMs, 3000, 5000);
    }

    @Test
    void activeModulesReturnsUppercasedCodes() {
        server.createContext("/api/v1/schools/1/modules/active", exchange ->
                respond(exchange, 200, "[{\"moduleCode\":\"FIREFIGHTING\"}, {\"moduleCode\":\"students\"}]"));

        ModuleEntitlementClient client = client(60000);

        assertThat(client.activeModules(1L)).isEqualTo(Set.of("FIREFIGHTING", "STUDENTS"));
    }

    @Test
    void secondCallWithinTtlDoesNotRefetch() {
        AtomicInteger calls = new AtomicInteger();
        server.createContext("/api/v1/schools/1/modules/active", exchange -> {
            calls.incrementAndGet();
            respond(exchange, 200, "[{\"moduleCode\":\"FIREFIGHTING\"}]");
        });

        ModuleEntitlementClient client = client(60000);

        assertThat(client.activeModules(1L)).isEqualTo(Set.of("FIREFIGHTING"));
        assertThat(client.activeModules(1L)).isEqualTo(Set.of("FIREFIGHTING"));
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void forwardsAuthenticatedPermissionContext() {
        AtomicReference<String> forwardedPermissions = new AtomicReference<>();
        server.createContext("/api/v1/schools/4/modules/active", exchange -> {
            forwardedPermissions.set(exchange.getRequestHeaders().getFirst("X-Authenticated-Permissions"));
            respond(exchange, 200, "[{\"moduleCode\":\"FIREFIGHTING\"}]");
        });
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Authenticated-Role", "ADMIN");
        request.addHeader("X-Authenticated-School-Id", "4");
        request.addHeader("X-Authenticated-Permissions", "school:read,firefighting:read");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        ModuleEntitlementClient client = client(0);

        assertThat(client.activeModules(4L)).isEqualTo(Set.of("FIREFIGHTING"));
        assertThat(forwardedPermissions.get()).isEqualTo("school:read,firefighting:read");
    }

    @Test
    void forwardedUserContextCarriesTheSignedPrincipalCarrier() {
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicReference<String> carrier = new AtomicReference<>();
        server.createContext("/api/v1/schools/5/modules/active", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            carrier.set(exchange.getRequestHeaders().getFirst("X-IMS-Principal-Carrier-Token"));
            respond(exchange, 200, "[{\"moduleCode\":\"FIREFIGHTING\"}]");
        });
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Authenticated-User-Id", "31");
        request.addHeader("X-Authenticated-Role", "ADMIN");
        request.addHeader("X-Authenticated-School-Id", "5");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        try {
            assertThat(signedClient().activeModules(5L)).isEqualTo(Set.of("FIREFIGHTING"));
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
        assertThat(authorization.get()).isEqualTo("Bearer peer-id-token");
        assertThat(carrier.get()).isEqualTo("Bearer peer-id-token");
    }

    @Test
    void noCarrierWithoutAForwardedUser() {
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicReference<Boolean> carrierPresent = new AtomicReference<>();
        server.createContext("/api/v1/schools/6/modules/active", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            carrierPresent.set(exchange.getRequestHeaders().containsKey("X-IMS-Principal-Carrier-Token"));
            respond(exchange, 200, "[]");
        });
        RequestContextHolder.resetRequestAttributes();

        signedClient().activeModules(6L);

        assertThat(authorization.get()).isEqualTo("Bearer peer-id-token");
        assertThat(carrierPresent.get()).isFalse();
    }

    private ModuleEntitlementClient signedClient() {
        return new ModuleEntitlementClient(baseUrl, "tok", "never", 0, 3000, 5000) {
            @Override
            String cloudRunIdentityToken() {
                return "peer-id-token";
            }
        };
    }

    @Test
    void notConfiguredThrows() {
        ModuleEntitlementClient unconfigured = new ModuleEntitlementClient("", "", "never", 60000, 3000, 5000);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> unconfigured.activeModules(1L))
                .isInstanceOf(IllegalStateException.class);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
