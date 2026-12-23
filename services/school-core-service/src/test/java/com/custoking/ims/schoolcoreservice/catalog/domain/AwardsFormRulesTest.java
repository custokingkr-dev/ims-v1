package com.custoking.ims.schoolcoreservice.catalog.domain;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.custoking.ims.schoolcoreservice.catalog.domain.ProductFormRuleEngine.*;

class AwardsFormRulesTest {
    private final ProductFormRuleEngine engine = new ProductFormRuleEngine();
    public static Map<String,Object> definition(String category) {
        var groups = new ArrayList<Map<String,Object>>();
        if(category.equals("MEDALS")) {
            groups.add(typed("AWARD_TEXT","TEXT",true));
            for(String color:List.of("GOLD","SILVER","BRONZE")) {
                groups.add(typed(color+"_QTY","INTEGER",true));
                groups.add(choice(color+"_STICKER_ONLY",false,"LINE","YES","NO"));
            }
            groups.add(choice("RIBBON_TYPE",true,"LINE","SATIN_HALF_INCH","SATIN_1_INCH","SATIN_2_INCH","MULTICOLOR_12_MM","MULTICOLOR_16_MM","MULTICOLOR_20_MM"));
            groups.add(choice("HOOK_NEEDED",true,"LINE","YES","NO"));
            groups.add(choice("RIBBON_SOURCE",false,"ORDER","SCHOOL","CUSTOKING"));
            groups.add(choice("HOOK_SOURCE",false,"ORDER","SCHOOL","CUSTOKING"));
        } else if(category.equals("TROPHIES")) {
            groups.add(choice("VARIANT",true,"LINE","T_9256_A"));
            groups.add(typed("AWARD_TEXT","TEXT",true));
            groups.add(choice("STICKER_ONLY",true,"LINE","YES","NO"));
        } else {
            groups.add(choice("TIE_TYPE",true,"LINE","CLOTH","SATIN","SATIN_WITH_LOGO","READYMADE"));
            groups.add(choice("LENGTH",true,"LINE","LEN_10","LEN_11","LEN_12","LEN_14","LEN_16","LONG_TIE"));
            groups.add(typed("CATEGORY_TEXT","TEXT",false));
        }
        return row("category",row("code",category,"paged",false,"productionProfile","AWARDS_V1"),"groups",groups);
    }
    private static Map<String,Object> typed(String code,String type,boolean required){return row("code",code,"label",code,"scope","LINE","inputType",type,"required",required);}
    private static Map<String,Object> choice(String code,boolean required,String scope,String...options){return row("code",code,"label",code,"scope",scope,"inputType","SELECT","required",required,"options",Arrays.stream(options).map(o->row("code",o,"label",o,"specStatus","CONFIRMED")).toList());}
    private Map<String,Object> medal(Object gold,Object silver,Object bronze){return row("selections",row("AWARD_TEXT","Winner\nGrade X","GOLD_QTY",gold,"SILVER_QTY",silver,"BRONZE_QTY",bronze,"GOLD_STICKER_ONLY","YES","RIBBON_TYPE","SATIN_1_INCH","HOOK_NEEDED","YES"));}
    @Test void medalsDeriveCountAcceptZeroAndRequireApplicableSources(){
        var line=medal(4,0,0);
        assertThrows(ProductFormValidationException.class,()->engine.normalise(definition("MEDALS"),Map.of(),List.of(line)));
        var result=engine.normalise(definition("MEDALS"),Map.of("RIBBON_SOURCE","SCHOOL","HOOK_SOURCE","CUSTOKING"),List.of(line));
        assertEquals(4,result.lines().getFirst().get("bookCount"));
        assertEquals(0,map(result.lines().getFirst().get("attributes")).get("SILVER_QTY"));
    }
    @Test void medalCountsRejectBlankFractionOverflowZeroAndTamperedTotal(){
        for(Object n:List.of("",1.2,"2147483648",-1,0))assertThrows(ProductFormValidationException.class,()->engine.normalise(definition("MEDALS"),Map.of(),List.of(medal(n,0,0))));
        var bad=medal(4,0,0);bad.put("bookCount",5);
        assertThrows(ProductFormValidationException.class,()->engine.normalise(definition("MEDALS"),Map.of("RIBBON_SOURCE","SCHOOL","HOOK_SOURCE","SCHOOL"),List.of(bad)));
    }
    @Test void trophyRowsKeepSeparateAwardsAndFlagsAndOldSnapshotsRemainValid(){
        var a=row("selections",row("VARIANT","T_9256_A","AWARD_TEXT","First","STICKER_ONLY","YES"),"bookCount",2);
        var b=row("selections",row("VARIANT","T_9256_A","AWARD_TEXT","Second","STICKER_ONLY","NO"),"bookCount",3);
        var result=engine.normalise(definition("TROPHIES"),Map.of(),List.of(a,b));
        assertEquals(List.of("First","Second"),result.lines().stream().map(l->map(l.get("attributes")).get("AWARD_TEXT")).toList());
        var old=row("category",row("code","TROPHIES","paged",false),"groups",List.of(choice("VARIANT",true,"LINE","T_9256_A")));
        assertDoesNotThrow(()->engine.normalise(old,Map.of(),List.of(row("selections",Map.of("VARIANT","T_9256_A"),"bookCount",1))));
    }
    @Test void productionRequirementsRemainAuthoritativeWhenCatalogueRequiredFlagsAreRelaxed(){
        var trophy=definition("TROPHIES");maps(trophy.get("groups")).forEach(g->g.put("required",false));
        assertThrows(ProductFormValidationException.class,()->engine.normalise(trophy,Map.of(),List.of(row("selections",Map.of("VARIANT","T_9256_A"),"bookCount",1))));
        var tie=definition("TIES");maps(tie.get("groups")).forEach(g->g.put("required",false));
        assertThrows(ProductFormValidationException.class,()->engine.normalise(tie,Map.of(),List.of(row("selections",Map.of("TIE_TYPE","READYMADE"),"bookCount",1))));
        var medal=definition("MEDALS");maps(medal.get("groups")).forEach(g->g.put("required",false));
        assertThrows(ProductFormValidationException.class,()->engine.normalise(medal,Map.of(),List.of(row("selections",Map.of("GOLD_QTY",1,"SILVER_QTY",0,"BRONZE_QTY",0,"GOLD_STICKER_ONLY","NO")))));
    }
}
