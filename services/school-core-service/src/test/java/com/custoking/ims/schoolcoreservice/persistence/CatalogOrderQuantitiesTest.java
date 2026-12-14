package com.custoking.ims.schoolcoreservice.persistence;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class CatalogOrderQuantitiesTest {
    @Test void quantityOnlyFormsKeepDistinctSubItemsAndTheOriginalCounts() {
        var answer=CatalogOrderFormService.quantities(Map.of("groups",List.of()),List.of(
            Map.of("lineNo",1,"optionSelections",Map.of(),"attributes",Map.of(),"bookCount",3,"pageCount",1),
            Map.of("lineNo",2,"optionSelections",Map.of(),"attributes",Map.of(),"bookCount",7,"pageCount",1)));
        assertThat(((Number)answer.get("total")).intValue()).isEqualTo(10);
        var lines=(List<?>)answer.get("lines");assertThat(lines).hasSize(2);
        assertThat(((Map<?,?>)lines.get(0)).get("label")).isEqualTo("Sub Item 1");
        assertThat(((Map<?,?>)lines.get(1)).get("label")).isEqualTo("Sub Item 2");
        assertThat(((Map<?,?>)lines.get(0)).get("quantity")).isEqualTo(3);
        assertThat(((Map<?,?>)lines.get(1)).get("quantity")).isEqualTo(7);
    }
}
