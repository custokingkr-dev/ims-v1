package com.custoking.ims.platformservice.infrastructure.whatsapp;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.*;

/** Called only after HMAC verification. Unrelated inbound text is neither returned nor persisted. */
public final class MetaWhatsappReports {
    private MetaWhatsappReports() { }
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    public record Receipt(UUID attemptId,String providerId,String accountId,String senderId,String recipient,String status,Instant at,Integer errorCode) { }
    public static List<Receipt> parse(byte[] body) {
        try {
            if(body==null || body.length==0 || body.length>2*1024*1024) throw new IllegalArgumentException();
            JsonNode root=JSON.readTree(body);if(!root.isObject()) throw new IllegalArgumentException();
            if(!"whatsapp_business_account".equals(root.path("object").asText())) return List.of();
            List<Receipt> result=new ArrayList<>();int updates=0,statuses=0;
            if(!root.path("entry").isArray()) return List.of();
            for(JsonNode entry:root.path("entry")) {
                if(!entry.path("changes").isArray()) continue;
                for(JsonNode change:entry.path("changes")) {
                    if(++updates>1000) throw new IllegalArgumentException();
                    if(!"messages".equals(change.path("field").asText())) continue;
                    JsonNode value=change.path("value");
                    if(!value.has("statuses")) continue;
                    if(!value.path("statuses").isArray()) throw new IllegalArgumentException();
                    for(JsonNode status:value.path("statuses")) {
                        if(++statuses>1000) throw new IllegalArgumentException();
                        String correlation=status.path("biz_opaque_callback_data").asText("");
                        if(!correlation.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) continue;
                        String state=status.path("status").asText("");
                        if(!Set.of("sent","delivered","read","failed").contains(state)) continue;
                        String account=entry.path("id").asText(""),sender=value.path("metadata").path("phone_number_id").asText("");
                        String provider=status.path("id").asText(""),recipient=status.path("recipient_id").asText(""),timestamp=status.path("timestamp").asText("");
                        if(!account.matches("[0-9]{1,40}") || !sender.matches("[0-9]{1,40}") || !provider.matches("[A-Za-z0-9._:=+/-]{1,512}")
                                || !recipient.matches("[1-9][0-9]{7,14}") || !timestamp.matches("[0-9]{1,10}")) throw new IllegalArgumentException();
                        long epoch=Long.parseLong(timestamp);if(epoch<=0 || epoch>4102444800L) throw new IllegalArgumentException();
                        Integer errorCode=null;
                        if("failed".equals(state) && status.has("errors")) {
                            var errors=status.path("errors");if(!errors.isArray() || errors.size()>10) throw new IllegalArgumentException();
                            for(JsonNode error:errors) {
                                var code=error.path("code");if(!code.isIntegralNumber() || !code.asText().matches("[0-9]{1,9}")) throw new IllegalArgumentException();
                                int parsed=Integer.parseInt(code.asText());if(errorCode==null || MetaWhatsappErrors.configurationRejected(parsed)) errorCode=parsed;
                            }
                        }
                        result.add(new Receipt(UUID.fromString(correlation),provider,account,sender,recipient,state,Instant.ofEpochSecond(epoch),errorCode));
                    }
                }
            }
            return List.copyOf(result);
        } catch(Exception invalid) {throw new IllegalArgumentException("Invalid Meta status report");}
    }
}
