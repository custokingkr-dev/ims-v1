package com.custoking.ims.operationsservice.application.orderworkflow.configuration;

import com.custoking.ims.operationsservice.application.orderworkflow.rules.StepDataRules;
import java.util.*;

/** Proof stays inside the existing server-owned signOff record; ordinary field saves cannot invent it. */
public final class ConfiguredApprovalProof {
    private ConfiguredApprovalProof() { }
    public static Map<String,Object> record(Map<String,Object> data){
        if(data==null||!(data.get(StepDataRules.SIGN_OFF_KEY) instanceof Map<?,?> raw))return Map.of();
        var copy=new LinkedHashMap<String,Object>();raw.forEach((k,v)->copy.put(String.valueOf(k),v));return copy;
    }
    public static String text(Map<String,Object> data,String key){var value=record(data).get(key);return value instanceof String s?s:null;}
    public static List<Long> assets(Map<String,Object> data){
        var value=record(data).get("assetIds");if(!(value instanceof List<?> list))return null;
        var result=new ArrayList<Long>();for(var item:list){if(!(item instanceof Number n)||n.longValue()<=0)return null;result.add(n.longValue());}return result.stream().distinct().sorted().toList();
    }
    public static Map<String,Object> attach(Map<String,Object> signed,UUID revision,String key,String ruleHash,String hash,String role,String comment,List<Long> assets,Map<String,Object> evidence){
        var data=new LinkedHashMap<>(signed);var proof=new LinkedHashMap<>(record(signed));
        proof.put("evidence",evidence);proof.put("revisionId",revision.toString());proof.put("stageKey",key);proof.put("ruleHash",ruleHash);proof.put("contentHash",hash);proof.put("approverRole",role);
        if(comment!=null)proof.put("comment",comment);if(assets!=null)proof.put("assetIds",assets);
        data.put(StepDataRules.SIGN_OFF_KEY,proof);return data;
    }
    public static Map<String,Object> evidence(Map<String,Object> data){
        var value=record(data).get("evidence");if(!(value instanceof Map<?,?> raw))return Map.of();
        var result=new LinkedHashMap<String,Object>();raw.forEach((k,v)->result.put(String.valueOf(k),v));return result;
    }
    public static boolean matches(Map<String,Object> data,UUID revision,String key,String ruleHash,String hash){
        return revision.toString().equals(text(data,"revisionId"))&&Objects.equals(key,text(data,"stageKey"))
                &&Objects.equals(ruleHash,text(data,"ruleHash"))&&Objects.equals(hash,text(data,"contentHash"));
    }
}
