package com.custoking.ims.schoolcoreservice.catalog.domain;

import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderQuotationRepository.LineRow;
import com.custoking.ims.schoolcoreservice.persistence.CatalogOrderQuotationRepository.SellerProfile;
import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * The quotation as an A4 PDF: the seller, the buyer, the lines and the server-computed totals, in the fonts and cell
 * helper of the order-details export. Money is {@code ₹} with Indian digit grouping and two decimals, as on screen.
 * {@link InvoicePdf} lays out the tax invoice with the same colours, cells and money format.
 */
public final class QuotationPdf {
    static final Color INK = new Color(24, 56, 46), MUTED = new Color(90, 108, 100), PAPER = new Color(244, 247, 245), LINE = new Color(220, 229, 223);
    static final float WIDTH = PageSize.A4.getWidth() - 80;
    private static final String NOTICE = "This is a quotation, not a tax invoice.";
    private QuotationPdf() { }

    public record Buyer(String name, String code, String billingAddress, String gstin) { }

    public record QuotationDocument(SellerProfile seller, String orderNumber, String orderId, String status, LocalDate date, Buyer buyer,
                                    List<LineRow> lines, QuotationMath.Totals totals, String gstMode, int gstRate, String notes) { }

    /** Indian grouping (last three digits, then pairs) with two decimals, prefixed with the rupee sign. */
    static String rupees(long paise) {
        long absolute = Math.abs(paise);
        String whole = Long.toString(absolute / 100);
        StringBuilder grouped = new StringBuilder();
        int length = whole.length();
        if (length <= 3) grouped.append(whole);
        else {
            String head = whole.substring(0, length - 3);
            for (int i = 0; i < head.length(); i++) {
                if (i > 0 && (head.length() - i) % 2 == 0) grouped.append(',');
                grouped.append(head.charAt(i));
            }
            grouped.append(',').append(whole, length - 3, length);
        }
        return (paise < 0 ? "-" : "") + "₹" + grouped + "." + String.format("%02d", absolute % 100);
    }

    public static byte[] render(QuotationDocument doc) {
        try {
            return build(doc);
        } catch (DocumentException failed) {
            throw new IllegalStateException("The quotation PDF could not be created", failed);
        }
    }

    private static byte[] build(QuotationDocument doc) throws DocumentException {
        var output = new ByteArrayOutputStream();
        var document = new Document(PageSize.A4, 40, 40, 38, 52);
        var writer = PdfWriter.getInstance(document, output);
        String number = blank(doc.orderNumber()) ? doc.orderId() : doc.orderNumber();
        Phrase notice = OrderExportFonts.text(NOTICE, 8, Font.NORMAL);
        for (var element : notice.getChunks()) if (element instanceof Chunk chunk) chunk.getFont().setColor(MUTED);
        writer.setPageEvent(new PdfPageEventHelper() {
            @Override public void onEndPage(PdfWriter current, Document page) {
                var canvas = current.getDirectContent();
                canvas.setColorStroke(LINE); canvas.moveTo(40, 37); canvas.lineTo(PageSize.A4.getWidth() - 40, 37); canvas.stroke();
                ColumnText.showTextAligned(canvas, Element.ALIGN_LEFT, notice, 40, 24, 0);
                ColumnText.showTextAligned(canvas, Element.ALIGN_RIGHT, text("Page " + current.getPageNumber(), 8, Font.NORMAL, MUTED), PageSize.A4.getWidth() - 40, 24, 0);
            }
        });
        document.addTitle("Quotation - " + number); document.addCreator("Custoking"); document.open();

        var title = table(1);
        title.addCell(plain("QUOTATION / ESTIMATE", WIDTH, 18, Font.BOLD, INK, Element.ALIGN_LEFT));
        title.setSpacingAfter(10); document.add(title);

        SellerProfile seller = doc.seller();
        var from = table(1);
        from.addCell(plain(seller.name(), WIDTH, 13, Font.BOLD, INK, Element.ALIGN_LEFT));
        for (String line : new String[] {seller.addressLine1(), seller.addressLine2(), place(seller),
                present(seller.contactPhone()) ? "Phone: " + seller.contactPhone().strip() : null,
                present(seller.contactEmail()) ? "Email: " + seller.contactEmail().strip() : null,
                "GSTIN: " + (present(seller.gstin()) ? seller.gstin().strip() : "—") + "     PAN: " + (present(seller.pan()) ? seller.pan().strip() : "—")})
            if (present(line)) from.addCell(plain(line.strip(), WIDTH, 9, Font.NORMAL, MUTED, Element.ALIGN_LEFT));
        from.setSpacingAfter(12); document.add(from);

        var parties = table(2);
        parties.setWidths(new float[] {1.4f, 1f});
        var buyer = doc.buyer();
        var billTo = new StringBuilder(blank(buyer.name()) ? "" : buyer.name().strip());
        if (present(buyer.code())) billTo.append(" (").append(buyer.code().strip()).append(')');
        parties.addCell(block("Quotation for", WIDTH * 0.58f, billTo.toString(), buyer.billingAddress(), present(buyer.gstin()) ? "GSTIN: " + buyer.gstin().strip() : null));
        parties.addCell(block("Quotation details", WIDTH * 0.42f, "Order " + number, "Status: " + doc.status(),
                "Date: " + (doc.date() == null ? "—" : doc.date().format(DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH)))));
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

