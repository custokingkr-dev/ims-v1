package com.custoking.ims.platformservice.api;

import com.custoking.ims.platformservice.api.internal.AsyncNotificationReportBody;
import com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsappReceiptService;
import com.custoking.ims.platformservice.infrastructure.whatsapp.MetaWhatsappConfiguration;
import com.custoking.ims.platformservice.infrastructure.whatsapp.MetaWhatsappReports;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;

/** Public only at the exact gateway callback path; independently requires gateway credential and Meta proof. */
@RestController
@RequestMapping("/api/v1/notifications/provider-reports/meta/whatsapp")
public class MetaWhatsappReportController {
    private static final AsyncNotificationReportBody BODY=new AsyncNotificationReportBody(Duration.ofSeconds(5),2*1024*1024,"Meta report is too large",200);
    private final MetaWhatsappConfiguration configuration;
    private final OperationalWhatsappReceiptService receipts;
    private final String serviceToken;
    public MetaWhatsappReportController(MetaWhatsappConfiguration configuration,OperationalWhatsappReceiptService receipts,
                                       @Value("${notification.status.token:}") String serviceToken) {
        this.configuration=configuration;this.receipts=receipts;this.serviceToken=serviceToken==null?"":serviceToken.trim();
    }
    @GetMapping(produces=MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> challenge(@RequestHeader(value="X-Notification-Service-Token",required=false) String token,
            @RequestParam(value="hub.mode",required=false) String mode,@RequestParam(value="hub.verify_token",required=false) String verifyToken,
            @RequestParam(value="hub.challenge",required=false) String challenge,
            @RequestHeader(value="X-Meta-Webhook-Verify-Token",required=false) String forwardedVerifyToken) {
        requireGateway(token);
        return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).cacheControl(CacheControl.noStore()).body(configuration.challenge(mode,forwardedVerifyToken==null?verifyToken:forwardedVerifyToken,challenge));
    }
    @PostMapping
    public void report(@RequestHeader(value="X-Notification-Service-Token",required=false) String token,
            @RequestHeader(value="X-Hub-Signature-256",required=false) String signature,HttpServletRequest request,HttpServletResponse response) throws java.io.IOException {
        requireGateway(token);
        if(!configuration.receiptSecretReady()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Meta receipt secret is not configured");
        if(signature==null || !signature.matches("sha256=[0-9a-fA-F]{64}")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Invalid Meta signature");
        BODY.receive(request,response,bytes->{
            if(!configuration.verifySignature(signature,bytes)) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Invalid Meta signature");
            final java.util.List<MetaWhatsappReports.Receipt> statuses;
            try {statuses=MetaWhatsappReports.parse(bytes);}
            catch(IllegalArgumentException invalid) {throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid Meta report");}
            if(statuses.isEmpty()) return;
            try {receipts.record(statuses);}
            catch(RuntimeException unavailable) {throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Meta receipt persistence unavailable");}
        },(reply,status,reason)->reply.sendError(status,reason));
    }
    private void requireGateway(String token) {
        if(serviceToken.isBlank() || token==null || !MessageDigest.isEqual(serviceToken.getBytes(StandardCharsets.UTF_8),token.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Invalid notification service token");
    }
}
