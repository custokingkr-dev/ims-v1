package com.custoking.ims.platformservice.infrastructure.whatsapp;

import java.util.Set;

/** Provider contract classifications; unknown errors remain uncertain, never a safe automatic retry. */
public final class MetaWhatsappErrors {
    private MetaWhatsappErrors() { }
    private static final Set<Integer> CONFIGURATION=Set.of(0,3,10,100,190,200,131005,131008,131009,131031,131042,131045,131047,131048,131064,
            132000,132001,132005,132007,132012,132015,132016);
    private static final Set<Integer> RECIPIENT=Set.of(130403,131021,131026,131050);
    public static boolean configurationRejected(Integer code) {return code!=null && (code>=200 && code<=299 || CONFIGURATION.contains(code));}
    public static boolean recipientRejected(Integer code) {return code!=null && RECIPIENT.contains(code);}
}