        if (present(doc.notes())) {
            var notes = table(1); notes.setKeepTogether(true);
            notes.addCell(styled("Notes", WIDTH, 9, Font.BOLD, MUTED, PAPER, Element.ALIGN_LEFT));
            notes.addCell(styled(doc.notes().strip(), WIDTH, 9, Font.NORMAL, INK, null, Element.ALIGN_LEFT));
            document.add(notes);
        }
        document.close();
        return output.toByteArray();
    }

    /** "9" for 18, "2.5" for 5: half of the GST rate, without a trailing ".0". */
    static String halfRate(int rate) {
        return rate % 2 == 0 ? Integer.toString(rate / 2) : (rate / 2) + ".5";
    }

    private static String place(SellerProfile seller) {
        String state = present(seller.stateName()) ? seller.stateName().strip() : "";
        if (present(seller.stateCode())) state = state.isEmpty() ? "State code " + seller.stateCode().strip() : state + " (" + seller.stateCode().strip() + ")";
        return state;
    }

    static void sum(PdfPTable table, float width, String label, String amount, boolean strong) throws DocumentException {
        int style = strong ? Font.BOLD : Font.NORMAL;
        Color background = strong ? PAPER : null;
        table.addCell(styled(label, width * 3 / 4.4f, 10, style, INK, background, Element.ALIGN_LEFT));
        table.addCell(styled(amount, width * 1.4f / 4.4f, 10, style, INK, background, Element.ALIGN_RIGHT));
    }

    static PdfPCell block(String heading, float width, String... lines) throws DocumentException {
        var inner = table(1);
        inner.addCell(plain(heading, width - 8, 8, Font.BOLD, MUTED, Element.ALIGN_LEFT));
        for (int i = 0; i < lines.length; i++) if (present(lines[i]))
            inner.addCell(plain(lines[i].strip(), width - 8, i == 0 ? 11 : 9, i == 0 ? Font.BOLD : Font.NORMAL, i == 0 ? INK : MUTED, Element.ALIGN_LEFT));
        var outer = new PdfPCell(inner); outer.setBorderColor(LINE); outer.setPadding(2); outer.setBackgroundColor(PAPER); return outer;
    }

    static PdfPTable table(int columns) { var table = new PdfPTable(columns); table.setWidthPercentage(100); table.setSplitRows(false); return table; }
    static PdfPCell plain(String content, float width, float size, int style, Color colour, int align) throws DocumentException {
        var cell = styled(content, width, size, style, colour, null, align); cell.setBorder(Rectangle.NO_BORDER); return cell;
    }
    static PdfPCell styled(String content, float width, float size, int style, Color colour, Color background, int align) throws DocumentException {
        var cell = OrderExportFonts.cell(content, text(content, size, style, colour), width, size, align); cell.setBorderColor(LINE);
        if (background != null) cell.setBackgroundColor(background); return cell;
    }
    static Phrase text(String content, float size, int style, Color colour) {
        var phrase = OrderExportFonts.text(content, size, style);
        for (var element : phrase.getChunks()) if (element instanceof Chunk chunk) chunk.getFont().setColor(colour);
        return phrase;
    }
    static boolean blank(String value) { return value == null || value.isBlank(); }
    static boolean present(String value) { return !blank(value); }
}
