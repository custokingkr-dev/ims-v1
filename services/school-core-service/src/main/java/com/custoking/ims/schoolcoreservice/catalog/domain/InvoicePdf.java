package com.custoking.ims.schoolcoreservice.catalog.domain;

import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderQuotationRepository.LineRow;
import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderQuotationRepository.SellerProfile;
import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.custoking.ims.schoolcoreservice.catalog.domain.QuotationPdf.*;

/**
 * An issued order invoice as an A4 PDF, printed only from the snapshot frozen when it was issued (never from today's seller
 * details or quotation): the invoice number and dates, the seller with GSTIN, PAN, state and code, the buyer, the lines, the
 * totals as on the quotation, the seller's bank details and terms, and the notes. Layout, colours and money format
 * ({@code ₹} with Indian grouping and two decimals) are {@link QuotationPdf}'s. Nothing is printed that the snapshot does not
 * hold: a missing GSTIN, PAN or seller name prints "—", other empty fields are left out, and the only terms are the seller's.
 */
public final class InvoicePdf {
    private static final String DASH = "—";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH);
    private InvoicePdf() { }

    public record InvoiceDocument(String invoiceNumber, LocalDate issuedOn, LocalDate dueOn, String orderNumber, String orderId,
                                  SellerProfile seller, QuotationPdf.Buyer buyer, List<LineRow> lines, QuotationMath.Totals totals,
                                  String gstMode, int gstRate, String notes) { }

    /**
     * The document an issued invoice's snapshot describes (the JSON {@code CatalogOrderInvoiceService.issue} froze). A snapshot
     * without one of the parts an invoice needs is an {@link IllegalStateException}: it was written by this service, so that is
     * a defect, not the caller's mistake.
     */
    public static InvoiceDocument fromSnapshot(Map<String, Object> snapshot) {
        Map<String, Object> seller = part(snapshot, "seller");
        Map<String, Object> buyer = part(snapshot, "buyer");
        Map<String, Object> totals = part(snapshot, "totals");
        if (!(snapshot.get("lines") instanceof List<?> lines)) throw missing("lines");
        String orderId = field(snapshot, "orderId");
        List<LineRow> rows = new ArrayList<>();
        for (Object value : lines) {
            if (!(value instanceof Map<?, ?> line)) throw missing("lines");
            @SuppressWarnings("unchecked") Map<String, Object> entry = (Map<String, Object>) line;
            rows.add(new LineRow(orderId, 0, (int) whole(entry, "lineNo"), field(entry, "description"), whole(entry, "quantity"),
                    whole(entry, "ratePaise"), whole(entry, "amountPaise")));
        }
        return new InvoiceDocument(required(snapshot, "invoiceNumber"), LocalDate.parse(required(snapshot, "issuedOn")),
                LocalDate.parse(required(snapshot, "dueOn")), field(snapshot, "orderNumber"), orderId,
                new SellerProfile(field(seller, "name"), field(seller, "addressLine1"), field(seller, "addressLine2"), field(seller, "gstin"),
                        field(seller, "pan"), field(seller, "stateName"), field(seller, "stateCode"), field(seller, "contactPhone"),
                        field(seller, "contactEmail"), field(seller, "bankName"), field(seller, "bankAccountNumber"), field(seller, "bankIfsc"),
                        seller.get("defaultDueDays") instanceof Number days ? days.intValue() : 0, field(seller, "terms"),
                        seller.get("version") instanceof Number version ? version.longValue() : 0, null, null),
                new QuotationPdf.Buyer(field(buyer, "name"), field(buyer, "code"), field(buyer, "billingAddress"), field(buyer, "gstin")),
                List.copyOf(rows),
                new QuotationMath.Totals(whole(totals, "subtotalPaise"), whole(totals, "discountValuePaise"), whole(totals, "taxablePaise"),
                        whole(totals, "cgstPaise"), whole(totals, "sgstPaise"), whole(totals, "igstPaise"), whole(totals, "gstTotalPaise"),
                        whole(totals, "shippingPaise"), whole(totals, "grandTotalPaise")),
                required(snapshot, "gstMode"), (int) whole(snapshot, "gstRate"), field(snapshot, "notes"));
    }

    /** A printed field the fonts cannot draw: its name for the operator, and whether it comes from the seller details. */
    public record UnprintableField(String label, boolean seller) { }

    /** Whether the invoice fonts can draw every character of {@code text}; whitespace and an empty or null text always can. */
    public static boolean printable(String text) {
        if (text == null || text.isEmpty()) return true;
        try {
            OrderExportFonts.text(text, 9, Font.NORMAL);
            return true;
        } catch (IllegalArgumentException undrawable) {
            return false;
        }
    }

    /**
     * The first printed field of {@code doc} the fonts cannot draw, or null when the whole invoice prints. Checked before an
     * invoice is issued: its snapshot is frozen, so one such character would leave an invoice nobody can ever download.
     */
    public static UnprintableField unprintableField(InvoiceDocument doc) {
        SellerProfile seller = doc.seller();
        String[][] sellerFields = {{"the seller's name", seller.name()}, {"the seller's address", seller.addressLine1()},
                {"the seller's address", seller.addressLine2()}, {"the seller's state", seller.stateName()},
                {"the seller's state code", seller.stateCode()}, {"the seller's phone", seller.contactPhone()},
                {"the seller's email", seller.contactEmail()}, {"the seller's GSTIN", seller.gstin()}, {"the seller's PAN", seller.pan()},
                {"the seller's bank name", seller.bankName()}, {"the seller's bank account number", seller.bankAccountNumber()},
                {"the seller's IFSC", seller.bankIfsc()}, {"the seller's terms", seller.terms()}};
        for (String[] field : sellerFields) if (!printable(field[1])) return new UnprintableField(field[0], true);
        var buyer = doc.buyer();
        String[][] quotationFields = {{"the buyer name", buyer.name()}, {"the buyer code", buyer.code()},
                {"the billing address", buyer.billingAddress()}, {"the buyer GSTIN", buyer.gstin()}, {"the order number", doc.orderNumber()}};
        for (String[] field : quotationFields) if (!printable(field[1])) return new UnprintableField(field[0], false);
        for (var line : doc.lines()) if (!printable(line.description())) return new UnprintableField("line " + line.lineNo(), false);
        if (!printable(doc.notes())) return new UnprintableField("the notes", false);
        return null;
    }

    /**
     * Whether {@code doc} lays out as a PDF. Once {@link #unprintableField} passes, what is left to refuse it is a field taller than
     * a page: one cell may be at most the A4 height less 144 pt, about 59 lines at 9 pt (long seller terms or notes, one item per
     * line). Checked before an invoice is issued, as {@link #unprintableField} is, because its snapshot is frozen.
     */
    public static boolean fits(InvoiceDocument doc) {
        try {
            render(doc);
            return true;
        } catch (IllegalArgumentException tooLarge) {
            return false;
        }
    }

    /** {@code doc} with other seller terms, to tell whether the terms are what keeps it from fitting the page. */
    public static InvoiceDocument withTerms(InvoiceDocument doc, String terms) {
        SellerProfile s = doc.seller();
        var seller = new SellerProfile(s.name(), s.addressLine1(), s.addressLine2(), s.gstin(), s.pan(), s.stateName(), s.stateCode(),
                s.contactPhone(), s.contactEmail(), s.bankName(), s.bankAccountNumber(), s.bankIfsc(), s.defaultDueDays(), terms,
                s.version(), s.updatedBy(), s.updatedAt());
        return new InvoiceDocument(doc.invoiceNumber(), doc.issuedOn(), doc.dueOn(), doc.orderNumber(), doc.orderId(), seller,
                doc.buyer(), doc.lines(), doc.totals(), doc.gstMode(), doc.gstRate(), doc.notes());
    }

    /** {@code doc} with other notes, to tell whether the notes are what keeps it from fitting the page. */
    public static InvoiceDocument withNotes(InvoiceDocument doc, String notes) {
        return new InvoiceDocument(doc.invoiceNumber(), doc.issuedOn(), doc.dueOn(), doc.orderNumber(), doc.orderId(), doc.seller(),
                doc.buyer(), doc.lines(), doc.totals(), doc.gstMode(), doc.gstRate(), notes);
    }

    /**
     * An invoice printing {@code seller} with a one-line stand-in quotation, to check seller details when they are saved: every
     * invoice issued afterwards prints them, and the seller's part of the page is laid out the same whatever the quotation.
     */
    public static InvoiceDocument sample(SellerProfile seller) {
        LocalDate issuedOn = LocalDate.of(2026, 4, 1);
        return new InvoiceDocument(InvoiceNumber.format("2026-27", 1), issuedOn, issuedOn.plusDays(seller.defaultDueDays()), "", "sample",
                seller, new QuotationPdf.Buyer("Buyer", "", "", ""), List.of(new LineRow("sample", 0, 1, "Item", 1, 100, 100)),
                new QuotationMath.Totals(100, 0, 100, 9, 9, 0, 18, 0, 118), "CGST_SGST", 18, "");
    }

    public static byte[] render(InvoiceDocument doc) {
        try {
            return build(doc);
        } catch (DocumentException failed) {
            throw new IllegalStateException("The invoice PDF could not be created", failed);
        }
    }

    private static byte[] build(InvoiceDocument doc) throws DocumentException {
        var output = new ByteArrayOutputStream();
        var document = new Document(PageSize.A4, 40, 40, 38, 52);
        var writer = PdfWriter.getInstance(document, output);
        Phrase footer = text("Invoice " + doc.invoiceNumber(), 8, Font.NORMAL, MUTED);
        writer.setPageEvent(new PdfPageEventHelper() {
            @Override public void onEndPage(PdfWriter current, Document page) {
                var canvas = current.getDirectContent();
                canvas.setColorStroke(LINE); canvas.moveTo(40, 37); canvas.lineTo(PageSize.A4.getWidth() - 40, 37); canvas.stroke();
                ColumnText.showTextAligned(canvas, Element.ALIGN_LEFT, footer, 40, 24, 0);
                ColumnText.showTextAligned(canvas, Element.ALIGN_RIGHT, text("Page " + current.getPageNumber(), 8, Font.NORMAL, MUTED), PageSize.A4.getWidth() - 40, 24, 0);
            }
        });
        document.addTitle("Tax invoice - " + doc.invoiceNumber()); document.addCreator("Custoking"); document.open();

        var title = table(1);
        title.addCell(plain("TAX INVOICE", WIDTH, 18, Font.BOLD, INK, Element.ALIGN_LEFT));
        title.setSpacingAfter(10); document.add(title);

        SellerProfile seller = doc.seller();
        var from = table(1);
        from.addCell(plain(orDash(seller.name()), WIDTH, 13, Font.BOLD, INK, Element.ALIGN_LEFT));
        for (String line : new String[] {seller.addressLine1(), seller.addressLine2(), state(seller),
                present(seller.contactPhone()) ? "Phone: " + seller.contactPhone().strip() : null,
                present(seller.contactEmail()) ? "Email: " + seller.contactEmail().strip() : null,
                "GSTIN: " + orDash(seller.gstin()) + "     PAN: " + orDash(seller.pan())})
            if (present(line)) from.addCell(plain(line.strip(), WIDTH, 9, Font.NORMAL, MUTED, Element.ALIGN_LEFT));
        from.setSpacingAfter(12); document.add(from);

        var parties = table(2);
        parties.setWidths(new float[] {1.4f, 1f});
        var buyer = doc.buyer();
        var billTo = new StringBuilder(blank(buyer.name()) ? "" : buyer.name().strip());
        if (present(buyer.code())) billTo.append(" (").append(buyer.code().strip()).append(')');
        parties.addCell(block("Bill to", WIDTH * 0.58f, billTo.toString(), buyer.billingAddress(),
                present(buyer.gstin()) ? "GSTIN: " + buyer.gstin().strip() : null));
        String order = present(doc.orderNumber()) ? doc.orderNumber().strip() : doc.orderId();
        parties.addCell(block("Invoice details", WIDTH * 0.42f, doc.invoiceNumber(), "Invoice date: " + doc.issuedOn().format(DATE),
                "Due date: " + doc.dueOn().format(DATE), present(order) ? "Order " + order : null));
        parties.setSpacingAfter(12); document.add(parties);

        float[] widths = {0.5f, 4.4f, 0.9f, 1.5f, 1.7f};
        float total = 9f;
        var items = table(5); items.setWidths(widths); items.setHeaderRows(1);
        String[] heads = {"#", "Description", "Qty", "Rate", "Amount"};
        int[] aligns = {Element.ALIGN_LEFT, Element.ALIGN_LEFT, Element.ALIGN_RIGHT, Element.ALIGN_RIGHT, Element.ALIGN_RIGHT};
        for (int i = 0; i < 5; i++) items.addCell(styled(heads[i], WIDTH * widths[i] / total, 9, Font.BOLD, Color.WHITE, INK, aligns[i]));
        for (var line : doc.lines()) {
            String[] cells = {Integer.toString(line.lineNo()), line.description(), Long.toString(line.quantity()), rupees(line.ratePaise()), rupees(line.amountPaise())};
            for (int i = 0; i < 5; i++) items.addCell(styled(cells[i], WIDTH * widths[i] / total, 9, Font.NORMAL, INK, null, aligns[i]));
        }
        items.setSpacingAfter(8); document.add(items);

        var totals = doc.totals();
        var sums = table(2); sums.setWidths(new float[] {3f, 1.4f}); sums.setHorizontalAlignment(Element.ALIGN_RIGHT); sums.setWidthPercentage(60);
        float sumWidth = WIDTH * 0.6f;
        sum(sums, sumWidth, "Subtotal", rupees(totals.subtotalPaise()), false);
        sum(sums, sumWidth, "Discount", totals.discountValuePaise() == 0 ? rupees(0) : "-" + rupees(totals.discountValuePaise()), false);
        sum(sums, sumWidth, "Taxable value", rupees(totals.taxablePaise()), false);
        if ("CGST_SGST".equals(doc.gstMode())) {
            sum(sums, sumWidth, "CGST @ " + halfRate(doc.gstRate()) + "%", rupees(totals.cgstPaise()), false);
            sum(sums, sumWidth, "SGST @ " + halfRate(doc.gstRate()) + "%", rupees(totals.sgstPaise()), false);
        } else if ("IGST".equals(doc.gstMode())) {
            sum(sums, sumWidth, "IGST @ " + doc.gstRate() + "%", rupees(totals.igstPaise()), false);
        }
        sum(sums, sumWidth, "Shipping & handling", rupees(totals.shippingPaise()), false);
        sum(sums, sumWidth, "Grand total", rupees(totals.grandTotalPaise()), true);
        sums.setSpacingAfter(12); sums.setKeepTogether(true); document.add(sums);

        List<String> bank = new ArrayList<>();
        if (present(seller.bankName())) bank.add("Bank: " + seller.bankName().strip());
        if (present(seller.bankAccountNumber())) bank.add("Account number: " + seller.bankAccountNumber().strip());
        if (present(seller.bankIfsc())) bank.add("IFSC: " + seller.bankIfsc().strip());
        if (!bank.isEmpty()) section(document, "Bank details", String.join("\n", bank));
        if (present(seller.terms())) section(document, "Terms", seller.terms().strip());
        if (present(doc.notes())) section(document, "Notes", doc.notes().strip());
        document.close();
        return output.toByteArray();
    }

    private static void section(Document document, String heading, String body) throws DocumentException {
        var section = table(1); section.setKeepTogether(true); section.setSpacingAfter(10);
        section.addCell(styled(heading, WIDTH, 9, Font.BOLD, MUTED, PAPER, Element.ALIGN_LEFT));
        section.addCell(styled(body, WIDTH, 9, Font.NORMAL, INK, null, Element.ALIGN_LEFT));
        document.add(section);
    }

    /** "State: Maharashtra     State code: 27", either part left out when empty. */
    private static String state(SellerProfile seller) {
        String name = present(seller.stateName()) ? "State: " + seller.stateName().strip() : "";
        String code = present(seller.stateCode()) ? "State code: " + seller.stateCode().strip() : "";
        return name.isEmpty() || code.isEmpty() ? name + code : name + "     " + code;
    }

    private static String orDash(String value) { return present(value) ? value.strip() : DASH; }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> part(Map<String, Object> snapshot, String key) {
        if (snapshot.get(key) instanceof Map<?, ?> part) return (Map<String, Object>) part;
        throw missing(key);
    }

    private static String required(Map<String, Object> values, String key) {
        if (values.get(key) instanceof String text && !text.isBlank()) return text;
        throw missing(key);
    }

    private static String field(Map<String, Object> values, String key) {
        return values.get(key) instanceof String text ? text : "";
    }

    private static long whole(Map<String, Object> values, String key) {
        if (values.get(key) instanceof Number number) return number.longValue();
        throw missing(key);
    }

    private static IllegalStateException missing(String key) {
        return new IllegalStateException("The invoice snapshot has no " + key);
    }
}
