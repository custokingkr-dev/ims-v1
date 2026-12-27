package com.custoking.ims.schoolcoreservice.catalog.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.custoking.ims.schoolcoreservice.catalog.domain.QuotationMath.Line;
import com.custoking.ims.schoolcoreservice.catalog.domain.QuotationMath.Totals;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class QuotationMathTest {
    private static final String VECTORS = "contracts/fixtures/quotation-math-vectors.json";
    /** The frontend's copy: the frontend image is built from frontend/ alone, so its type-checked test cannot import contracts/. */
    private static final String FRONTEND_COPY = "frontend/e2e/fixtures/quotation-math-vectors.json";

    /** The repository root, whether the test runs from it or from this module's directory. */
    private static Path repoRoot() {
        return Files.exists(Path.of(VECTORS)) ? Path.of("") : Path.of("../..");
    }

    @Test
    @SuppressWarnings("unchecked")
    void vectorsMatch() throws IOException {
        Path path = repoRoot().resolve(VECTORS);
        List<Map<String, Object>> vectors = new ObjectMapper().readValue(Files.readString(path), List.class);
        assertEquals(5, vectors.size());
        for (Map<String, Object> v : vectors) {
            List<Line> lines = new ArrayList<>();
            for (Map<String, Object> l : (List<Map<String, Object>>) v.get("lines")) {
                lines.add(new Line(num(l.get("quantity")), num(l.get("ratePaise"))));
            }
            Totals actual = QuotationMath.compute(lines, num(v.get("discountBasisPoints")), num(v.get("discountPaise")),
                    (String) v.get("gstMode"), (int) num(v.get("gstRate")), num(v.get("shippingPaise")));
            Map<String, Object> e = (Map<String, Object>) v.get("expected");
            Totals expected = new Totals(num(e.get("subtotalPaise")), num(e.get("discountValuePaise")), num(e.get("taxablePaise")),
                    num(e.get("cgstPaise")), num(e.get("sgstPaise")), num(e.get("igstPaise")), num(e.get("gstTotalPaise")),
                    num(e.get("shippingPaise")), num(e.get("grandTotalPaise")));
            assertEquals(expected, actual, (String) v.get("name"));
        }
    }

    @Test
    void frontendCopyMatchesContract() throws IOException {
        ObjectMapper json = new ObjectMapper();
        JsonNode contract = json.readTree(Files.readString(repoRoot().resolve(VECTORS)));
        JsonNode copy = json.readTree(Files.readString(repoRoot().resolve(FRONTEND_COPY)));
        assertEquals(contract, copy, FRONTEND_COPY + " must equal " + VECTORS + "; copy the contract file over it");
    }

    @Test
    void noneModeForcesRateZero() {
        Totals t = QuotationMath.compute(List.of(new Line(1, 1000)), 0, 0, "NONE", 18, 0);
        assertEquals(0, t.gstTotalPaise());
        assertEquals(1000, t.grandTotalPaise());
    }

    @Test
    void lineAmountMultiplies() {
        assertEquals(255000, QuotationMath.lineAmount(new Line(100, 2550)));
    }

    @Test
    void overflowThrows() {
        assertThrows(ArithmeticException.class, () -> QuotationMath.compute(List.of(new Line(Long.MAX_VALUE, 2)), 0, 0, "NONE", 0, 0));
    }

    private static long num(Object o) {
        return ((Number) o).longValue();
    }
}
