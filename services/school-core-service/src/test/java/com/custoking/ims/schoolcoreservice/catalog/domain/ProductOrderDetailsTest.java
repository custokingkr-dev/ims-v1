package com.custoking.ims.schoolcoreservice.catalog.domain;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;

class ProductOrderDetailsTest {
    @Test void certificatesUseFrozenCategorySizeAndPaperLabelsWithoutPrivateAttributes() {
        var details=details("CERTIFICATES",Map.of("CATEGORY",choice("GENERIC","Original generic"),
                "SIZE",choice("A4","Original A4"),"GSM",choice("GSM_300","300 gsm")),Map.of("internalSecret","private"));
        assertThat(details).isNotNull();
        assertThat(values(details)).containsExactly("Original generic","Original A4","300 gsm");
        assertThat(codes(details)).containsExactly("CATEGORY","SIZE","GSM");
        assertThat(details.toString()).doesNotContain("internalSecret","private");
        assertThat(details.designFileLink()).isEqualTo("https://example.invalid/saved-design");
    }

    @Test void reportCardsUseTheirSavedFormatAndFoldingChoices() {
        var details=details("REPORT_CARDS",Map.of("SIZE",choice("A5","A5"),"INNER_PAGES",choice("P8","8"),"FOLDING",choice("YES","Yes")),Map.of());
        assertThat(details).isNotNull();
        assertThat(codes(details)).containsExactly("SIZE","INNER_PAGES","FOLDING");
        assertThat(values(details)).containsExactly("A5","8","Yes");
    }

    @Test void brochuresKeepFreeTextMeasurementsAndExplicitMissingSpecifications() {
        var details=details("BROCHURES",Map.of(),Map.of("HEIGHT_AFTER_FOLDING","8.5 in","WIDTH_AFTER_FOLDING","11 in", "BROCHURE_TYPE","Tri-fold", "INNER_PAPER_GSM","130", "FOLD_COUNT","2"));
        assertThat(details).isNotNull();
        assertThat(codes(details)).containsExactly("HEIGHT_AFTER_FOLDING","WIDTH_AFTER_FOLDING","BROCHURE_TYPE","HEIGHT_BEFORE_FOLDING","WIDTH_BEFORE_FOLDING","INNER_PAPER_GSM","INNER_PAGES","FOLD_COUNT","OUTER_PAPER_TYPE","OUTER_PAPER_THICKNESS");
        assertThat(values(details)).containsExactly("8.5 in","11 in","Tri-fold",null,null,"130",null,"2",null,null);
        assertThat(details.lines().getFirst().fields()).allSatisfy(f->assertThat(f.unit()).isNull());
    }

    @Test void standeesUseTypedFeetAndSavedTypeRatherThanFlattenedDescriptions() {
        var details=details("STANDEES",Map.of(),Map.of("STANDEE_TYPE","Roll-up","HEIGHT_FT",new BigDecimal("6.50"),"WIDTH_FT",2.5,"FLEX_TYPE","Star flex","description","wrong prose"));
        assertThat(details).isNotNull();
        assertThat(codes(details)).containsExactly("STANDEE_TYPE","HEIGHT_FT","WIDTH_FT","FLEX_TYPE");
        assertThat(values(details)).containsExactly("Roll-up","6.5","2.5","Star flex");
        assertThat(details.lines().getFirst().fields().get(1).unit()).isEqualTo("ft");
        assertThat(details.toString()).doesNotContain("wrong prose");
    }

    @Test void fluteBoardDimensionsAndQuantitiesStayBoundToTheirOwnLines() {
        var details=ProductOrderDetails.from("FLUTE_BOARDS",Map.of(),List.of(
                line(1,200,Map.of(),Map.of("HEIGHT_FT",1,"WIDTH_FT",1.5)),
                line(2,50,Map.of(),Map.of("HEIGHT_FT",new BigDecimal("4.00"),"WIDTH_FT",3)),
                line(3,7,Map.of(),Map.of())));
        assertThat(details.lines()).extracting(ProductOrderDetails.ProductLine::quantity).containsExactly(200,50,7);
        assertThat(values(details)).containsExactly("1","1.5");
        assertThat(details.lines().get(1).fields()).extracting(ProductOrderDetails.ProductField::value).containsExactly("4","3");
        assertThat(details.lines().get(2).fields()).allSatisfy(f->assertThat(f.value()).isNull());
    }

    @Test void missingCertificateChoicesRemainExplicitAndUnrelatedCategoriesStayUnchanged() {
        var missing=details("CERTIFICATES",Map.of(),Map.of("unknownPrice",100000));
        assertThat(missing).isNotNull();assertThat(values(missing)).containsExactly(null,null,null);
        for(String category:List.of("NOTEBOOKS","BILLBOOKS","TROPHIES","OTHER")) {
            assertThat(ProductOrderDetails.from(category,Map.of(),List.of(line(1,5,Map.of(),Map.of("secret","private"))))).isNull();
        }
    }
    private static ProductOrderDetails details(String category,Map<String,Object> choices,Map<String,Object> attributes) {
        return ProductOrderDetails.from(category,Map.of("DESIGN_FILE_LINK","https://example.invalid/saved-design"),List.of(line(1,20,choices,attributes)));
    }
    private static Map<String,Object> choice(String code,String label) {return Map.of("code",code,"label",label);}
    private static Map<String,Object> line(int number,int quantity,Map<String,Object> choices,Map<String,Object> attributes) {
        return Map.of("lineNo",number,"bookCount",quantity,"pageCount",1,"optionSelections",choices,"attributes",attributes);
    }
    private static List<String> values(ProductOrderDetails details) {return details.lines().getFirst().fields().stream().map(ProductOrderDetails.ProductField::value).toList();}
    private static List<String> codes(ProductOrderDetails details) {return details.lines().getFirst().fields().stream().map(ProductOrderDetails.ProductField::code).toList();}
}
