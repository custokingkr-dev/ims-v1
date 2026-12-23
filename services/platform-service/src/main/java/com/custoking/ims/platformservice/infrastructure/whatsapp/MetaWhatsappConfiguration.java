package com.custoking.ims.platformservice.infrastructure.whatsapp;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Secrets are deployment inputs, never writable or returned by the browser settings API. */
@Component
public class MetaWhatsappConfiguration {
    private final boolean liveAdmission,approved;
    private final String version,account,sender,template,language,category,accessToken,appSecret,verifyToken,serviceToken;
    private final long feeUnits;
    public MetaWhatsappConfiguration(Environment env) {
        liveAdmission=env.getProperty("notification.meta.live-admission",Boolean.class,false);
        approved=env.getProperty("notification.meta.template-approved",Boolean.class,false);
        version=env.getProperty("notification.meta.graph-version","v26.0");
        account=env.getProperty("notification.meta.business-account-id","").trim();sender=env.getProperty("notification.meta.phone-number-id","").trim();
        template=env.getProperty("notification.meta.template-name","workflow_target_date_changed_v1").trim();
        language=env.getProperty("notification.meta.template-language","en").trim();category=env.getProperty("notification.meta.template-category","UTILITY").trim();
        accessToken=env.getProperty("notification.meta.access-token","").trim();appSecret=env.getProperty("notification.meta.app-secret","").trim();
        verifyToken=env.getProperty("notification.meta.verify-token","").trim();serviceToken=env.getProperty("notification.status.token","").trim();
        long units;
        try {units=new BigDecimal(env.getProperty("notification.meta.estimated-unit-fee-inr","0.1150")).movePointRight(4).longValueExact();}
        catch(RuntimeException invalid) {units=0;}
        feeUnits=units;
    }
    public boolean liveAdmission() {return liveAdmission;}
    public boolean ready() {return readiness().isEmpty();}
    public String version() {return version;}
    public String accountId() {return account;}
    public String senderId() {return sender;}
    public String template() {return template;}
    public String language() {return language;}
    public long feeUnits() {return feeUnits;}
    String accessToken() {return accessToken;}
    public boolean receiptSecretReady() {return appSecret.matches("[0-9a-fA-F]{32}") && !appSecret.equals(serviceToken);}
    private boolean verifyTokenReady() {
        return verifyToken.matches("[\\x21-\\x7E]{32,256}") && !verifyToken.equals(appSecret) && !verifyToken.equals(accessToken) && !verifyToken.equals(serviceToken);
    }
    public String challenge(String mode,String token,String challenge) {
        if(!verifyTokenReady()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Webhook verification is not configured");
        if(!"subscribe".equals(mode) || token==null || token.length()>256 || !MessageDigest.isEqual(verifyToken.getBytes(StandardCharsets.UTF_8),token.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Webhook verification rejected");
        if(challenge==null || !challenge.matches("[A-Za-z0-9._-]{1,256}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid webhook challenge");
        return challenge;
    }
    /** Authenticate exact owned bytes before any parsing. Sending may be disabled while receipts remain enabled. */
    public boolean verifySignature(String signature,byte[] body) {
        if(!receiptSecretReady() || signature==null || !signature.matches("sha256=[0-9a-fA-F]{64}") || body==null || body.length>2*1024*1024) return false;
        try {
            Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(appSecret.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
            return MessageDigest.isEqual(mac.doFinal(body),HexFormat.of().parseHex(signature.substring(7)));
        } catch(java.security.GeneralSecurityException impossible) {throw new IllegalStateException("HMAC unavailable");}
    }
    public List<String> readiness() {
        List<String> reasons=new ArrayList<>();
        if(!liveAdmission) reasons.add("LIVE_DEPLOYMENT_DISABLED");
        if(!"v26.0".equals(version)) reasons.add("GRAPH_VERSION_UNVERIFIED");
        if(!account.matches("[0-9]{1,40}")) reasons.add("BUSINESS_ACCOUNT_REQUIRED");
        if(!sender.matches("[0-9]{1,40}")) reasons.add("SENDER_REQUIRED");
        if(!template.matches("[a-z0-9_]{1,100}") || !language.matches("[a-z]{2,3}(?:_[A-Z]{2})?")) reasons.add("TEMPLATE_CONFIGURATION_INVALID");
        if(!approved || !"UTILITY".equals(category)) reasons.add("TEMPLATE_APPROVAL_REQUIRED");
        if(!accessToken.matches("[\\x21-\\x7E]{32,4096}")) reasons.add("ACCESS_TOKEN_REQUIRED");
        if(!receiptSecretReady()) reasons.add("APP_SECRET_REQUIRED");
        if(!verifyTokenReady()) reasons.add("INDEPENDENT_VERIFY_TOKEN_REQUIRED");
        if(feeUnits<=0 || feeUnits>100000000) reasons.add("UNIT_FEE_INVALID");
        return List.copyOf(reasons);
    }
}
