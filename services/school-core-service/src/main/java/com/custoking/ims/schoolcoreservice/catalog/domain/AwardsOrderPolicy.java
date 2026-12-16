package com.custoking.ims.schoolcoreservice.catalog.domain;

import java.math.BigDecimal;
import java.util.*;
import static com.custoking.ims.schoolcoreservice.catalog.domain.ProductFormRuleEngine.*;

/** Rules belong to the captured profile; older form snapshots retain their original behavior. */
public final class AwardsOrderPolicy {
    private AwardsOrderPolicy() { }
    public static boolean applies(Map<String,Object> definition) {return "AWARDS_V1".equals(map(definition.get("category")).get("productionProfile"));}
    public static boolean quantityField(String code) {return Set.of("GOLD_QTY","SILVER_QTY","BRONZE_QTY").contains(code);}
    public static int quantity(Object value,String path) {
        try {int n=new BigDecimal(String.valueOf(value)).intValueExact();if(n<0)throw new ArithmeticException();return n;}
        catch(ArithmeticException|NumberFormatException e){throw error(path,"Enter a nonnegative whole number up to 2147483647");}
    }
    public static List<Map<String,Object>> prepare(Map<String,Object> definition,List<Map<String,Object>> lines) {
        if(!applies(definition)||!"MEDALS".equals(map(definition.get("category")).get("code"))||lines==null)return lines;
        var result=new ArrayList<Map<String,Object>>();
        for(int i=0;i<lines.size();i++) {
            var line=new LinkedHashMap<>(lines.get(i));var selections=new LinkedHashMap<>(map(line.get("selections")));long total=0;
            for(String color:List.of("GOLD","SILVER","BRONZE")) {
                int n=quantity(selections.get(color+"_QTY"),"lines["+i+"].selections."+color+"_QTY");total+=n;
                if(n==0)selections.remove(color+"_STICKER_ONLY");
                else if(!Set.of("YES","NO").contains(String.valueOf(selections.get(color+"_STICKER_ONLY"))))throw error("lines["+i+"].selections."+color+"_STICKER_ONLY","Select YES or NO for each positive medal colour");
            }
            if(total<1||total>Integer.MAX_VALUE)throw error("lines["+i+"].bookCount","Medal colour total must be between 1 and 2147483647");
            if(line.get("bookCount")!=null&&positiveInt(line.get("bookCount"),"bookCount")!=total)throw error("lines["+i+"].bookCount","Quantity must equal the medal colour total");
            line.put("bookCount",(int)total);line.put("selections",selections);result.add(line);
        }
        return result;
    }
    public static void validate(Map<String,Object> definition,Map<String,Object> order,List<Map<String,Object>> lines) {
        if(!applies(definition))return;
        long total=lines.stream().mapToLong(l->((Number)l.get("bookCount")).longValue()).sum();
        if(total>Integer.MAX_VALUE)throw error("lines","Order quantity exceeds 2147483647");
        if(!"MEDALS".equals(map(definition.get("category")).get("code")))return;
        boolean school=false,hook=false;
        for(var line:lines) {
            var selections=map(line.get("optionSelections"));var attributes=map(line.get("attributes"));
            boolean supplied=List.of("GOLD","SILVER","BRONZE").stream().anyMatch(c->quantity(attributes.get(c+"_QTY"),c)>0&&"YES".equals(map(selections.get(c+"_STICKER_ONLY")).get("code")));
            school|=supplied;hook|=supplied&&"YES".equals(map(selections.get("HOOK_NEEDED")).get("code"));
        }
        if(school&&!order.containsKey("RIBBON_SOURCE"))throw error("orderSelections.RIBBON_SOURCE","Select who supplies ribbons for school-provided medals");
        if(hook&&!order.containsKey("HOOK_SOURCE"))throw error("orderSelections.HOOK_SOURCE","Select who supplies hooks for school-provided medals");
        if(!school)order.remove("RIBBON_SOURCE");if(!hook)order.remove("HOOK_SOURCE");
    }
}
