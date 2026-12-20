package com.custoking.ims.platformservice.application.telegram;

import com.custoking.ims.platformservice.application.telegram.TelegramAutomation.*;
import com.custoking.ims.platformservice.persistence.TelegramRepository;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

/** Plain text templates only, with a small trigger-specific allowlist and no truncation. */
public final class TelegramAutomationRules {
    private TelegramAutomationRules() { }
    public static final Set<String> TRIGGERS=Set.of("ORDER_PLACED","ORDER_COMPLETED","OPERATIONS_IMAGE_UPLOADED","ESTIMATED_COMPLETION_OVERDUE");
    public static final Set<String> ROLES=Set.of("SCHOOL","OPERATOR","OPERATOR_SUPERADMIN");
    private static final Set<String> SCOPES=Set.of("ORDER","SUB_ITEM");
    private static final Set<String> COMMON=Set.of("order_number","order_link","school_name","item_label","category_code","occurred_at","completion_date","time_zone");
    private static final Set<String> UPLOAD=Set.of("sub_item","upload_number","filename");
    private static final Pattern FIELD=Pattern.compile("\\{([a-z_]+)}");
    public static Change validate(Change c){
        if(c==null||c.name()==null||c.name().isBlank()||c.name().length()>120||c.name().indexOf('\0')>=0||!TRIGGERS.contains(c.trigger()==null?"":c.trigger()))throw TelegramRepository.bad("Rule name and supported trigger required");
        if(c.template()==null||c.template().isBlank()||c.template().length()>4096||c.template().indexOf('\0')>=0)throw TelegramRepository.bad("Plain text template from 1 to 4096 characters required");
        try{var origin=java.net.URI.create(c.portalOrigin());if(origin.getHost()==null||origin.getRawUserInfo()!=null||origin.getRawQuery()!=null||origin.getRawFragment()!=null||!origin.getPath().isEmpty()
            ||!("https".equals(origin.getScheme())||"http".equals(origin.getScheme())&&Set.of("localhost","127.0.0.1","[::1]","::1").contains(origin.getHost())))throw new IllegalArgumentException();}catch(RuntimeException invalid){throw TelegramRepository.bad("Portal HTTPS origin required (localhost HTTP is permitted for local previews)");}
        var fields=FIELD.matcher(c.template());String remaining=c.template();
        while(fields.find()){String field=fields.group(1);if(!COMMON.contains(field)&&!("OPERATIONS_IMAGE_UPLOADED".equals(c.trigger())&&UPLOAD.contains(field)))throw TelegramRepository.bad("Unsupported template field: "+field);}
        remaining=FIELD.matcher(remaining).replaceAll("");if(remaining.contains("{")||remaining.contains("}"))throw TelegramRepository.bad("Use documented template fields inside braces");
        if(c.delayMinutes()==null||c.delayMinutes()<0||c.delayMinutes()>129600||c.enabled()==null||c.includeAdmins()==null||!Set.of("DRY_RUN","LIVE").contains(c.mode()==null?"":c.mode()))throw TelegramRepository.bad("Mode, state and delay from 0 to 129600 minutes required");
        int nth=c.nthUpload()==null?4:c.nthUpload();if("OPERATIONS_IMAGE_UPLOADED".equals(c.trigger())&&(nth<1||nth>1000000))throw TelegramRepository.bad("Upload number from 1 to 1000000 required");
        String scope=!"OPERATIONS_IMAGE_UPLOADED".equals(c.trigger())?null:c.uploadScope()==null?"ORDER":c.uploadScope();if(scope!=null&&!SCOPES.contains(scope))throw TelegramRepository.bad("Count images per ORDER or per SUB_ITEM");
        var categories=distinct(c.categoryCodes(),100,"categories");if(categories.stream().anyMatch(s->s==null||!s.matches("[A-Z0-9_-]{1,60}")))throw TelegramRepository.bad("Valid category codes required");
        var schools=distinct(c.schoolIds(),200,"schools");if(schools.stream().anyMatch(s->s==null||s<=0))throw TelegramRepository.bad("Positive school IDs required");
        var destinations=distinct(c.destinationIds(),200,"destinations");
        var roles=distinct(c.recipientRoles(),3,"roles");if(roles.stream().anyMatch(r->r==null||!ROLES.contains(r))||destinations.isEmpty()&&roles.isEmpty())throw TelegramRepository.bad("Choose at least one enrolled destination or supported order role");
        return new Change(c.requestId(),c.expectedVersion(),c.name().trim(),c.trigger(),"OPERATIONS_IMAGE_UPLOADED".equals(c.trigger())?nth:null,scope,c.includeAdmins(),categories,schools,destinations,roles,c.portalOrigin(),c.template(),c.delayMinutes(),c.enabled(),c.mode());
    }
    private static <T> List<T> distinct(List<T> values,int max,String label){if(values==null||values.stream().anyMatch(Objects::isNull)||values.size()>max||new HashSet<>(values).size()!=values.size())throw TelegramRepository.bad("Distinct "+label+" required (maximum "+max+")");return List.copyOf(values);}
    public static void validate(Event e){
        if(e==null||e.eventId()==null||!TRIGGERS.contains(e.eventType()==null?"":e.eventType())||e.orderId()==null||!e.orderId().matches("[A-Za-z0-9_-]{1,255}")||e.schoolId()<=0
            ||e.categoryCode()==null||!e.categoryCode().matches("[A-Z0-9_-]{1,60}")||e.occurredAt()==null||e.sourceVersion()<0)throw TelegramRepository.bad("Invalid trusted order occurrence");
        if("OPERATIONS_IMAGE_UPLOADED".equals(e.eventType())&&(!Set.of("OPERATIONS","OPERATOR_SUPERADMIN").contains(e.actorRole()==null?"":e.actorRole())||e.uploadNumber()==null||e.uploadNumber()<0||e.uploadNumberWithAdmins()==null||e.uploadNumberWithAdmins()<1))throw TelegramRepository.bad("Trusted image ordinal and actor required");
        if((e.subItemUploadNumber()==null)!=(e.subItemUploadNumberWithAdmins()==null)||e.subItemUploadNumber()!=null&&(e.subItemUploadNumber()<0||e.subItemUploadNumberWithAdmins()<1))throw TelegramRepository.bad("Trusted Sub Item image ordinals required");
        if("ESTIMATED_COMPLETION_OVERDUE".equals(e.eventType()))try{java.time.LocalDate.parse(e.completionDate());java.time.ZoneId.of(e.timeZone());}catch(RuntimeException invalid){throw TelegramRepository.bad("Overdue occurrence requires a completion date and timezone");}
    }
    public static Rule rule(UUID id,long version,Instant created,Instant updated,Change c){return new Rule(id,c.name(),c.trigger(),c.nthUpload(),c.uploadScope(),c.includeAdmins(),c.categoryCodes(),c.schoolIds(),c.destinationIds(),c.recipientRoles(),c.portalOrigin(),c.template(),c.delayMinutes(),c.enabled(),c.mode(),version,created,updated);}
    public static boolean matches(Rule r,Event e){
        if(!r.enabled()||!r.trigger().equals(e.eventType())||!e.occurredAt().isAfter(r.updatedAt())||!r.categoryCodes().isEmpty()&&!r.categoryCodes().contains(e.categoryCode())||!r.schoolIds().isEmpty()&&!r.schoolIds().contains(e.schoolId()))return false;
        if(!"OPERATIONS_IMAGE_UPLOADED".equals(e.eventType()))return true;
        return (r.includeAdmins()||"OPERATIONS".equals(e.actorRole()))&&Objects.equals(Long.valueOf(r.nthUpload()),ordinal(r,e));
    }
    /** The number this rule counts: null when it counts per Sub Item and the image is shared, so it never matches. */
    private static Long ordinal(Rule r,Event e){
        if("SUB_ITEM".equals(r.uploadScope()))return r.includeAdmins()?e.subItemUploadNumberWithAdmins():e.subItemUploadNumber();
        return r.includeAdmins()?e.uploadNumberWithAdmins():e.uploadNumber();
    }
    public static boolean eligible(Event e,Policy p){return p!=null&&e.orderId().equals(p.orderId())&&e.schoolId()==p.schoolId()&&e.categoryCode().equals(p.categoryCode())&&p.recipients()!=null&&!"SUPPRESSED".equals(p.status())
        &&(!"ESTIMATED_COMPLETION_OVERDUE".equals(e.eventType())||Objects.equals(e.completionDate(),p.completionDate())&&Objects.equals(e.timeZone(),p.timeZone()));}
    public static Set<String> keys(Policy p){
        Set<String> keys=new HashSet<>();if(p==null||p.recipients()==null)return keys;
        for(var r:p.recipients())if(r!=null&&r.identityEligible()&&(("SCHOOL".equals(r.role())&&r.userId()==null&&"SCHOOL".equals(r.key()))||(Set.of("OPERATOR","OPERATOR_SUPERADMIN").contains(r.role()==null?"":r.role())&&r.userId()!=null&&r.userId()>0&&(r.role()+":"+r.userId()).equals(r.key()))))keys.add(r.key());
        return Set.copyOf(keys);
    }
    public static String render(Rule r,Event e,Policy p){
        Map<String,String> fields=new HashMap<>();fields.put("order_number",value(p.orderNumber(),e.orderNumber()));fields.put("order_link",r.portalOrigin()+"/dashboard?panel=nb-work&order="+e.orderId());
        fields.put("school_name",value(p.schoolName(),e.schoolName()));fields.put("item_label",value(p.itemLabel(),e.itemLabel()));fields.put("category_code",e.categoryCode());
        fields.put("occurred_at",e.occurredAt().toString());fields.put("completion_date",value(p.completionDate(),e.completionDate()));fields.put("time_zone",value(p.timeZone(),e.timeZone()));
        fields.put("sub_item",value(e.subItem(),null));fields.put("filename",value(e.filename(),null));fields.put("upload_number",String.valueOf(ordinal(r,e)));
        var matcher=FIELD.matcher(r.template());StringBuilder text=new StringBuilder();while(matcher.find())matcher.appendReplacement(text,java.util.regex.Matcher.quoteReplacement(fields.get(matcher.group(1))));matcher.appendTail(text);
        String result=text.toString();if(result.isBlank()||result.codePointCount(0,result.length())>4096||result.indexOf('\0')>=0)throw TelegramRepository.bad("Rendered Telegram message exceeds 4096 characters");return result;
    }
    private static String value(String value,String fallback){return value!=null&&!value.isBlank()?value:fallback!=null&&!fallback.isBlank()?fallback:"Not specified";}
}
