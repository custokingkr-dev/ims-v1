package com.custoking.ims.schoolcoreservice.catalog.domain;

import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InvoicePdfTest {
    /**
     * An invoice snapshot as {@code CatalogOrderInvoiceService.issue} freezes it, with vector 1 of quotation-math-vectors.json:
     * 100 x 25.50, 10% off, CGST+SGST 18, shipping 500 = 3,208.10.
     */
    private static Map<String, Object> snapshot(Map<String, Object> seller) {
        var totals = new LinkedHashMap<String, Object>();
        totals.put("subtotalPaise", 255000);
        totals.put("discountValuePaise", 25500);
        totals.put("taxablePaise", 229500);
        totals.put("cgstPaise", 20655);
        totals.put("sgstPaise", 20655);
        totals.put("igstPaise", 0);
        totals.put("gstTotalPaise", 41310);
        totals.put("shippingPaise", 50000);
        totals.put("grandTotalPaise", 320810);
        var snapshot = new LinkedHashMap<String, Object>();
        snapshot.put("invoiceNumber", "CK/2026-27/0001");
        snapshot.put("financialYear", "2026-27");
        snapshot.put("issuedOn", "2026-12-26");
        snapshot.put("dueOn", "2027-01-10");
        snapshot.put("orderId", "order-id-1");
        snapshot.put("orderNumber", "CK-1234");
        snapshot.put("schoolId", 1);
        snapshot.put("quotationVersion", 2);
        snapshot.put("seller", seller);
        snapshot.put("buyer", Map.of("name", "Greenfield Public School", "code", "GPS", "billingAddress", "12 Main Road, Pune",
                "gstin", "27ABCDE1234F1Z5"));
        snapshot.put("lines", List.of(Map.of("lineNo", 1, "description", "Notebooks A4 single line", "quantity", 100,
                "ratePaise", 2550, "amountPaise", 255000)));
        snapshot.put("discountBasisPoints", 1000);
        snapshot.put("discountPaise", 0);
        snapshot.put("gstMode", "CGST_SGST");
        snapshot.put("gstRate", 18);
        snapshot.put("notes", "Delivery within 7 days");
        snapshot.put("totals", totals);
        return snapshot;
    }

    private static Map<String, Object> seller(String name, String gstin, String pan, String phone, String bankName, String terms) {
        var seller = new LinkedHashMap<String, Object>();
        seller.put("name", name);
        seller.put("addressLine1", "Plot 5, Industrial Area");
        seller.put("addressLine2", "");
        seller.put("gstin", gstin);
        seller.put("pan", pan);
        seller.put("stateName", "Maharashtra");
        seller.put("stateCode", "27");
        seller.put("contactPhone", phone);
        seller.put("contactEmail", "");
        seller.put("bankName", bankName);
        seller.put("bankAccountNumber", bankName.isEmpty() ? "" : "50100012345678");
        seller.put("bankIfsc", bankName.isEmpty() ? "" : "HDFC0001234");
        seller.put("defaultDueDays", 15);
        seller.put("terms", terms);
        seller.put("version", 2);
        seller.put("updatedBy", 55);
        seller.put("updatedAt", "2026-12-26T05:00:00Z");
        return seller;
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
    void rendersNumberTotalsAndSeller() throws Exception {
        var doc = InvoicePdf.fromSnapshot(snapshot(seller("Custoking Print Pvt Ltd", "27AAAAA0000A1Z5", "AAAAA0000A", "9999999999",
                "HDFC Bank", "1. Payment within 15 days.\n2. Subject to Pune jurisdiction.")));
        byte[] pdf = InvoicePdf.render(doc);
        assertThat(new String(pdf, 0, 4, StandardCharsets.US_ASCII)).isEqualTo("%PDF");
        String text = text(pdf);
        assertHas(text, "TAX INVOICE", "CK/2026-27/0001", "₹3,208.10", "CGST @ 9%", "SGST @ 9%", "₹206.55", "₹25.50", "₹2,550.00",
                "Custoking Print Pvt Ltd", "GSTIN: 27AAAAA0000A1Z5", "PAN: AAAAA0000A", "State: Maharashtra", "State code: 27",
                "Phone: 9999999999", "Bill to", "Greenfield Public School (GPS)", "12 Main Road, Pune", "GSTIN: 27ABCDE1234F1Z5",
                "Invoice date: 26 Dec 2026", "Due date: 10 Jan 2027", "Order CK-1234", "Taxable value", "Grand total",
                "Bank details", "HDFC Bank", "50100012345678", "HDFC0001234", "Terms", "1. Payment within 15 days.",
                "2. Subject to Pune jurisdiction.", "Notes", "Delivery within 7 days");
        // A tax invoice carries no quotation notice, and an empty seller e-mail is left out rather than printed blank.
        assertThat(compact(text)).doesNotContain(compact("This is a quotation")).doesNotContain("Email:").doesNotContain("IGST@");
    }

    @Test
    void missingSellerTaxIdsAndNamePrintADashAndEmptySectionsAreOmitted() throws Exception {
        var snapshot = snapshot(seller("  ", "", "", "", "", ""));
        snapshot.put("notes", "");
        snapshot.put("gstMode", "IGST");
        snapshot.put("gstRate", 12);
        @SuppressWarnings("unchecked") var totals = (Map<String, Object>) snapshot.get("totals");
        totals.put("cgstPaise", 0);
        totals.put("sgstPaise", 0);
        totals.put("igstPaise", 1481481);
        String text = text(InvoicePdf.render(InvoicePdf.fromSnapshot(snapshot)));
        assertHas(text, "TAX INVOICE", "GSTIN: —", "PAN: —", "IGST @ 12%", "₹14,814.81");
        String compacted = compact(text);
        assertThat(compacted).as("a blank seller name prints a dash").contains(compact("TAX INVOICE") + "—");
        assertThat(compacted).doesNotContain("CGST@").doesNotContain("Bankdetails").doesNotContain("Terms").doesNotContain("Notes")
                .doesNotContain("Phone:");
    }

    @Test
    void readsOnlyTheSnapshot() {
        var doc = InvoicePdf.fromSnapshot(snapshot(seller("Custoking", "", "", "", "", "Pay on time.")));
        assertThat(doc.invoiceNumber()).isEqualTo("CK/2026-27/0001");
        assertThat(doc.seller().name()).isEqualTo("Custoking");
        assertThat(doc.seller().terms()).isEqualTo("Pay on time.");
        assertThat(doc.buyer().gstin()).isEqualTo("27ABCDE1234F1Z5");
        assertThat(doc.totals().grandTotalPaise()).isEqualTo(320810);
        assertThat(doc.lines()).singleElement().satisfies(line -> assertThat(line.amountPaise()).isEqualTo(255000));
        var broken = snapshot(seller("Custoking", "", "", "", "", ""));
        broken.remove("totals");
        assertThatThrownBy(() -> InvoicePdf.fromSnapshot(broken)).isInstanceOf(IllegalStateException.class);
    }

    /** Issue checks this before an invoice is frozen: every printed field, named for the operator and marked when it is the seller's. */
    @Test
    void namesTheFieldItCannotPrint() {
        assertThat(InvoicePdf.unprintableField(InvoicePdf.fromSnapshot(snapshot(seller("Custoking", "", "", "", "HDFC Bank", "Pay ₹ soon — धन्यवाद")))))
                .as("rupee sign, dash and Indian scripts print").isNull();
        var notes = snapshot(seller("Custoking", "", "", "", "", ""));
        notes.put("notes", "Thanks \uD83D\uDE00");
        assertThat(InvoicePdf.unprintableField(InvoicePdf.fromSnapshot(notes))).isEqualTo(new InvoicePdf.UnprintableField("the notes", false));
        var line = snapshot(seller("Custoking", "", "", "", "", ""));
        line.put("lines", List.of(Map.of("lineNo", 1, "description", "Notebooks", "quantity", 1, "ratePaise", 1, "amountPaise", 1),
                Map.of("lineNo", 2, "description", "Party \uD83C\uDF89", "quantity", 1, "ratePaise", 1, "amountPaise", 1)));
        assertThat(InvoicePdf.unprintableField(InvoicePdf.fromSnapshot(line))).isEqualTo(new InvoicePdf.UnprintableField("line 2", false));
        var buyer = snapshot(seller("Custoking", "", "", "", "", ""));
        buyer.put("buyer", Map.of("name", "School", "code", "", "billingAddress", "Road \uD83D\uDE00", "gstin", ""));
        assertThat(InvoicePdf.unprintableField(InvoicePdf.fromSnapshot(buyer))).isEqualTo(new InvoicePdf.UnprintableField("the billing address", false));
        var terms = snapshot(seller("Custoking", "", "", "", "", "Thanks \uD83D\uDE4F"));
        assertThat(InvoicePdf.unprintableField(InvoicePdf.fromSnapshot(terms))).isEqualTo(new InvoicePdf.UnprintableField("the seller's terms", true));
        assertThat(InvoicePdf.printable("")).isTrue();
        assertThat(InvoicePdf.printable(null)).isTrue();
        assertThat(InvoicePdf.printable("\uD83D\uDE00")).isFalse();
    }

    /** Issue and the seller details check this too: a printable field taller than a page cannot be laid out, whichever it is. */
    @Test
    void aFieldTallerThanAPageDoesNotFit() {
        String tall = String.join("\n", java.util.Collections.nCopies(70, "One term per line."));
        var doc = InvoicePdf.fromSnapshot(snapshot(seller("Custoking", "", "", "", "", tall)));
        assertThat(InvoicePdf.unprintableField(doc)).as("every character prints").isNull();
        assertThat(InvoicePdf.fits(doc)).isFalse();
        assertThatThrownBy(() -> InvoicePdf.render(doc)).isInstanceOf(IllegalArgumentException.class);
        assertThat(InvoicePdf.fits(InvoicePdf.withTerms(doc, ""))).as("the terms were the cause").isTrue();
        assertThat(InvoicePdf.fits(InvoicePdf.withNotes(InvoicePdf.withTerms(doc, ""), tall))).as("as tall in the notes").isFalse();
        assertThat(InvoicePdf.fits(InvoicePdf.sample(doc.seller()))).as("the stand-in invoice the seller details are saved against").isFalse();
        assertThat(InvoicePdf.fits(InvoicePdf.sample(InvoicePdf.withTerms(doc, "Pay on time.").seller()))).isTrue();
    }

    @Test
    void refusesTextTheFontsCannotRender() {
        var snapshot = snapshot(seller("Custoking", "", "", "", "", ""));
        snapshot.put("notes", "\uD83D\uDE00");
        assertThatThrownBy(() -> InvoicePdf.render(InvoicePdf.fromSnapshot(snapshot))).isInstanceOf(IllegalArgumentException.class);
    }
}
