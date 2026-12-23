package com.custoking.ims.platformservice.infrastructure.telegram;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Server-only token. This class deliberately has no generated record toString/accessor exposure. */
@Component
public final class TelegramConfiguration {
    private final String token;
    private final boolean liveAdmission;
    public TelegramConfiguration(@Value("${telegram.bot-token:}") String token,
                                 @Value("${telegram.live-admission:false}") boolean liveAdmission) {
        this.token=token==null?"":token.trim();this.liveAdmission=liveAdmission;
        if(!this.token.isEmpty() && !System.getProperty("jdk.httpclient.HttpClient.log","").isBlank())
            throw new IllegalStateException("Disable HTTP wire logging before configuring Telegram");
    }
    String token() {return token;}
    public boolean configured() {return token.matches("[0-9]{5,20}:[A-Za-z0-9_-]{20,256}");}
    public boolean liveAdmission() {return liveAdmission;}
    public String fingerprint() {
        if(!configured()) return "";
        try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException impossible) {throw new IllegalStateException("SHA-256 unavailable");}
    }
    @Override public String toString() {return "TelegramConfiguration[configured="+configured()+", liveAdmission="+liveAdmission+"]";}
}
