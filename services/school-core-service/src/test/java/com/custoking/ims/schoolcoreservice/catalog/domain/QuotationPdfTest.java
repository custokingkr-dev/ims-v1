package com.custoking.ims.schoolcoreservice.catalog.domain;

import com.custoking.ims.schoolcoreservice.catalog.domain.QuotationPdf.Buyer;
import com.custoking.ims.schoolcoreservice.catalog.domain.QuotationPdf.QuotationDocument;
import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderQuotationRepository.LineRow;
import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderQuotationRepository.SellerProfile;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QuotationPdfTest {
    /** Vector 1 of quotation-math-vectors.json: 100 x 25.50, 10% off, CGST+SGST 18, shipping 500 = 3,208.10. */
    private static QuotationDocument vector1(SellerProfile seller, String gstMode, int gstRate, String notes) {
        var totals = new QuotationMath.Totals(255000, 25500, 229500, 20655, 20655, 0, 41310, 50000, 320810);
        return new QuotationDocument(seller, "CK-1234", "order-id-1", "SENT", LocalDate.of(2026, 12, 25),
                new Buyer("Greenfield Public School", "GPS", "12 Main Road, Pune", "27ABCDE1234F1Z5"),
                List.of(new LineRow("order-id-1", 1L, 1, "Notebooks A4 single line", 100, 2550, 255000)), totals, gstMode, gstRate, notes);
    }

    private static SellerProfile seller(String name, String gstin, String pan, String line2) {
        return new SellerProfile(name, "Plot 5, Industrial Area", line2, gstin, pan, "Maharashtra", "27", "9999999999", "", "", "", "", 15, "", 1, null, null);
    }

    private static String text(byte[] pdf) throws Exception {
        var reader = new PdfReader(pdf);
        try {
            var extractor = new PdfTextExtractor(reader);
            var all = new StringBuilder();
            for (int page = 1; page <= reader.getNumberOfPages(); page++) all.append(extractor.getTextFromPage(page)).append('\n');
            return all.toString();
        } finally { reader.close(); }
    }

    /** The shaping engine kerns and ligates, so the extractor splits words with spaces and may return "ﬁ"; compare without either. */
    private static String compact(String extracted) { return extracted.replace("\uFB01", "fi").replaceAll("\\s+", ""); }

    private static void assertHas(String extracted, String... expected) {
        String compacted = compact(extracted);
        for (String want : expected) assertThat(compacted).as(want).contains(compact(want));
    }

    @Test
    void rendersTotalsAndRupee() throws Exception {
        byte[] pdf = QuotationPdf.render(vector1(seller("Custoking Print Pvt Ltd", "27AAAAA0000A1Z5", "AAAAA0000A", ""), "CGST_SGST", 18, "Delivery within 7 days"));
        assertThat(new String(pdf, 0, 4, StandardCharsets.US_ASCII)).isEqualTo("%PDF");
        String text = text(pdf);
        assertHas(text, "QUOTATION / ESTIMATE", "₹3,208.10", "CGST @ 9%", "SGST @ 9%", "CK-1234", "Custoking Print Pvt Ltd",
                "Greenfield Public School", "Quotation for", "Grand total", "Delivery within 7 days", "This is a quotation, not a tax invoice.", "₹25.50", "₹2,550.00");
    }

    @Test
    void indianGroupingAndIgstAndMissingTaxIds() throws Exception {
        var totals = new QuotationMath.Totals(12345678, 0, 12345678, 0, 0, 1481481, 1481481, 0, 13827159);
        var doc = new QuotationDocument(seller("Custoking", "", "", "Phase 2"), "CK-9", "o", "DRAFT", LocalDate.of(2026, 1, 2),
                new Buyer("School", "", "", ""), List.of(new LineRow("o", 1L, 1, "Item", 1, 12345678, 12345678)), totals, "IGST", 12, "");
        String text = text(QuotationPdf.render(doc));
        assertHas(text, "₹1,23,456.78", "IGST @ 12%", "Phase 2", "GSTIN: —", "PAN: —");
        assertThat(compact(text)).doesNotContain("CGST@");
    }

    @Test
    void refusesTextTheFontsCannotRender() {
        var doc = vector1(seller("Custoking", "", "", ""), "CGST_SGST", 18, "\uD83D\uDE00");
        assertThatThrownBy(() -> QuotationPdf.render(doc)).isInstanceOf(IllegalArgumentException.class);
    }
}
