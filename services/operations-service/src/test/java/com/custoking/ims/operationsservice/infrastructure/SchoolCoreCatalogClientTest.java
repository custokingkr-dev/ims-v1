package com.custoking.ims.operationsservice.infrastructure;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

/** The order workflow engine's calls to school-core use the internal catalogue routes and carry no shared token or user context. */
class SchoolCoreCatalogClientTest {
    @Test void receiptResolutionUsesAtomicCatalogueOwnerEndpoint()throws Exception{
        var id=java.util.UUID.randomUUID();var resolved=clientFor(200,"{\"state\":\"COMMITTED\",\"generation\":7}").resolveDesignWrite("CK-1",id);
        assertEquals("COMMITTED",resolved.state());assertEquals(7,resolved.generation());
        assertEquals(List.of("POST /api/v1/internal/catalog/orders/CK-1/design-writes/"+id+"/resolve"),requests);
        assertTrue(headerNames.stream().noneMatch(n->n.toLowerCase(Locale.ROOT).startsWith("x-authenticated-")||n.toLowerCase(Locale.ROOT).endsWith("-service-token")));
    }
    @Test void receiptResolutionRejectsPendingAndMalformedOwnerAnswers()throws Exception{
        var client=clientFor(200,"{\"state\":\"PENDING\",\"generation\":0}");
        assertThrows(IllegalStateException.class,()->client.resolveDesignWrite("CK-1",java.util.UUID.randomUUID()));
    }
    @Test void workflowCapabilityUsesTheSignedMachineRouteWithoutUserCredentials()throws Exception{
        var capability=clientFor(200,"{\"protocolVersion\":1,\"databaseIdentity\":\"db-hash\",\"categoryCode\":\"NOTEBOOKS\",\"workflowDefinition\":\"NOTEBOOK_ORDER_TRACKER\",\"orderCode\":\"NB\"}").workflowConfiguration("NOTEBOOKS");
        assertEquals(1,capability.protocolVersion());assertEquals("db-hash",capability.databaseIdentity());assertEquals(List.of("GET /api/v1/internal/catalog-orders/workflow-capability/NOTEBOOKS"),requests);
        assertTrue(headerNames.stream().noneMatch(n->n.toLowerCase(Locale.ROOT).startsWith("x-authenticated-")||n.toLowerCase(Locale.ROOT).endsWith("-service-token")));
    }
    @Test void quotationStatusParsesResponse() throws Exception {
        var accepted = clientFor(200, "{\"orderId\":\"CK-1\",\"status\":\"INVOICED\",\"accepted\":true}").quotationStatus("CK-1");
        assertEquals("INVOICED", accepted.status());
        assertTrue(accepted.accepted());
        assertEquals(List.of("GET /api/v1/internal/catalog-orders/CK-1/quotation-status"), requests);
        server.stop(0);
        var none = clientFor(200, "{\"orderId\":\"CK-1\",\"status\":null,\"accepted\":false}").quotationStatus("CK-1");
        assertNull(none.status());
        assertFalse(none.accepted());
    }

    @Test void quotationStatusFailureThrowsIllegalState() throws Exception {
        var client = clientFor(500, "{\"message\":\"boom\"}");
        assertThrows(IllegalStateException.class, () -> client.quotationStatus("CK-1"));
    }

    private HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<String> headerNames = new CopyOnWriteArrayList<>();
    private final List<String> bodies = new CopyOnWriteArrayList<>();

    @AfterEach
    void stop() { if (server != null) server.stop(0); }

