package com.custoking.ims.platformservice.infrastructure.whatsapp;

import com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsapp.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.ObjectMapper;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/** Local HTTP fixtures only. Production has no configurable provider origin. */
class MetaWhatsappClientTest {
    HttpServer server;
    String requestPath,authorization,body;
    final AtomicInteger calls=new AtomicInteger();
    final UUID eventId=UUID.randomUUID(),attemptId=UUID.randomUUID();
    @AfterEach void close() {if(server!=null) server.stop(0);}
    static MockEnvironment configured() {
        return new MockEnvironment().withProperty("notification.meta.live-admission","true")
                .withProperty("notification.meta.business-account-id","123").withProperty("notification.meta.phone-number-id","456")
                .withProperty("notification.meta.access-token","synthetic-system-token-for-local-fixture-only")
                .withProperty("notification.meta.app-secret","abcdef0123456789abcdef0123456789")
                .withProperty("notification.meta.verify-token","synthetic-verify-token-for-local-fixture-only")
                .withProperty("notification.meta.template-approved","true");
    }
    URI serve(int status,String response,long delay) throws Exception {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{
            calls.incrementAndGet();requestPath=exchange.getRequestURI().toString();authorization=exchange.getRequestHeaders().getFirst("Authorization");
            body=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
            try {if(delay>0) Thread.sleep(delay);}catch(InterruptedException interrupted) {Thread.currentThread().interrupt();}
            byte[] bytes=response.getBytes(StandardCharsets.UTF_8);exchange.getResponseHeaders().set("Content-Type","application/json");
            try {exchange.sendResponseHeaders(status,bytes.length);exchange.getResponseBody().write(bytes);}finally {exchange.close();}
        });server.start();return URI.create("http://127.0.0.1:"+server.getAddress().getPort());
    }
    Attempt attempt() {return new Attempt(attemptId,eventId,"+919876543210",1,1150,"123","456");}
    DateAlertEvent event() {return new DateAlertEvent(eventId,"CK-1",1,"TIES",5,"Production Planning",1,"2026-12-15","2026-12-18",99,Instant.now());}
    DateAlertPolicy policy() {return new DateAlertPolicy(eventId,"CK-1",1,"TE-SYNTHETIC","Synthetic School","Synthetic Operator",List.of(),"ACTIVE");}
    Outcome request(int status,String response) throws Exception {
        return new MetaWhatsappClient(new MetaWhatsappConfiguration(configured()),serve(status,response,0),Duration.ofSeconds(1)).submit(attempt(),event(),policy());
    }
    @Test void missingConfigurationIsSafeWithLiveOffAndNeverMakesAnHttpRequest() throws Exception {
        var configuration=new MetaWhatsappConfiguration(new MockEnvironment());assertFalse(configuration.liveAdmission());
        var client=new MetaWhatsappClient(configuration,serve(200,"{}",0),Duration.ofSeconds(1));
        assertEquals("REJECTED",client.submit(attempt(),event(),policy()).kind());assertEquals(0,calls.get());
    }
    @Test void standardTemplateHasSixTrustedParametersAndStableAttemptCorrelation() throws Exception {
        assertEquals("https://graph.facebook.com/v26.0/456/messages",MetaWhatsappClient.productionUri(new MetaWhatsappConfiguration(configured())).toString());
        var result=request(200,"{\"messaging_product\":\"whatsapp\",\"messages\":[{\"id\":\"wamid.synthetic\"}]}");
        assertEquals("ACCEPTED",result.kind());assertEquals("wamid.synthetic",result.providerId());
        assertEquals("/v26.0/456/messages",requestPath);assertEquals("Bearer synthetic-system-token-for-local-fixture-only",authorization);
        var json=new ObjectMapper().readTree(body);assertEquals("919876543210",json.path("to").asText());assertEquals("template",json.path("type").asText());
        assertEquals(attemptId.toString(),json.path("biz_opaque_callback_data").asText());
        var template=json.path("template");assertEquals("workflow_target_date_changed_v1",template.path("name").asText());
        assertEquals("en",template.path("language").path("code").asText());
        var parameters=template.path("components").get(0).path("parameters");assertEquals(6,parameters.size());
        assertEquals("15 December 2026",parameters.get(3).path("text").asText());assertEquals("18 December 2026",parameters.get(4).path("text").asText());
        assertEquals(1,calls.get());
    }
    @Test void missingAcceptanceIdIsUncertain() throws Exception {assertEquals("UNKNOWN",request(200,"{\"messages\":[]}").kind());}
    @Test void duplicateJsonKeysCannotProveAcceptance() throws Exception {assertEquals("UNKNOWN",request(200,"{\"messages\":[],\"messages\":[{\"id\":\"wamid.synthetic\"}]}").kind());}
    @Test void serverErrorsAreUncertainEvenWithAProviderErrorBody() throws Exception {assertEquals("UNKNOWN",request(500,"{\"error\":{\"code\":130429}}").kind());}
    @Test void onlyExplicitStructuredRateRejectionCanBeRetried() throws Exception {assertEquals("RATE_LIMIT",request(429,"{\"error\":{\"code\":130429}}").kind());}
    @Test void aTemplateRejectionIsVisibleAndNotAutomaticallyRetried() throws Exception {
        var result=request(400,"{\"error\":{\"code\":132001,\"message\":\"synthetic invalid template\"}}");
        assertEquals("REJECTED",result.kind());assertEquals("PROVIDER_CONFIGURATION_REJECTED",result.reason());
    }
    @Test void aRecipientSpecificRejectionIsNotAGlobalSetupFailure() throws Exception {
        var result=request(400,"{\"error\":{\"code\":131021}}");assertEquals("REJECTED",result.kind());assertEquals("RECIPIENT_REJECTED",result.reason());
    }
    @Test void anOversizedUnknownErrorCodeCannotWrapIntoARetryableRateCode() throws Exception {
        assertEquals("UNKNOWN",request(400,"{\"error\":{\"code\":4295097725}}").kind());
    }
    @Test void documentedPermissionErrorRangeIsASetupRejection() throws Exception {
        var result=request(403,"{\"error\":{\"code\":250}}");assertEquals("REJECTED",result.kind());assertEquals("PROVIDER_CONFIGURATION_REJECTED",result.reason());
    }
    @Test void timeoutsStayUnknownAndTheClientMakesNoAutomaticRetry() throws Exception {
        var client=new MetaWhatsappClient(new MetaWhatsappConfiguration(configured()),serve(200,"{\"messages\":[{\"id\":\"wamid.synthetic\"}]}",1000),Duration.ofMillis(100));
        assertEquals("UNKNOWN",client.submit(attempt(),event(),policy()).kind());assertEquals(1,calls.get());
    }
    @Test void oversizedResponsesCannotBecomeAcceptedEvidence() throws Exception {assertEquals("UNKNOWN",request(200," ".repeat(65537)).kind());}
    @Test void contradictoryAcceptanceAndRejectionCannotAuthorizeARetry() throws Exception {
        assertEquals("UNKNOWN",request(400,"{\"messages\":[{\"id\":\"wamid.synthetic\"}],\"error\":{\"code\":130429}}").kind());
    }
    @Test void aProviderDeclaredInternalErrorRemainsUncertainWithHttp400() throws Exception {
        assertEquals("UNKNOWN",request(400,"{\"error\":{\"code\":1}}").kind());
    }
    @Test void acceptanceForAnotherDestinationIsNotEvidenceForThisAttempt() throws Exception {
        assertEquals("UNKNOWN",request(200,"{\"contacts\":[{\"wa_id\":\"919876543299\"}],\"messages\":[{\"id\":\"wamid.synthetic\"}]}").kind());
    }
    @Test void invalidFeeOrUnapprovedTemplateBlocksReadinessWithoutBreakingDisabledStartup() {
        var invalid=new MetaWhatsappConfiguration(configured().withProperty("notification.meta.estimated-unit-fee-inr","not-a-rate")
                .withProperty("notification.meta.template-approved","false"));
        assertFalse(invalid.ready());assertTrue(invalid.readiness().contains("UNIT_FEE_INVALID"));assertTrue(invalid.readiness().contains("TEMPLATE_APPROVAL_REQUIRED"));
    }
}
