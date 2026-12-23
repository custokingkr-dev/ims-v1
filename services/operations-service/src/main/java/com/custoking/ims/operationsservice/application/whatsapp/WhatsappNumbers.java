package com.custoking.ims.operationsservice.application.whatsapp;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class WhatsappNumbers {
    private WhatsappNumbers() { }
    /** Invalid legacy numbers stay blocked; no default country is guessed. */
    public static String canonical(String value) {
        if(value==null || value.length()>40 || !value.matches("[+0-9 ()\\-]+")) return null;
        String normalized=value.replaceAll("[ ()\\-]","");
        return normalized.matches("\\+[1-9][0-9]{7,14}") ? normalized : null;
    }
    public static String hash(String phone) {
        if(phone==null) return null;
        try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(phone.getBytes(StandardCharsets.UTF_8)));}
        catch(NoSuchAlgorithmException impossible) {throw new IllegalStateException(impossible);}
    }
}
