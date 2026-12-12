package com.custoking.ims.platformservice.api;

import com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsappReceiptService;
import com.custoking.ims.platformservice.infrastructure.whatsapp.MetaWhatsappConfiguration;
import jakarta.servlet.http.*;
import org.apache.catalina.startup.Tomcat;
import org.junit.jupiter.api.*;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.server.ResponseStatusException;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real async servlet, exact raw signature bytes and HTTP200 acknowledgement; no provider traffic. */
class MetaWhatsappReportHttpIntegrationTest {
    static final String PATH="/api/v1/notifications/provider-reports/meta/whatsapp",TOKEN="s".repeat(40),SECRET="abcdef0123456789abcdef0123456789",VERIFY="synthetic-independent-verification-token";
    static Tomcat tomcat;static Path directory;static URI uri;static HttpClient http;
    static OperationalWhatsappReceiptService receipts;
    static volatile MetaWhatsappReportController controller;
    @BeforeAll static void server() throws Exception {
        receipts=mock(OperationalWhatsappReceiptService.class);directory=Files.createTempDirectory("ims-meta-reports-");
        tomcat=new Tomcat();tomcat.setBaseDir(directory.toString());tomcat.setPort(0);tomcat.getConnector().setProperty("address","127.0.0.1");
        var context=tomcat.addContext("",directory.toString());
        var servlet=Tomcat.addServlet(context,"meta",new HttpServlet(){
            @Override protected void doGet(HttpServletRequest request,HttpServletResponse response) throws IOException {
                try {
                    var result=controller.challenge(request.getHeader("X-Notification-Service-Token"),request.getParameter("hub.mode"),request.getParameter("hub.verify_token"),request.getParameter("hub.challenge"),request.getHeader("X-Meta-Webhook-Verify-Token"));
                    response.setStatus(result.getStatusCode().value());result.getHeaders().forEach((key,values)->values.forEach(value->response.addHeader(key,value)));response.getWriter().write(result.getBody());
                }catch(ResponseStatusException rejected) {response.sendError(rejected.getStatusCode().value(),"Verification rejected");}
            }
            @Override protected void doPost(HttpServletRequest request,HttpServletResponse response) throws IOException {
                try {controller.report(request.getHeader("X-Notification-Service-Token"),request.getHeader("X-Hub-Signature-256"),request,response);}
                catch(ResponseStatusException rejected) {response.sendError(rejected.getStatusCode().value(),"Report rejected");}
            }
        });servlet.setAsyncSupported(true);context.addServletMappingDecoded(PATH,"meta");tomcat.start();
        uri=URI.create("http://127.0.0.1:"+tomcat.getConnector().getLocalPort()+PATH);http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    }
    @AfterAll static void close() throws Exception {
        if(tomcat!=null) {tomcat.stop();tomcat.destroy();}
        if(directory!=null) try(var paths=Files.walk(directory)) {for(Path path:paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);}
    }
    @BeforeEach void resetFixture() {
        reset(receipts);controller=new MetaWhatsappReportController(new MetaWhatsappConfiguration(new MockEnvironment()
                .withProperty("notification.meta.app-secret",SECRET).withProperty("notification.meta.verify-token",VERIFY).withProperty("notification.status.token",TOKEN)),receipts,TOKEN);
    }
    static byte[] bytes(String value) {return value.getBytes(StandardCharsets.UTF_8);}
    String signed(byte[] bytes) throws Exception {Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(bytes(SECRET),"HmacSHA256"));return "sha256="+HexFormat.of().formatHex(mac.doFinal(bytes));}
    String status() {return "{\"id\":\"wamid.synthetic\",\"status\":\"read\",\"timestamp\":\"1797076800\",\"recipient_id\":\"919876543210\",\"biz_opaque_callback_data\":\"00000000-0000-0000-0000-000000000001\"}";}
    String body(String statuses) {return "{\"object\":\"whatsapp_business_account\",\"entry\":[{\"id\":\"123\",\"changes\":[{\"field\":\"messages\",\"value\":{\"metadata\":{\"phone_number_id\":\"456\",\"synthetic_note\":\"é\"},\"statuses\":["+statuses+"]}}]}]}\r\n";}
    HttpResponse<String> post(byte[] body,String signature) throws Exception {
        var request=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).header("X-Notification-Service-Token",TOKEN).header("Content-Type","application/json");
        if(signature!=null) request.header("X-Hub-Signature-256",signature);
        return http.send(request.POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(),HttpResponse.BodyHandlers.ofString());
    }
    @Test void challengeIsPlainText200WithNoCacheAndRequiresBothCredentials() throws Exception {
        URI challenge=URI.create(uri+"?hub.mode=subscribe&hub.verify_token="+VERIFY+"&hub.challenge=123456");
        var result=http.send(HttpRequest.newBuilder(challenge).header("X-Notification-Service-Token",TOKEN).GET().build(),HttpResponse.BodyHandlers.ofString());
        assertEquals(200,result.statusCode());assertEquals("123456",result.body());assertTrue(result.headers().firstValue("content-type").orElse("").startsWith("text/plain"));
        assertEquals("no-store",result.headers().firstValue("cache-control").orElse(""));
        assertEquals(401,http.send(HttpRequest.newBuilder(challenge).GET().build(),HttpResponse.BodyHandlers.ofString()).statusCode());verifyNoInteractions(receipts);
    }
    @Test void forwardedChallengeTokenIsKeptOutOfTheUpstreamUrl() throws Exception {
        URI challenge=URI.create(uri+"?hub.mode=subscribe&hub.challenge=123456");
        assertEquals(200,http.send(HttpRequest.newBuilder(challenge).header("X-Notification-Service-Token",TOKEN)
                .header("X-Meta-Webhook-Verify-Token",VERIFY).GET().build(),HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(401,http.send(HttpRequest.newBuilder(challenge).header("X-Meta-Webhook-Verify-Token",VERIFY).GET().build(),HttpResponse.BodyHandlers.ofString()).statusCode());
        verifyNoInteractions(receipts);
    }
    @Test void signedRawUtf8ReportsArePersistedBeforeHttp200() throws Exception {
        byte[] payload=bytes(body(status()));assertEquals(200,post(payload,signed(payload)).statusCode());
        verify(receipts).record(argThat(values->values.size()==1 && values.getFirst().status().equals("read")));
    }
    @Test void gatewayCredentialAloneCannotSubstituteForTheSignature() throws Exception {
        byte[] payload=bytes(body(status()));assertEquals(401,post(payload,null).statusCode());assertEquals(401,post(payload,"sha256="+"0".repeat(64)).statusCode());verifyNoInteractions(receipts);
    }
    @Test void validSignatureDoesNotMakeMalformedJsonAcceptable() throws Exception {
        byte[] payload=bytes(body(status())+" {}");assertEquals(400,post(payload,signed(payload)).statusCode());verifyNoInteractions(receipts);
    }
    @Test void persistenceFailureReturnsRetryable503WithoutAFakeAcknowledgement() throws Exception {
        doThrow(new IllegalStateException("synthetic unavailable")).when(receipts).record(anyList());
        byte[] payload=bytes(body(status()));assertEquals(503,post(payload,signed(payload)).statusCode());
    }
    @Test void legitimateStatusBatchesLargerThanTheOldReportLimitAreAccepted() throws Exception {
        byte[] payload=bytes(body(String.join(",",Collections.nCopies(300,status()))));assertTrue(payload.length>32768);
        assertEquals(200,post(payload,signed(payload)).statusCode());verify(receipts).record(argThat(values->values.size()==300));
    }
    @Test void oversizedBodiesAreRejectedBeforePersistence() throws Exception {
        byte[] payload=bytes(" ".repeat(2*1024*1024+1));assertEquals(413,post(payload,"sha256="+"0".repeat(64)).statusCode());verifyNoInteractions(receipts);
    }
    @Test void authenticatedIrrelevantEventsNeedNoDatabaseWrite() throws Exception {
        byte[] payload=bytes("{\"object\":\"whatsapp_business_account\",\"entry\":[]}");assertEquals(200,post(payload,signed(payload)).statusCode());verifyNoInteractions(receipts);
    }
}
