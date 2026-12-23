package com.custoking.ims.operationsservice.application.whatsapp;

import java.util.Comparator;
import java.util.Map;
import java.util.regex.Pattern;

/** Legacy saved planning/follow-up date precedence retained for conservative migration preservation checks. */
public final class CompletionDate {
    private static final Pattern DAY=Pattern.compile("^[0-9]{4}-([0-9]{2})-[0-9]{2}$");
    private CompletionDate() { }
    public static String resolve(Map<Integer,Map<String,Object>> steps, String requiredByDate) {
        var ordered=steps.entrySet().stream().sorted(Map.Entry.comparingByKey(Comparator.reverseOrder())).toList();
        for (String field:new String[]{"revisedCompletion","targetCompletion"}) {
            for (var step:ordered) {
                String value=renderable(step.getValue()==null?null:step.getValue().get(field));
                if (value!=null) return value;
            }
        }
        return renderable(requiredByDate);
    }
    private static String renderable(Object value) {
        if (!(value instanceof String text)) return null;
        var match=DAY.matcher(text);
        if (!match.matches()) return null;
        int month=Integer.parseInt(match.group(1));
        return month>=1 && month<=12 ? text : null;
    }
}