    private SchoolCoreCatalogClient clientFor(int status, String body) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI());
            headerNames.addAll(exchange.getRequestHeaders().keySet());
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return new SchoolCoreCatalogClient("http://127.0.0.1:" + server.getAddress().getPort(), "never", 1000, 2000);
    }

    @Test
    void draftImagesAreReadFromTheInternalCatalogueRoute() throws Exception {
        var drafts = clientFor(200, "[{\"id\":5,\"contentType\":\"image/png\",\"originalFilename\":\"d.png\"}]").draftImages("CK-1");
        assertEquals(List.of("GET /api/v1/internal/catalog-orders/CK-1/draft-images"), requests);
        assertEquals(1, drafts.size());
        assertEquals(5L, drafts.get(0).id());
        assertEquals("image/png", drafts.get(0).contentType());
    }

    @Test void whatsappContextUsesTheNarrowInternalOrderRoute() throws Exception {
        var client=clientFor(200,"{\"orderId\":\"CK-1\",\"schoolId\":1,\"schoolName\":\"Synthetic School\",\"contactPhone\":null,\"requiredByDate\":\"2026-12-15\",\"status\":\"CANCELLED\"}");
        var context=assertDoesNotThrow(()->client.whatsappContext("CK-1"));
        assertEquals("CK-1",context.orderId());assertEquals("2026-12-15",context.requiredByDate());
        assertEquals("CANCELLED",context.status());assertNull(context.contactPhone());
        assertEquals(List.of("GET /api/v1/internal/catalog-orders/CK-1/whatsapp-context"),requests);
        assertTrue(headerNames.stream().noneMatch(n->n.toLowerCase(Locale.ROOT).startsWith("x-authenticated-") || n.toLowerCase(Locale.ROOT).endsWith("-service-token")));
    }
    @Test void legacyAutomationContextUsesAuthoritativeCategoryAndOnlyAnExplicitAssignment()throws Exception{
        var client=clientFor(200,"{\"orderId\":\"LEGACY-1\",\"schoolId\":7,\"schoolName\":\"Legacy School\",\"contactPhone\":null,\"requiredByDate\":null,\"status\":\"DELIVERED\",\"categoryCode\":\"UNIFORMS\",\"orderNumber\":\"UN-42\",\"itemLabel\":\"uniform\",\"operatorUserId\":null,\"timeZone\":null,\"sourceVersion\":17}");
        var context=client.whatsappContext("LEGACY-1");assertEquals("UNIFORMS",context.categoryCode());assertEquals("UN-42",context.orderNumber());assertEquals("uniform",context.itemLabel());assertNull(context.operatorUserId());assertNull(context.timeZone());assertEquals(17,context.sourceVersion());
        assertEquals(List.of("GET /api/v1/internal/catalog-orders/LEGACY-1/whatsapp-context"),requests);
    }

    @Test void whatsappContextRejectsAnAnswerForAnotherOrder() throws Exception {
        var client=clientFor(200,"{\"orderId\":\"CK-OTHER\",\"schoolId\":1,\"schoolName\":\"Synthetic School\",\"contactPhone\":null,\"requiredByDate\":null,\"status\":\"ORDER_DETAILS\"}");
        assertThrows(IllegalStateException.class,()->client.whatsappContext("CK-1"));
        assertEquals(1,requests.size());
    }

    @Test void whatsappContextDistinguishesMissingCatalogOrdersFromRetryableFailures() throws Exception {
        var client=clientFor(404,"{\"message\":\"Order not found\"}");
        assertEquals(404,assertThrows(CatalogOrderGateway.OrderClosedException.class,()->client.whatsappContext("CK-1")).httpStatus());
    }

    @Test
    void theStatusIsPutOnTheInternalCatalogueRoute() throws Exception {
        clientFor(204, "").pushStatus("CK-1", "PRINTING_PRESS", 7, null);
        assertEquals(List.of("PUT /api/v1/internal/catalog-orders/CK-1/tracker-status"), requests);
        assertEquals("{\"status\":\"PRINTING_PRESS\",\"trackerVersion\":7,\"definitionId\":null,\"stepOrder\":null,"
                + "\"stepTitle\":null,\"totalSteps\":null,\"completedSteps\":null}", bodies.get(0));
    }

    /** Design 3.5: the push names the step its status is, so school-core's order lists can show it (attributes.workflowStep). */
    @Test
    void theStatusCarriesTheStepItNames() throws Exception {
        clientFor(204, "").pushStatus("CK-1", "PRE_PRINT_QUALITY_CHECK", 9,
                new CatalogOrderGateway.WorkflowStep("FLIER_ORDER_WORKFLOW", 6, "Pre-Print Quality Check", 9, 5));
        assertEquals("{\"status\":\"PRE_PRINT_QUALITY_CHECK\",\"trackerVersion\":9,\"definitionId\":\"FLIER_ORDER_WORKFLOW\","
                + "\"stepOrder\":6,\"stepTitle\":\"Pre-Print Quality Check\",\"totalSteps\":9,\"completedSteps\":5}", bodies.get(0));
    }

    @Test
    void noCallCarriesASharedTokenOrForwardedUserContext() throws Exception {
        var client = clientFor(200, "[]");
        client.draftImages("CK-1");
        client.pushStatus("CK-1", "PRINTING_PRESS", 7, null);
        for (String name : headerNames) {
            String lower = name.toLowerCase(Locale.ROOT);
            assertFalse(lower.endsWith("-service-token") || lower.startsWith("x-authenticated-") || lower.equals("x-ims-principal-carrier-token"), name);
        }
    }

    @Test
    void failuresAndMisconfigurationFailClosed() throws Exception {
        var client = clientFor(500, "{}");
        assertThrows(IllegalStateException.class, () -> client.draftImages("CK-1"));
        assertEquals("the order catalogue answered HTTP 500",
                assertThrows(IllegalStateException.class, () -> client.pushStatus("CK-1", "PRINTING_PRESS", 7, null)).getMessage());
        assertThrows(IllegalStateException.class, () -> new SchoolCoreCatalogClient("", "never", 300, 300).draftImages("CK-1"));
        assertThrows(IllegalStateException.class, () -> new SchoolCoreCatalogClient(null, null, 300, 300).pushStatus("CK-1", "PRINTING_PRESS", 7, null));
    }

    /**
     * School-core answers 409 for an order that can show no tracker status (a cancelled order, say): retrying cannot help,
     * so the client says so with its own exception. Every other refusal stays an ordinary, retried failure.
     */
    @Test
    void aClosedOrderIsToldApartFromAFailure() throws Exception {
        var closed = clientFor(409, "{\"message\":\"A cancelled order has no tracker status\"}");
        var refused = assertThrows(CatalogOrderGateway.OrderClosedException.class, () -> closed.pushStatus("CK-1", "PRINTING_PRESS", 7, null));
        assertEquals("the order catalogue answered HTTP 409", refused.getMessage());
        for (int status : new int[]{400, 403, 500, 503}) {
            stop();
            var client = clientFor(status, "{}");
            var failure = assertThrows(IllegalStateException.class, () -> client.pushStatus("CK-1", "PRINTING_PRESS", 7, null));
            assertFalse(failure instanceof CatalogOrderGateway.OrderClosedException, "status " + status);
        }
    }

    /** School-core's 404 "Order not found" (the order was deleted) is as undeliverable as a 409, and is told apart by its status. */
    @Test
    void aMissingOrderIsDroppedLikeAClosedOne() throws Exception {
        var missing = clientFor(404, "{\"message\":\"Order not found\"}");
        var refused = assertThrows(CatalogOrderGateway.OrderClosedException.class, () -> missing.pushStatus("CK-1", "PRINTING_PRESS", 7, null));
        assertEquals("the order catalogue answered HTTP 404", refused.getMessage());
        assertEquals(404, refused.httpStatus());
    }
}
