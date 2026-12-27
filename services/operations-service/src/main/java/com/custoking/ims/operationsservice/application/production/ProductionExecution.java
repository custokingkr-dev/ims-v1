package com.custoking.ims.operationsservice.application.production;

import com.custoking.ims.operationsservice.application.orderworkflow.rules.Sla;
import com.custoking.ims.operationsservice.application.orderworkflow.rules.WorkflowCompletionEstimate;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.*;

/** Pinned production documents. Only the owner engine writes execution state and approval proof. */
public final class ProductionExecution {
    private ProductionExecution() { }
    public record Field(String key,String label,String type,boolean required,List<String> options) { }
    public record Check(String key,String label,boolean required) { }
    public record StageDefinition(String key,String title,Integer slaHours,List<Field> fields,List<Check> checks,String approvalRole) { }
    public record Profile(String key,String categoryCode,String variant,String label,long version,UUID revisionId,List<StageDefinition> stages) { }
    public record Action(String action,long expectedVersion,UUID requestId,Map<String,Object> values,String comment) { }
    public record History(UUID id,String trackKey,String stageKey,String action,long actorUserId,Instant at,Map<String,Object> details) { }
    public record Receipt(String identity,long actor) { }
    public static class Group {
        public String orderId,orderNumber,categoryCode,schoolName,timeZone,requiredByDate,status="IN_PROGRESS";
        public long schoolId,version,designGeneration;
        public boolean orderDetailsBilling;
        public int orderedCount;
        public Instant placedAt;
        public Map<String,Object> facts=new LinkedHashMap<>();
        public Map<String,Object> approvedOrderDetails;
        public List<Track> tracks=new ArrayList<>();
        public List<History> history=new ArrayList<>();
        public Map<String,Receipt> requests=new LinkedHashMap<>();
        public Map<String,Map<String,Object>> designWrites=new LinkedHashMap<>();
        public Set<String> overdueDates=new LinkedHashSet<>();
        public Map<String,DateAlert> dateAlerts=new LinkedHashMap<>();
        public long catalogSourceVersion=-1;
        public Instant refreshAt=Instant.EPOCH;
    }
    public static class DateAlert {
        public com.custoking.ims.operationsservice.application.whatsapp.OrderDateAlertEvent event;
        public String state="PENDING";
        public List<com.custoking.ims.operationsservice.application.OrderAutomationPolicy.Recipient> identities;
    }
    public static class Track {
        public String key,label;
        public int orderedCount;
        public UUID revisionId;
        public long version,designGeneration;
        public Long assigneeUserId;
        public Map<String,Integer> counts=new LinkedHashMap<>();
        public List<String> lineKeys=new ArrayList<>();
        public List<Stage> stages=new ArrayList<>();
    }
    public static class Stage {
        public String key,title,status="LOCKED",approvalRole;
        public Integer slaHours;
        public long version;
        public Instant startedAt,dueAt;
        public List<Field> fields=new ArrayList<>();
        public List<Check> checks=new ArrayList<>();
        public Map<String,Object> data=new LinkedHashMap<>();
        public Map<String,Integer> expectedCounts=new LinkedHashMap<>();
        public String approvalProof;
    }
    static Field field(String key,String label,String type){return new Field(key,label,type,true,List.of());}
    static StageDefinition stage(String key,String title,int hours,String approval,List<Field> fields,String...checks){
        return new StageDefinition(key,title,hours,fields,Arrays.stream(checks).map(c->new Check(c,label(c),true)).toList(),approval);
    }
    static String label(String key){return key.replaceAll("([a-z])([A-Z])","$1 $2");}
    static StageDefinition details(){return stage("ORDER_DETAILS","Order Details",2,null,List.of(),"specificationsVerified","designsVerified","schoolContextVerified");}
    static StageDefinition planning(){return stage("PRODUCTION_PLANNING","Production Planning",24,null,List.of(field("vendorIds","Vendor IDs (comma separated)","TEXT")),"availabilityVerified","sourcesVerified");}
    static StageDefinition designing(){return stage("DESIGNING","Designing",72,null,List.of(),"designPrepared");}
    static StageDefinition delivery(){return stage("DELIVERY_INVOICING","Delivery & Invoicing",4,null,List.of(field("transporter","Transporter","TEXT"),field("deliveryDate","Delivery date","DATE"),field("deliveryProof","Delivery proof","URL")),"delivered","deliverySignedOff","invoiceStatusRecorded");}
    static StageDefinition count(){return stage("COUNT_VALIDATION","Count Validation",24,"OPERATOR_SUPERADMIN",List.of(),"sizeCountsVerified","totalCountVerified","packingVerified");}
    public static List<Profile> defaults(){
        List<Profile> result=new ArrayList<>();
        for(String category:List.of("MEDALS","TROPHIES")){
            List<StageDefinition> stages=new ArrayList<>(List.of(details(),planning(),designing(),
                stage("DESIGN_SUBMISSION","Design Submission for Approval",4,null,List.of(field("productionReference","Production reference","URL")),"currentDesignSubmitted"),
                stage("HEAD_APPROVAL","Head Approval",2,"OPERATOR_SUPERADMIN",List.of(),"submissionVerified"),
                stage("PRE_PRINT_QC","Pre-Print QC",24,"OPERATOR_SUPERADMIN",List.of(field("qcEvidence","QC evidence","URL")),"quantityVerified","stickerCountsVerified","specificationVerified"),
                stage("PRODUCTION_FOLLOWUP","Production Followup",48,null,List.of(),"printingCompleted","pastingCompleted","packingCompleted"),
                stage("FINAL_APPROVAL","Final Approval",4,"OPERATOR_SUPERADMIN",List.of(field("finalEvidence","Final evidence","URL")),"finishedQuantityVerified","finishedSpecificationsVerified"),delivery()));
            if(category.equals("MEDALS")){var s=stages.get(5);var checks=new ArrayList<>(s.checks());checks.add(new Check("medalTypesVerified","Medal types and colour quantities verified",true));stages.set(5,new StageDefinition(s.key(),s.title(),s.slaHours(),s.fields(),checks,s.approvalRole()));}
            result.add(profile(category,category,null,category,stages));
        }
        result.add(profile("TIES_READYMADE","TIES","READYMADE","Readymade Tie",List.of(details(),planning(),stage("PROCUREMENT","Procurement",72,null,List.of(),"procured","sizesVerified","qualityVerified"),count(),delivery())));
        result.add(profile("TIES_COTTON","TIES","COTTON","Cotton Stitched Tie",List.of(details(),planning(),stage("FABRIC_PROCUREMENT","Fabric Procurement",48,null,List.of(),"fabricProcured","fabricQualityVerified","fabricQuantityVerified"),stage("EMBROIDERY_CUTTING","Embroidery & Cutting",48,null,List.of(),"embroideryCompleted","cuttingCompleted","sizesVerified"),stage("PRODUCTION_FOLLOWUP","Production Followup",48,null,List.of(),"stitchingCompleted","qualityVerified","packingCompleted"),count(),delivery())));
        result.add(profile("TIES_SATIN","TIES","SATIN","Satin Tie",List.of(details(),planning(),designing(),stage("SAMPLE_VERIFICATION","Sample Verification",24,"OPERATOR_SUPERADMIN",List.of(field("sampleEvidence","Sample evidence","URL")),"sampleDesignVerified","sampleColourVerified","sampleSizeVerified","sampleQualityVerified"),stage("PRODUCTION_FOLLOWUP","Production Followup",48,null,List.of(),"printingCompleted","cuttingCompleted","stitchingCompleted","packingCompleted"),count(),delivery())));
        return List.copyOf(result);
    }
    static Profile profile(String key,String category,String variant,String label,List<StageDefinition> stages){return new Profile(key,category,variant,label,0,UUID.nameUUIDFromBytes(("AWARDS_V1:"+key).getBytes(java.nio.charset.StandardCharsets.UTF_8)),stages);}
    @SuppressWarnings("unchecked") public static Group create(String order,long school,String category,String number,String schoolName,Instant placed,String zone,Long assignee,Map<String,Object> facts,List<Profile> profiles,long generation){
        if(order==null||!order.matches("[A-Za-z0-9_-]{1,255}")||school<=0||placed==null||!Set.of("MEDALS","TROPHIES","TIES").contains(category)||facts==null||!(facts.get("schemaVersion") instanceof Number schema)||schema.intValue()!=1||!category.equals(facts.get("categoryCode")))throw bad("Valid AWARDS_V1 canonical placement facts are required");
        ZoneId.of(zone);Group g=new Group();g.orderId=order;g.schoolId=school;g.categoryCode=category;g.orderNumber=number;g.schoolName=schoolName;g.placedAt=placed;g.timeZone=zone;g.facts=new LinkedHashMap<>(facts);g.designGeneration=generation;
        var lines=facts.get("lines");if(!(lines instanceof List<?> rows)||rows.isEmpty()||rows.size()>2000)throw bad("Production lines are required (maximum 2000)");
        Map<String,List<Map<String,Object>>> composition=new TreeMap<>();Set<String> seen=new HashSet<>();
        for(Object row:rows){if(!(row instanceof Map<?,?>))throw bad("Invalid production line");var line=(Map<String,Object>)row;String key=String.valueOf(line.get("lineKey"));try{UUID.fromString(key);}catch(Exception e){throw bad("Each production line needs a UUID lineKey");}if(!seen.add(key))throw bad("Duplicate production lineKey");positiveWhole(line.get("bookCount"));
            var options=selections(line);String track="STANDARD";
            if(category.equals("TIES")){track=switch(String.valueOf(options.get("TIE_TYPE"))){case "READYMADE"->"READYMADE";case "CLOTH"->"COTTON";case "SATIN","SATIN_WITH_LOGO"->"SATIN";default->throw bad("Unknown Tie type");};if(options.get("LENGTH")==null)throw bad("Tie length is required");}
            composition.computeIfAbsent(track,k->new ArrayList<>()).add(line);
        }
        for(String key:List.of("STANDARD","READYMADE","COTTON","SATIN")){if(!composition.containsKey(key))continue;var profile=profiles.stream().filter(p->p.key().equals(category.equals("TIES")?"TIES_"+key:category)).findFirst().orElseThrow(()->bad("Production profile unavailable"));
            Track t=new Track();t.key=key;t.label=profile.label();t.revisionId=profile.revisionId();t.assigneeUserId=assignee;t.designGeneration=generation;
            for(var line:composition.get(key)){String lk=String.valueOf(line.get("lineKey"));int count=positiveWhole(line.get("bookCount"));t.lineKeys.add(lk);t.counts.put(lk,count);try{t.orderedCount=Math.addExact(t.orderedCount,count);}catch(ArithmeticException e){throw bad("Production count overflow");}}
            for(var definition:profile.stages()){Stage s=new Stage();s.key=definition.key();s.title=definition.title();s.slaHours=definition.slaHours();s.fields=new ArrayList<>(definition.fields());s.checks=new ArrayList<>(definition.checks());s.approvalRole=definition.approvalRole();
                if(Set.of("COUNT_VALIDATION","PRODUCTION_FOLLOWUP","FINAL_APPROVAL").contains(s.key)){for(var line:t.counts.entrySet())s.fields.add(field("count_"+line.getKey(),"Produced / packed quantity for Sub Item "+composition.get(key).stream().filter(row->line.getKey().equals(String.valueOf(row.get("lineKey")))).map(row->String.valueOf(row.get("lineNo"))).findFirst().orElse("?"),"NUMBER"));}
                if(s.key.equals("PRODUCTION_FOLLOWUP")&&!category.equals("TIES"))supplyChecks(g,t,s,composition.get(key));
                if(category.equals("MEDALS")&&Set.of("PRODUCTION_FOLLOWUP","FINAL_APPROVAL").contains(s.key))for(var line:composition.get(key)){var options=selections(line);for(String colour:List.of("GOLD","SILVER","BRONZE")){int qty=(int)number(options.get(colour+"_QTY"));if(qty>0)requiredCount(s,"produced_"+line.get("lineKey")+"_"+colour,colour+" produced quantity for Sub Item "+line.get("lineNo"),qty);}}
                t.stages.add(s);
            }
            activate(t.stages.getFirst(),placed,zone);g.tracks.add(t);try{g.orderedCount=Math.addExact(g.orderedCount,t.orderedCount);}catch(ArithmeticException e){throw bad("Production count overflow");}
        }return g;
    }
    static void requiredCount(Stage s,String key,String label,int count){s.fields.add(field(key,label,"NUMBER"));s.expectedCounts.put(key,count);}
    static void receipt(Stage s,String identity,String label,int count){requiredCount(s,"received_"+identity,label+" received quantity",count);s.fields.add(new Field("receiptCondition_"+identity,label+" received condition","SELECT",true,List.of("ACCEPTED","DAMAGED","WRONG_TYPE","SHORTAGE","RETURNED")));s.fields.add(field("receiptEvidence_"+identity,label+" receipt evidence","URL"));}
    static void supplyChecks(Group g,Track t,Stage stage,List<Map<String,Object>> lines){
        boolean school=false,purchase=false;int schoolQuantity=0;
        for(var line:lines){var options=selections(line);String identity=String.valueOf(line.get("lineKey")),label="Sub Item "+line.get("lineNo");if(g.categoryCode.equals("TROPHIES")){if("YES".equals(options.get("STICKER_ONLY"))){school=true;int qty=positiveWhole(line.get("bookCount"));schoolQuantity+=qty;receipt(stage,identity,label,qty);}else if("NO".equals(options.get("STICKER_ONLY")))purchase=true;else throw bad("Explicit trophy sticker-only source is required");}
            else for(String colour:List.of("GOLD","SILVER","BRONZE")){Object qty=options.get(colour+"_QTY");if(qty!=null&&number(qty)>0){if("YES".equals(options.get(colour+"_STICKER_ONLY"))){school=true;schoolQuantity+=(int)number(qty);receipt(stage,identity+"_"+colour,label+" "+colour,(int)number(qty));}else if("NO".equals(options.get(colour+"_STICKER_ONLY")))purchase=true;else throw bad("Explicit medal colour sticker-only source is required");}}
        }
        if(school)stage.checks.add(new Check("schoolItemsReceived","School supplied items received before pasting",true));if(purchase)stage.checks.add(new Check("hardwarePurchased","Custoking hardware procured",true));
        var selections=codes(map(g.facts.get("orderSelections")));
        if(g.categoryCode.equals("MEDALS"))for(String component:List.of("RIBBON","HOOK")){
            int schoolCount=0,ordinaryCount=0;for(var line:lines){var options=selections(line);boolean applicable=component.equals("RIBBON")?options.get("RIBBON_TYPE")!=null:"YES".equals(options.get("HOOK_NEEDED"));if(!applicable)continue;for(String colour:List.of("GOLD","SILVER","BRONZE")){int qty=(int)number(options.get(colour+"_QTY"));if(qty<=0)continue;if("YES".equals(options.get(colour+"_STICKER_ONLY")))schoolCount+=qty;else ordinaryCount+=qty;}}
            Object source=selections.get(component+"_SOURCE");if(schoolCount>0&&!Set.of("SCHOOL","CUSTOKING").contains(String.valueOf(source)))throw bad("Explicit "+component+" source is required for school supplied medals");int purchased=ordinaryCount;if(schoolCount>0&&"SCHOOL".equals(source)){receipt(stage,component,component,schoolCount);stage.checks.add(new Check(component.toLowerCase(Locale.ROOT)+"Received",component+" received from school",true));}else purchased+=schoolCount;if(purchased>0){stage.checks.add(new Check(component.toLowerCase(Locale.ROOT)+"Purchased",component+" purchased by Custoking",true));requiredCount(stage,"purchased_"+component,component+" purchased quantity",purchased);}
        }
    }
    public static LocalDate estimate(Group g){if(g.requiredByDate!=null&&!g.requiredByDate.isBlank())return LocalDate.parse(g.requiredByDate);LocalDate max=null;for(var t:g.tracks){var date=WorkflowCompletionEstimate.date(g.placedAt,t.stages.stream().map(s->s.slaHours==null?null:Sla.hours(s.slaHours)).toList(),ZoneId.of(g.timeZone));if(date==null)return null;if(max==null||date.isAfter(max))max=date;}return max;}
    public static Track track(Group g,String key){return g.tracks.stream().filter(t->t.key.equals(key)).findFirst().orElseThrow(()->missing("Track not found for this order"));}
    public static Track member(Group g,UUID line,UUID revision){if(line==null||revision==null)throw bad("Exact lineKey and workflowRevision are required for production artwork");return g.tracks.stream().filter(t->t.lineKeys.contains(line.toString())&&t.revisionId.equals(revision)).findFirst().orElseThrow(()->missing("Production line/revision not found in this order"));}
    public static List<String> errors(Group g,Track t,Stage s){List<String> errors=new ArrayList<>();for(var f:s.fields){Object value=s.data.get(f.key());if(f.required()&&(value==null||value.toString().isBlank())){errors.add(f.key()+" is required");continue;}if(value!=null)try{validateValue(f,value);}catch(RuntimeException e){errors.add(f.key()+" is invalid");}}
        for(var c:s.checks)if(c.required()&&!Boolean.TRUE.equals(s.data.get(c.key())))errors.add(c.key()+" must be confirmed");
        for(var entry:t.counts.entrySet())if(s.fields.stream().anyMatch(f->f.key().equals("count_"+entry.getKey()))){Object count=s.data.get("count_"+entry.getKey());if(count==null||number(count)!=entry.getValue())errors.add("count_"+entry.getKey()+" must equal ordered quantity "+entry.getValue());}
        for(var f:s.fields)if(f.key().startsWith("receiptCondition_")&&!"ACCEPTED".equals(s.data.get(f.key())))errors.add(f.key()+" requires accepted condition before production approval");
        for(var expected:s.expectedCounts.entrySet())if(s.data.get(expected.getKey())==null||number(s.data.get(expected.getKey()))!=expected.getValue())errors.add(expected.getKey()+" must equal ordered quantity "+expected.getValue());
        return errors;
    }
    public static boolean act(Group g,String trackKey,String stageKey,Action a,long actor,boolean osa,Instant now,String proof){
        if(a==null||a.requestId()==null||a.action()==null||!Set.of("SAVE","COMPLETE","APPROVE","REQUEST_CHANGES","REOPEN","CLAIM").contains(a.action()))throw bad("Action and requestId are required");
        Track t=track(g,trackKey);Stage s=t.stages.stream().filter(x->x.key.equals(stageKey)).findFirst().orElseThrow(()->missing("Stage not found"));
        String identity=canonical(List.of(trackKey,stageKey,a.action(),a.expectedVersion(),a.values()==null?Map.of():a.values(),a.comment()==null?"":a.comment()));var receipt=g.requests.get(a.requestId().toString());if(receipt!=null){if(!receipt.identity().equals(identity)||receipt.actor()!=actor)throw conflict("requestId already has another payload");return false;}
        if(s.version!=a.expectedVersion())throw conflict("Stage changed; reload before applying the action");
        if(g.designWrites.values().stream().anyMatch(w->"PENDING".equals(w.get("state"))))throw conflict("Artwork is awaiting Catalogue receipt resolution");
        if(Set.of("APPROVE","REQUEST_CHANGES","REOPEN").contains(a.action())&&!osa)throw forbidden("Exact Operator Superadmin is required");
        if(a.action().equals("REOPEN")){if(s.status.equals("LOCKED"))throw conflict("Locked future work cannot be reopened");if(a.comment()==null||a.comment().isBlank())throw bad("Reopen reason is required");int start=t.stages.indexOf(s);for(int i=start;i<t.stages.size();i++){var reset=t.stages.get(i);reset.status="LOCKED";reset.data.clear();reset.approvalProof=null;reset.version++;reset.startedAt=null;reset.dueAt=null;}activate(s,now,g.timeZone);}
        else {
            if(!s.status.equals("ACTIVE"))throw conflict("Only the current active stage may be changed");
            if(a.action().equals("CLAIM")){if(t.assigneeUserId!=null&&t.assigneeUserId!=actor&&!osa)throw forbidden("Track is already assigned");t.assigneeUserId=actor;}
            else {
                if(!osa&&!Objects.equals(t.assigneeUserId,actor))throw forbidden("Assigned Operations user is required");
                if(a.action().equals("REQUEST_CHANGES")){if(s.approvalRole==null||a.comment()==null||a.comment().isBlank())throw bad("A review stage and change reason are required");int index=t.stages.indexOf(s),target=0;for(int i=index-1;i>=0;i--)if(t.stages.get(i).key.equals("DESIGNING")){target=i;break;}for(int i=target;i<t.stages.size();i++){var reset=t.stages.get(i);reset.status="LOCKED";reset.data.clear();reset.approvalProof=null;reset.version++;reset.startedAt=null;reset.dueAt=null;}activate(t.stages.get(target),now,g.timeZone);}
                else {
                    if(a.values()!=null)for(var value:a.values().entrySet()){var f=s.fields.stream().filter(x->x.key().equals(value.getKey())).findFirst();var check=s.checks.stream().anyMatch(x->x.key().equals(value.getKey()));if(f.isEmpty()&&!check)throw bad("Unknown or owner-only field "+value.getKey());if(value.getValue()!=null){if(f.isPresent())validateValue(f.get(),value.getValue());else if(!(value.getValue() instanceof Boolean))throw bad("Checklist values must be booleans");}s.data.put(value.getKey(),value.getValue());}
                    if(Boolean.TRUE.equals(s.data.get("pastingCompleted")))for(var f:s.fields)if(f.key().startsWith("received_")||f.key().startsWith("receiptCondition_")||f.key().startsWith("receiptEvidence_")){Object value=s.data.get(f.key());if(value==null)throw bad("Receipt count, accepted condition and evidence are required before pasting");validateValue(f,value);if(f.key().startsWith("receiptCondition_")&&!"ACCEPTED".equals(value))throw bad("Accepted receipt condition is required before pasting");if(s.expectedCounts.containsKey(f.key())&&number(value)!=s.expectedCounts.get(f.key()))throw bad("Received quantity must equal the corresponding ordered school supplied quantity before pasting");}
                    if(!a.action().equals("SAVE")){
                        if(s.approvalRole!=null&&!a.action().equals("APPROVE"))throw forbidden("This stage requires exact Operator Superadmin approval");if(s.approvalRole==null&&a.action().equals("APPROVE"))throw bad("This stage has no approval milestone");
                        var failures=errors(g,t,s);if(!failures.isEmpty())throw bad(String.join("; ",failures));
                        if(Set.of("DESIGN_SUBMISSION","HEAD_APPROVAL","SAMPLE_VERIFICATION").contains(s.key)&&(proof==null||proof.isBlank()))throw bad("Actual current member artwork is required");
                        if(a.action().equals("APPROVE")){s.approvalProof=proof+":"+t.designGeneration;s.data.put("approvedBy",actor);s.data.put("approvedAt",now.toString());}
                        s.status="COMPLETED";int index=t.stages.indexOf(s);if(index+1<t.stages.size())activate(t.stages.get(index+1),now,g.timeZone);
                    }
                }
            }s.version++;
        }
        t.version++;g.version++;g.status=g.tracks.stream().allMatch(x->x.stages.stream().allMatch(y->y.status.equals("COMPLETED")))?"COMPLETED":"IN_PROGRESS";
        g.history.add(new History(UUID.randomUUID(),trackKey,stageKey,a.action(),actor,now,Map.of("comment",a.comment()==null?"":a.comment(),"values",a.values()==null?Map.of():new LinkedHashMap<>(a.values()))));g.requests.put(a.requestId().toString(),new Receipt(identity,actor));return true;
    }
    static void activate(Stage s,Instant now,String zone){s.status="ACTIVE";s.startedAt=now;s.dueAt=Sla.dueAt(now,s.slaHours==null?null:Sla.hours(s.slaHours),ZoneId.of(zone));}
    static void validateValue(Field f,Object value){try{switch(f.type()){case "TEXT"->{if(!(value instanceof String)||value.toString().length()>4000)throw bad("Text required");}case "URL"->{var uri=java.net.URI.create(value.toString());if(!Set.of("https","http").contains(uri.getScheme())||uri.getHost()==null)throw bad("An HTTP(S) evidence URL is required");}case "DATE"->LocalDate.parse(value.toString());case "NUMBER"->{if(!(value instanceof Number)||number(value)<0||number(value)!=Math.floor(number(value))||number(value)>Integer.MAX_VALUE)throw bad("Whole nonnegative count required");}case "CHECKBOX"->{if(!(value instanceof Boolean))throw bad("Boolean required");}case "SELECT"->{if(f.options()==null||!f.options().contains(value.toString()))throw bad("Unknown selection");}default->throw bad("Unknown field type");}}catch(ResponseStatusException e){throw e;}catch(RuntimeException e){throw bad("Invalid "+f.key());}}
    public static void validateProfile(Profile baseline,List<StageDefinition> proposed){
        if(proposed==null||proposed.size()!=baseline.stages().size())throw bad("Protected milestone sequence cannot be removed");
        for(int i=0;i<proposed.size();i++){var old=baseline.stages().get(i);var next=proposed.get(i);if(next==null||!old.key().equals(next.key())||!Objects.equals(old.approvalRole(),next.approvalRole())||next.title()==null||next.title().isBlank()||next.title().length()>200)throw bad("Protected milestone identity/reviewer cannot change");if(next.slaHours()!=null&&(next.slaHours()<1||next.slaHours()>10000))throw bad("SLA hours must be 1..10000 or null");
            if(next.fields()==null||next.checks()==null||!next.fields().containsAll(old.fields())||!next.checks().containsAll(old.checks()))throw bad("Protected typed fields and required checks cannot be removed");Set<String> keys=new HashSet<>();for(var f:next.fields()){if(f==null||!f.key().matches("[A-Za-z][A-Za-z0-9_]{0,80}")||!keys.add(f.key())||!Set.of("TEXT","URL","DATE","NUMBER","SELECT","CHECKBOX").contains(f.type())||f.type().equals("SELECT")&&(f.options()==null||f.options().isEmpty()))throw bad("Invalid or duplicate typed control");}for(var c:next.checks())if(c==null||!c.key().matches("[A-Za-z][A-Za-z0-9_]{0,80}")||!keys.add(c.key()))throw bad("Invalid or duplicate check");
        }
    }
    static Map<String,Object> selections(Map<String,Object> line){var result=new LinkedHashMap<String,Object>(map(line.get("attributes")));result.putAll(codes(map(line.get("optionSelections"))));return result;}
    static Map<String,Object> codes(Map<String,Object> raw){var result=new LinkedHashMap<String,Object>();raw.forEach((key,value)->result.put(key,value instanceof Map<?,?> map?map.get("code"):value));return result;}
    @SuppressWarnings("unchecked") static Map<String,Object> map(Object value){return value instanceof Map<?,?>?(Map<String,Object>)value:Map.of();}
    static int positiveWhole(Object value){double n=number(value);if(!Double.isFinite(n)||n<=0||n!=Math.floor(n)||n>Integer.MAX_VALUE)throw bad("Positive whole bookCount required");return (int)n;}
    static double number(Object value){try{return Double.parseDouble(String.valueOf(value));}catch(Exception e){return Double.NaN;}}
    public static String canonical(Object value){return tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(sorted(value));}
    private static Object sorted(Object value){if(value instanceof Map<?,?> map){var result=new TreeMap<String,Object>();map.forEach((k,v)->result.put(String.valueOf(k),sorted(v)));return result;}if(value instanceof Collection<?> list)return list.stream().map(ProductionExecution::sorted).toList();return value;}
    public static ResponseStatusException bad(String reason){return new ResponseStatusException(HttpStatus.BAD_REQUEST,reason);}
    public static ResponseStatusException conflict(String reason){return new ResponseStatusException(HttpStatus.CONFLICT,reason);}
    public static ResponseStatusException forbidden(String reason){return new ResponseStatusException(HttpStatus.FORBIDDEN,reason);}
    public static ResponseStatusException missing(String reason){return new ResponseStatusException(HttpStatus.NOT_FOUND,reason);}
}
