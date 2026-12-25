package com.custoking.ims.schoolcoreservice.catalog.domain;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QuotationDraftTest {
    private static Map<String, Object> line(Object description, Object quantity, Object rate) {
        Map<String, Object> line = new HashMap<>();
        line.put("description", description);
        line.put("quantity", quantity);
        line.put("ratePaise", rate);
        return line;
    }

    private static Map<String, Object> body() {
        Map<String, Object> body = new HashMap<>();
        body.put("buyerName", "Sunrise Public School");
        body.put("gstMode", "CGST_SGST");
        body.put("gstRate", 18);
        body.put("lines", new ArrayList<>(List.of(line("Notebooks", 10, 2500))));
        return body;
    }

    @Test void parsesAValidBodyWithDefaults() {
        QuotationDraft draft = QuotationDraft.parse(body());
        assertThat(draft.buyerName()).isEqualTo("Sunrise Public School");
        assertThat(draft.lines()).containsExactly(new QuotationDraft.DraftLine("Notebooks", 10, 2500));
        assertThat(draft.discountBasisPoints()).isZero();
        assertThat(draft.shippingPaise()).isZero();
        assertThat(draft.buyerGstin()).isEmpty();
        assertThat(draft.notes()).isEmpty();
    }

    @Test void rejectsFractionalPaise() {
        Map<String, Object> body = body();
        body.put("lines", List.of(line("Notebooks", 10, 12.5)));
        assertThatThrownBy(() -> QuotationDraft.parse(body)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ratePaise");
    }

    @Test void rejectsStringNumbers() {
        Map<String, Object> body = body();
        body.put("shippingPaise", "100");
        assertThatThrownBy(() -> QuotationDraft.parse(body)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("shippingPaise");
    }

    @Test void rejectsTooManyLines() {
        Map<String, Object> body = body();
        List<Object> lines = new ArrayList<>();
        for (int i = 0; i < 201; i++) lines.add(line("Item " + i, 1, 100));
        body.put("lines", lines);
        assertThatThrownBy(() -> QuotationDraft.parse(body)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("lines can hold at most 200 lines");
    }

    /** As many lines as an order may have, so a prefill from any valid order can be saved. */
    @Test void acceptsTwoHundredLines() {
        Map<String, Object> body = body();
        List<Object> lines = new ArrayList<>();
        for (int i = 0; i < 200; i++) lines.add(line("Item " + i, 1, 100));
        body.put("lines", lines);
        assertThat(QuotationDraft.parse(body).lines()).hasSize(200);
    }

    @Test void rejectsEmptyLines() {
        Map<String, Object> body = body();
        body.put("lines", List.of());
        assertThatThrownBy(() -> QuotationDraft.parse(body)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("lines");
    }

    @Test void rejectsBadGstin() {
        Map<String, Object> body = body();
        body.put("buyerGstin", "22AAAAA0000A1Z");
        assertThatThrownBy(() -> QuotationDraft.parse(body)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("buyerGstin");
    }

    @Test void uppercasesGstin() {
        Map<String, Object> body = body();
        body.put("buyerGstin", "22aaaaa0000a1z5");
        assertThat(QuotationDraft.parse(body).buyerGstin()).isEqualTo("22AAAAA0000A1Z5");
    }

    @Test void noneModeForcesZeroRate() {
        Map<String, Object> body = body();
        body.put("gstMode", "NONE");
        body.put("gstRate", 18);
        QuotationDraft draft = QuotationDraft.parse(body);
        assertThat(draft.gstMode()).isEqualTo("NONE");
        assertThat(draft.gstRate()).isZero();
    }

    @Test void rejectsUnknownRate() {
        Map<String, Object> body = body();
        body.put("gstRate", 10);
        assertThatThrownBy(() -> QuotationDraft.parse(body)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("gstRate");
    }

    @Test void rejectsUnknownMode() {
        Map<String, Object> body = body();
        body.put("gstMode", "VAT");
        assertThatThrownBy(() -> QuotationDraft.parse(body)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("gstMode");
    }

    @Test void trimsDescriptionAndRejectsBlank() {
        Map<String, Object> body = body();
        body.put("lines", List.of(line("  Notebooks  ", 1, 100)));
        assertThat(QuotationDraft.parse(body).lines().get(0).description()).isEqualTo("Notebooks");
        body.put("lines", List.of(line("   ", 1, 100)));
        assertThatThrownBy(() -> QuotationDraft.parse(body)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("description");
        body.put("lines", List.of(line("x".repeat(301), 1, 100)));
        assertThatThrownBy(() -> QuotationDraft.parse(body)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("description");
    }

    @Test void enforcesNumericLimits() {
        for (Object[] bad : new Object[][]{{"quantity", 0}, {"quantity", 1_000_001}, {"ratePaise", -1}, {"ratePaise", 1_000_000_001L}}) {
            Map<String, Object> body = body();
            Map<String, Object> line = line("Item", 1, 100);
            line.put((String) bad[0], bad[1]);
            body.put("lines", List.of(line));
            assertThatThrownBy(() -> QuotationDraft.parse(body)).as(bad[0] + "=" + bad[1]).isInstanceOf(IllegalArgumentException.class);
        }
        for (Object[] bad : new Object[][]{{"discountBasisPoints", 10_001}, {"discountBasisPoints", -1}, {"discountPaise", 1_000_000_001L}, {"shippingPaise", -5}}) {
            Map<String, Object> body = body();
            body.put((String) bad[0], bad[1]);
            assertThatThrownBy(() -> QuotationDraft.parse(body)).as(bad[0] + "=" + bad[1]).isInstanceOf(IllegalArgumentException.class).hasMessageContaining((String) bad[0]);
        }
    }

    @Test void enforcesTextLimits() {
        for (Object[] bad : new Object[][]{{"buyerName", "n".repeat(201)}, {"buyerName", " "}, {"buyerCode", "c".repeat(51)},
                {"billingAddress", "a".repeat(501)}, {"notes", "z".repeat(1001)}}) {
            Map<String, Object> body = body();
            body.put((String) bad[0], bad[1]);
            assertThatThrownBy(() -> QuotationDraft.parse(body)).as(bad[0] + "").isInstanceOf(IllegalArgumentException.class).hasMessageContaining((String) bad[0]);
        }
    }

    @Test void totalsFeedTheMoneyFormula() {
        QuotationDraft draft = QuotationDraft.parse(body());
        var totals = QuotationMath.compute(draft.lines().stream().map(l -> new QuotationMath.Line(l.quantity(), l.ratePaise())).toList(),
                draft.discountBasisPoints(), draft.discountPaise(), draft.gstMode(), draft.gstRate(), draft.shippingPaise());
        assertThat(totals.subtotalPaise()).isEqualTo(25_000);
    }
}
