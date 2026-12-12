package com.custoking.ims.platformservice.infrastructure.whatsapp;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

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
    public List<String> readiness() {
        List<String> reasons=new ArrayList<>();
        if(!liveAdmission) reasons.add("LIVE_DEPLOYMENT_DISABLED");
        if(!"v26.0".equals(version)) reasons.add("GRAPH_VERSION_UNVERIFIED");
        if(!account.matches("[0-9]{1,40}")) reasons.add("BUSINESS_ACCOUNT_REQUIRED");
        if(!sender.matches("[0-9]{1,40}")) reasons.add("SENDER_REQUIRED");
        if(!template.matches("[a-z0-9_]{1,100}") || !language.matches("[a-z]{2,3}(?:_[A-Z]{2})?")) reasons.add("TEMPLATE_CONFIGURATION_INVALID");
        if(!approved || !"UTILITY".equals(category)) reasons.add("TEMPLATE_APPROVAL_REQUIRED");
        if(!accessToken.matches("[\\x21-\\x7E]{32,4096}")) reasons.add("ACCESS_TOKEN_REQUIRED");
        if(!appSecret.matches("[0-9a-fA-F]{32}") || appSecret.equals(serviceToken)) reasons.add("APP_SECRET_REQUIRED");
        if(!verifyToken.matches("[\\x21-\\x7E]{32,256}") || verifyToken.equals(appSecret) || verifyToken.equals(accessToken) || verifyToken.equals(serviceToken)) reasons.add("INDEPENDENT_VERIFY_TOKEN_REQUIRED");
        if(feeUnits<=0 || feeUnits>100000000) reasons.add("UNIT_FEE_INVALID");
        return List.copyOf(reasons);
    }
}
