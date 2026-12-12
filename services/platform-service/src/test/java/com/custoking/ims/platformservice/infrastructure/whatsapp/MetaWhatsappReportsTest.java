package com.custoking.ims.platformservice.infrastructure.whatsapp;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class MetaWhatsappReportsTest {
    static final String SECRET="abcdef0123456789abcdef0123456789",VERIFY="synthetic-independent-verification-token";
    static final UUID ATTEMPT=UUID.fromString("00000000-0000-0000-0000-000000000001");
    MetaWhatsappConfiguration config() {return new MetaWhatsappConfiguration(new MockEnvironment().withProperty("notification.meta.app-secret",SECRET).withProperty("notification.meta.verify-token",VERIFY));}
    static String sign(byte[] bytes) throws Exception {
        Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
        return "sha256="+HexFormat.of().formatHex(mac.doFinal(bytes));
    }
    static byte[] bytes(String value) {return value.getBytes(StandardCharsets.UTF_8);}
    String report(String status) {return "{\"object\":\"whatsapp_business_account\",\"entry\":[{\"id\":\"123\",\"changes\":[{\"field\":\"messages\",\"value\":{\"metadata\":{\"phone_number_id\":\"456\"},\"statuses\":["+status+"]}}]}]}";}
    String status() {return "{\"id\":\"wamid.synthetic\",\"status\":\"read\",\"timestamp\":\"1797076800\",\"recipient_id\":\"919876543210\",\"biz_opaque_callback_data\":\""+ATTEMPT+"\"}";}
    @Test void challengeRequiresTheIndependentTokenButDoesNotRequireLiveSending() {
        assertFalse(config().liveAdmission());assertEquals("123456",config().challenge("subscribe",VERIFY,"123456"));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->config().challenge("subscribe","wrong","123456"));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->config().challenge("unsubscribe",VERIFY,"123456"));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->config().challenge("subscribe",VERIFY,"x".repeat(257)));
    }
    @Test void signatureUsesExactRawUtf8BytesAndStillWorksWithTheLiveGateOff() throws Exception {
        byte[] raw=bytes("{\"synthetic\":\"é\"}\r\n");assertTrue(config().verifySignature(sign(raw),raw));
        assertFalse(config().verifySignature(sign(raw),bytes("{\"synthetic\":\"é\"}\n")));
        assertFalse(config().verifySignature("sha256="+"0".repeat(64),raw));assertFalse(config().verifySignature(null,raw));
        assertFalse(new MetaWhatsappConfiguration(new MockEnvironment()).verifySignature(sign(raw),raw));
    }
    @Test void parserRetainsOnlyTheBoundStatusFacts() {
        var receipts=MetaWhatsappReports.parse(bytes(report(status())));assertEquals(1,receipts.size());var receipt=receipts.getFirst();
        assertEquals(ATTEMPT,receipt.attemptId());assertEquals("123",receipt.accountId());assertEquals("456",receipt.senderId());
        assertEquals("919876543210",receipt.recipient());assertEquals("read",receipt.status());assertEquals("wamid.synthetic",receipt.providerId());
    }
    @Test void inboundMessagesAndUnrelatedCorrelationsCreateNoReceipt() {
        assertTrue(MetaWhatsappReports.parse(bytes("{\"object\":\"whatsapp_business_account\",\"entry\":[{\"id\":\"123\",\"changes\":[{\"field\":\"messages\",\"value\":{\"messages\":[{\"text\":{\"body\":\"synthetic private inbound text\"}}]}}]}]}")).isEmpty());
        assertTrue(MetaWhatsappReports.parse(bytes(report(status().replace(ATTEMPT.toString(),"another-app-correlation")))).isEmpty());
    }
    @Test void strictJsonRejectsDuplicateKeysTrailingTokensAndMalformedUtf8() {
        assertThrows(IllegalArgumentException.class,()->MetaWhatsappReports.parse(bytes(report(status()).replace("\"status\":\"read\"","\"status\":\"sent\",\"status\":\"read\""))));
        assertThrows(IllegalArgumentException.class,()->MetaWhatsappReports.parse(bytes(report(status())+" {}")));
        assertThrows(IllegalArgumentException.class,()->MetaWhatsappReports.parse(new byte[]{'{','"',(byte)0xff,'"',':','1','}'}));
    }
    @Test void providerBatchLimitIsSupportedAndLargerBatchesAreRejected() {
        assertEquals(1000,MetaWhatsappReports.parse(bytes(report(String.join(",",Collections.nCopies(1000,status()))))).size());
        assertThrows(IllegalArgumentException.class,()->MetaWhatsappReports.parse(bytes(report(String.join(",",Collections.nCopies(1001,status()))))));
    }
    @Test void relevantMalformedBindingsAreRejectedBeforePersistence() {
        assertThrows(IllegalArgumentException.class,()->MetaWhatsappReports.parse(bytes(report(status().replace("919876543210","not-a-phone")))));
        assertThrows(IllegalArgumentException.class,()->MetaWhatsappReports.parse(bytes(report(status().replace("1797076800","not-a-time")))));
        assertThrows(IllegalArgumentException.class,()->MetaWhatsappReports.parse(bytes(report(status()).replace("\"phone_number_id\":\"456\"","\"phone_number_id\":\"\""))));
    }
}
