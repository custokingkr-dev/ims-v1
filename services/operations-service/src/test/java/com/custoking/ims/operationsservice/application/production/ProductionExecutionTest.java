package com.custoking.ims.operationsservice.application.production;

import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.custoking.ims.operationsservice.application.production.ProductionExecution.*;

class ProductionExecutionTest {
    static final Instant NOW=Instant.parse("2026-12-16T00:00:00Z");
    static final String LINE=UUID.randomUUID().toString();
    static Map<String,Object> facts(String category,String... types){
        var lines=new ArrayList<Map<String,Object>>();
        for(String type:types)lines.add(Map.of("lineKey",UUID.randomUUID().toString(),"lineNo",lines.size()+1,"bookCount",2,"optionSelections",Map.of("TIE_TYPE",type,"LENGTH","14"),"attributes",Map.of()));
        if(types.length==0)lines.add(Map.of("lineKey",LINE,"lineNo",1,"bookCount",2,"optionSelections",Map.of("STICKER_ONLY","YES"),"attributes",Map.of()));
        return Map.of("schemaVersion",1,"categoryCode",category,"lines",lines,"orderSelections",Map.of());
    }
    static Group group(String category,String...types){return create("TEST",1,category,"TEST","School",NOW,"Asia/Kolkata",10L,facts(category,types),defaults(),0);}
    @Test void capturesAllFivePathsAndUsesLongestPath(){
        assertEquals(List.of(9,9,5,7,7),defaults().stream().map(p->p.stages().size()).toList());
        var g=group("TIES","READYMADE","CLOTH","SATIN_WITH_LOGO");
        assertEquals(List.of("READYMADE","COTTON","SATIN"),g.tracks.stream().map(t->t.key).toList());
        assertEquals(6,g.orderedCount);
        assertEquals(NOW.plus(Duration.ofHours(198)).atZone(ZoneId.of(g.timeZone)).toLocalDate(),estimate(g));
        g.requiredByDate="2027-01-01";assertEquals(LocalDate.parse("2027-01-01"),estimate(g));
    }
    @Test void rejectsUnknownTypeAndDuplicateLineIdentity(){
        assertThrows(RuntimeException.class,()->group("TIES","UNKNOWN"));
        var f=new LinkedHashMap<>(facts("TROPHIES"));f.put("lines",List.of(((List<?>)f.get("lines")).getFirst(),((List<?>)f.get("lines")).getFirst()));
        assertThrows(RuntimeException.class,()->create("TEST",1,"TROPHIES","T","S",NOW,"UTC",10L,f,defaults(),0));
    }
    @Test void completionRequiresChecksAndSiblingVersionsAreIndependent(){
        var g=group("TIES","READYMADE","CLOTH");var a=g.tracks.getFirst();var b=g.tracks.get(1);
        assertFalse(errors(g,a,a.stages.getFirst()).isEmpty());
        act(g,a.key,"ORDER_DETAILS",new Action("COMPLETE",0,UUID.randomUUID(),Map.of("specificationsVerified",true,"designsVerified",true,"schoolContextVerified",true),null),10,false,NOW,"proof");
        assertEquals(1,g.version);assertEquals(0,b.stages.getFirst().version);assertEquals("IN_PROGRESS",g.status);
        act(g,b.key,"ORDER_DETAILS",new Action("COMPLETE",0,UUID.randomUUID(),Map.of("specificationsVerified",true,"designsVerified",true,"schoolContextVerified",true),null),10,false,NOW,"proof");
        assertEquals(2,g.version);assertEquals("PRODUCTION_PLANNING",a.stages.get(1).key);
    }
    @Test void actionRetryIsIdempotentAndChangedPayloadConflicts(){
        var g=group("TROPHIES");var id=UUID.randomUUID();var action=new Action("SAVE",0,id,Map.of("specificationsVerified",true),null);
        act(g,"STANDARD","ORDER_DETAILS",action,10,false,NOW,"p");act(g,"STANDARD","ORDER_DETAILS",action,10,false,NOW,"p");assertEquals(1,g.version);assertEquals(1,g.history.size());
        assertThrows(RuntimeException.class,()->act(g,"STANDARD","ORDER_DETAILS",new Action("SAVE",0,id,Map.of(),null),10,false,NOW,"p"));
    }
    @Test void schoolSuppliedTrophyRequiresReceiptBeforePasting(){
        var g=group("TROPHIES");var t=g.tracks.getFirst();var s=t.stages.stream().filter(x->x.key.equals("PRODUCTION_FOLLOWUP")).findFirst().orElseThrow();
        assertTrue(s.checks.stream().anyMatch(c->c.key().equals("schoolItemsReceived")));
        assertFalse(s.checks.stream().anyMatch(c->c.key().equals("hardwarePurchased")));
        assertTrue(errors(g,t,s).stream().anyMatch(e->e.contains("schoolItemsReceived")));
    }
    @Test void approvalsRequireExactRoleAndWholeLineCounts(){
        var g=group("TIES","READYMADE");var t=g.tracks.getFirst();var s=t.stages.stream().filter(x->x.key.equals("COUNT_VALIDATION")).findFirst().orElseThrow();
        for(var previous:t.stages){previous.status=previous==s?"ACTIVE":"COMPLETED";if(previous==s)break;}
        var values=new LinkedHashMap<String,Object>();s.checks.forEach(c->values.put(c.key(),true));s.fields.forEach(f->values.put(f.key(),1));
        assertThrows(RuntimeException.class,()->act(g,t.key,s.key,new Action("APPROVE",0,UUID.randomUUID(),values,null),1,false,NOW,"p"));
        assertThrows(RuntimeException.class,()->act(g,t.key,s.key,new Action("APPROVE",0,UUID.randomUUID(),values,null),1,true,NOW,"p"));
        s.fields.forEach(f->values.put(f.key(),2));act(g,t.key,s.key,new Action("APPROVE",0,UUID.randomUUID(),values,null),1,true,NOW,"p");assertEquals("COMPLETED",s.status);
    }
    @Test void previewCannotRemoveProtectedReviewOrChecks(){
        var p=defaults().getFirst();var changed=new ArrayList<>(p.stages());changed.remove(4);
        assertThrows(RuntimeException.class,()->validateProfile(p,changed));
    }
    @Test void schoolReceiptRequiresExactQuantityConditionAndEvidence(){var g=group("TROPHIES");var t=g.tracks.getFirst();var s=t.stages.stream().filter(x->x.key.equals("PRODUCTION_FOLLOWUP")).findFirst().orElseThrow();assertTrue(s.fields.stream().anyMatch(f->f.key().equals("received_"+LINE)));assertTrue(s.fields.stream().anyMatch(f->f.key().equals("receiptEvidence_"+LINE)));assertTrue(s.fields.stream().anyMatch(f->f.key().equals("receiptCondition_"+LINE)));}
    @Test void nonfiniteCountsAreRejected(){var f=new LinkedHashMap<>(facts("TROPHIES"));var lines=new ArrayList<Map<String,Object>>();var line=new LinkedHashMap<>((Map<String,Object>)((List<?>)f.get("lines")).getFirst());line.put("bookCount","NaN");lines.add(line);f.put("lines",lines);assertThrows(RuntimeException.class,()->create("TEST",1,"TROPHIES","T","S",NOW,"UTC",10L,f,defaults(),0));}
    @Test void cannotReopenLockedFutureStageOrConfirmPastingBeforeReceipt(){var g=group("TROPHIES");assertThrows(RuntimeException.class,()->act(g,"STANDARD","FINAL_APPROVAL",new Action("REOPEN",0,UUID.randomUUID(),Map.of(),"skip"),1,true,NOW,null));var t=g.tracks.getFirst();t.stages.getFirst().status="COMPLETED";var s=t.stages.stream().filter(st->st.key.equals("PRODUCTION_FOLLOWUP")).findFirst().orElseThrow();s.status="ACTIVE";assertThrows(RuntimeException.class,()->act(g,"STANDARD",s.key,new Action("SAVE",0,UUID.randomUUID(),Map.of("pastingCompleted",true),null),10,false,NOW,null));}
    @Test void consumesCanonicalNestedOptionsAndTypedAttributes(){var line=Map.<String,Object>of("lineKey",LINE,"lineNo",7,"bookCount",3,"optionSelections",Map.of("TIE_TYPE",Map.of("code","CLOTH","label","Cotton stitched"),"LENGTH",Map.of("code","14","label","14 inch")),"attributes",Map.of("CATEGORY_TEXT","Junior"));var facts=Map.<String,Object>of("schemaVersion",1,"categoryCode","TIES","orderSelections",Map.of(),"lines",List.of(line));var g=create("TEST",1,"TIES","T","S",NOW,"UTC",10L,facts,defaults(),0);assertEquals("COTTON",g.tracks.getFirst().key);assertTrue(g.tracks.getFirst().stages.stream().flatMap(stage->stage.fields.stream()).filter(field->field.key().startsWith("count_")).allMatch(field->field.label().endsWith("7")));}
    @Test void mixedMedalComponentsUseOnlySchoolSuppliedRelevantSubset(){var one=Map.<String,Object>of("lineKey",LINE,"lineNo",1,"bookCount",3,"optionSelections",Map.of("GOLD_STICKER_ONLY",Map.of("code","YES"),"SILVER_STICKER_ONLY",Map.of("code","NO"),"RIBBON_TYPE",Map.of("code","SATIN_HALF_INCH"),"HOOK_NEEDED",Map.of("code","YES")),"attributes",Map.of("GOLD_QTY",1,"SILVER_QTY",2,"BRONZE_QTY",0));var two=Map.<String,Object>of("lineKey",UUID.randomUUID().toString(),"lineNo",2,"bookCount",4,"optionSelections",Map.of("GOLD_STICKER_ONLY",Map.of("code","YES"),"RIBBON_TYPE",Map.of("code","SATIN_HALF_INCH"),"HOOK_NEEDED",Map.of("code","NO")),"attributes",Map.of("GOLD_QTY",4,"SILVER_QTY",0,"BRONZE_QTY",0));var facts=Map.<String,Object>of("schemaVersion",1,"categoryCode","MEDALS","lines",List.of(one,two),"orderSelections",Map.of("RIBBON_SOURCE",Map.of("code","SCHOOL"),"HOOK_SOURCE",Map.of("code","SCHOOL")));var g=create("TEST",1,"MEDALS","T","S",NOW,"UTC",10L,facts,defaults(),0);var stage=g.tracks.getFirst().stages.stream().filter(st->st.key.equals("PRODUCTION_FOLLOWUP")).findFirst().orElseThrow();assertEquals(5,stage.expectedCounts.get("received_RIBBON"));assertEquals(1,stage.expectedCounts.get("received_HOOK"));assertTrue(stage.checks.stream().anyMatch(check->check.key().equals("ribbonPurchased")));assertTrue(stage.checks.stream().anyMatch(check->check.key().equals("hookPurchased")));}
    @Test void damagedReceiptCanBeRecordedWithoutAllowingPasting(){var g=group("TROPHIES");var t=g.tracks.getFirst();t.stages.getFirst().status="COMPLETED";var s=t.stages.stream().filter(stage->stage.key.equals("PRODUCTION_FOLLOWUP")).findFirst().orElseThrow();s.status="ACTIVE";act(g,t.key,s.key,new Action("SAVE",s.version,UUID.randomUUID(),Map.of("receiptCondition_"+LINE,"DAMAGED","received_"+LINE,1),null),10,false,NOW,null);assertEquals("DAMAGED",s.data.get("receiptCondition_"+LINE));assertTrue(errors(g,t,s).stream().anyMatch(error->error.contains("accepted condition")));assertThrows(RuntimeException.class,()->act(g,t.key,s.key,new Action("SAVE",s.version,UUID.randomUUID(),Map.of("pastingCompleted",true),null),10,false,NOW,null));}
}
