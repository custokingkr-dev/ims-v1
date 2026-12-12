package com.custoking.ims.schoolcoreservice.catalog.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.custoking.ims.schoolcoreservice.catalog.domain.ProductFormRuleEngine.*;
import static org.assertj.core.api.Assertions.*;

class PrintOrderDetailsRulesTest {
    private final ProductFormRuleEngine rules = new ProductFormRuleEngine();

    @Test
    void customSlipsMustBePresentWhenCustomIsSelected() {
        for (Object absent : new Object[]{null, "", "  "}) {
            var selected = row("SLIPS_PER_PAGE", "CUSTOM");
            if (absent != null) selected.put("SLIPS_PER_PAGE_CUSTOM", absent);
            assertThatThrownBy(() -> normalize(selected)).isInstanceOfSatisfying(ProductFormValidationException.class,
                    refusal -> assertThat(refusal.fieldErrors()).containsKey("lines[0].selections.SLIPS_PER_PAGE_CUSTOM"));
        }
    }

    @Test
    void customSlipsRoundTripAsAPositiveExactIntegerAndResolveInTheBillBookSummary() {
        for (Object value : List.of("7", 7, "2147483647")) {
            var line = normalize(row("SLIPS_PER_PAGE", "CUSTOM", "SLIPS_PER_PAGE_CUSTOM", value));
            int expected = Integer.parseInt(value.toString());
            assertThat(map(line.get("attributes"))).containsEntry("SLIPS_PER_PAGE_CUSTOM", expected);
            assertThat(BillBookDetails.from(Map.of(), List.of(line)).lines().getFirst().slipsPerPage()).isEqualTo(expected);
        }
    }

    @Test
    void customSlipsRejectFractionsZeroNegativesNonNumbersAndOverflow() {
        for (Object value : List.of("0", "-1", "1.5", "lots", "2147483648", 0, -1, 1.5)) {
            assertThatThrownBy(() -> normalize(row("SLIPS_PER_PAGE", "CUSTOM", "SLIPS_PER_PAGE_CUSTOM", value)))
                    .isInstanceOfSatisfying(ProductFormValidationException.class,
                            refusal -> assertThat(refusal.fieldErrors()).containsKey("lines[0].selections.SLIPS_PER_PAGE_CUSTOM"));
        }
    }

    @Test
    void anIrrelevantCustomValueDoesNotLeakIntoFixedSlipsOrPreventSaving() {
        var line = normalize(row("SLIPS_PER_PAGE", "S6", "SLIPS_PER_PAGE_CUSTOM", "irrelevant stale value"));
        assertThat(map(line.get("attributes"))).doesNotContainKey("SLIPS_PER_PAGE_CUSTOM");
        assertThat(BillBookDetails.from(Map.of(), List.of(line)).lines().getFirst().slipsPerPage()).isEqualTo(6);
        var historical = row("lineNo", 1, "bookCount", 3, "attributes", row("SLIPS_PER_PAGE_CUSTOM", 99),
                "optionSelections", row("SLIPS_PER_PAGE", row("code", "S2", "label", "2"),
                        "NUMBERING_BASED_ON", row("code", "SLIPS_AND_PAGES", "label", "Slips and pages")));
        var details = BillBookDetails.from(Map.of(), List.of(historical)).lines().getFirst();
        assertThat(details.slipsPerPage()).isEqualTo(2);
        assertThat(details.numberingBasedOn()).isEqualTo("Slips and pages");
    }

    private Map<String, Object> normalize(Map<String, Object> selected) {
        var definition = row("category", row("code", "BILLBOOKS", "paged", false), "groups", List.of(
                row("categoryCode", "BILLBOOKS", "code", "SLIPS_PER_PAGE", "label", "Slips per page", "scope", "LINE",
                        "inputType", "SELECT", "required", true, "options", List.of(
                                row("code", "S6", "label", "6", "specStatus", "CONFIRMED"),
                                row("code", "CUSTOM", "label", "Custom", "specStatus", "CONFIRMED"))),
                row("categoryCode", "BILLBOOKS", "code", "SLIPS_PER_PAGE_CUSTOM", "label", "Custom slips per page",
                        "scope", "LINE", "inputType", "INTEGER", "required", false, "options", List.of())),
                "rules", List.of(), "dependencies", List.of());
        return rules.normalise(definition, Map.of(), List.of(row("selections", selected, "bookCount", 3, "pageCount", 1)))
                .lines().getFirst();
    }
}
