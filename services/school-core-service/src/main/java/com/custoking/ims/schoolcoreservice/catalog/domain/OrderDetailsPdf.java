package com.custoking.ims.schoolcoreservice.catalog.domain;

import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongFunction;

/** One report layout for saved category specifications and authenticated, current artwork. */
final class OrderDetailsPdf {
    private static final Color INK = new Color(24, 56, 46), MUTED = new Color(90, 108, 100), PAPER = new Color(244, 247, 245), LINE = new Color(220, 229, 223);
    private static final float WIDTH = PageSize.A4.getWidth() - 80;
    private static final Set<String> COMMON = Set.of("ORDER ID", "SCHOOL NAME", "ITEM NAME", "SUB ITEM", "QUANTITY", "REQUIRED BY", "DESIGN FILE LINK", "SHARED DESIGN FILE LINK");
    private OrderDetailsPdf() { }

    static byte[] create(Map<String,Object> summary, List<LinkedHashMap<String,OrderDetailsExport.Value>> rows,
                         List<Map<String,Object>> assets, String orderUrl, LongFunction<OrderDesignPreview.Preview> previews) throws DocumentException {
        var output = new ByteArrayOutputStream();
        var document = new Document(PageSize.A4, 40, 40, 38, 52);
        var writer = PdfWriter.getInstance(document, output);
        String number = value(summary.get("orderNumber") == null ? summary.get("orderId") : summary.get("orderNumber"));
        writer.setPageEvent(new PdfPageEventHelper() {
            @Override public void onEndPage(PdfWriter current, Document page) {
                var canvas = current.getDirectContent(); canvas.setColorStroke(LINE); canvas.moveTo(40, 37); canvas.lineTo(PageSize.A4.getWidth()-40, 37); canvas.stroke();
                ColumnText.showTextAligned(canvas, Element.ALIGN_LEFT, text("Order " + number, 8, Font.NORMAL, MUTED), 40, 24, 0);
                ColumnText.showTextAligned(canvas, Element.ALIGN_RIGHT, text("Page " + current.getPageNumber(), 8, Font.NORMAL, MUTED), PageSize.A4.getWidth()-40, 24, 0);
            }
        });
        document.addTitle("Order Details - " + number); document.addCreator("Custoking"); document.open();
        var header = table(1);
        for (var identity : List.of(cell("CUSTOKING  /  ORDER DETAILS", WIDTH, 9, Font.BOLD, MUTED, null),
            cell(number, WIDTH, 20, Font.BOLD, INK, null), cell(value(summary.get("schoolName")), WIDTH, 14, Font.NORMAL, INK, null))) {
            identity.setBorder(Rectangle.NO_BORDER); header.addCell(identity);
        }
        header.setSpacingAfter(12); document.add(header);

        var meta = table(3);
        long total = rows.stream().map(row -> row.get("QUANTITY").text()).mapToLong(Long::parseLong).sum();
        for (String item : List.of("Item\n" + value(summary.get("itemLabel")), "Required by\n" + date(summary.get("requiredByDate")), "Quantity\n" + total + "  /  " + rows.size() + (rows.size()==1 ? " Sub Item" : " Sub Items")))
            meta.addCell(cell(item, WIDTH / 3, 10, Font.NORMAL, INK, PAPER));
        meta.setSpacingAfter(18); document.add(meta);

        List<Map<String,Object>> current = OrderDetailsExport.artwork(assets);
        int[] remainingPreviewBytes = {12 * 1024 * 1024};
        var rendered = new java.util.HashSet<Object>();
        for (var row : rows) {
            int subItem = Integer.parseInt(row.get("SUB ITEM").text());
            var specs = table(2);
            var heading = cell("Sub Item " + subItem + "    |    Quantity " + row.get("QUANTITY").text(), WIDTH, 12, Font.BOLD, Color.WHITE, INK);
            heading.setColspan(2); specs.addCell(heading); specs.setHeaderRows(1);
            for (var field : row.entrySet()) if (!COMMON.contains(field.getKey())) {
                specs.addCell(cell(label(field.getKey()), WIDTH / 2, 10, Font.NORMAL, MUTED, PAPER));
                specs.addCell(cell(field.getValue().text(), WIDTH / 2, 10, Font.NORMAL, INK, null));
            }
            specs.setSpacingAfter(8); document.add(specs);
            for (var asset : current) if (asset.get("lineNo") instanceof Number n && n.intValue() == subItem) {
                artwork(document, asset, "Sub Item " + subItem, orderUrl, previews, remainingPreviewBytes);
                rendered.add(asset.get("id"));
            }
            var gap = new Paragraph(" "); gap.setSpacingAfter(4); document.add(gap);
        }

        var shared = current.stream().filter(asset -> !rendered.contains(asset.get("id"))).toList();
        var sharedLinks = rows.stream().map(row -> row.get("SHARED DESIGN FILE LINK")).filter(java.util.Objects::nonNull).map(value -> value.text()).distinct().toList();
        if (!shared.isEmpty() || !sharedLinks.isEmpty() || current.isEmpty()) {
            String section = "Uploaded designs";
            if (current.isEmpty() && sharedLinks.isEmpty()) {
                var empty = table(1);empty.setKeepTogether(true);
                empty.addCell(sectionHeading(section));empty.addCell(cell("No design uploaded for this order.",WIDTH,10,Font.NORMAL,MUTED,null));document.add(empty);
            }
            for (var asset : shared) {
                String scope = asset.get("lineNo") instanceof Number n ? "Sub Item " + n.intValue() + " (not in saved details)" : "Shared order artwork";
                artwork(document, asset, scope, orderUrl, previews, remainingPreviewBytes, section);section = null;
            }
            for (String link : sharedLinks) {
                var source = new Anchor(text(link, 9, Font.NORMAL, INK)); String safe = OrderDetailsExport.safeLink(link); if (safe != null) source.setReference(safe);
                var links = table(1); links.setKeepTogether(true);if(section!=null)links.addCell(sectionHeading(section));section=null;
                links.addCell(linkCell("Saved design link: " + link, source, WIDTH, 9)); links.setSpacingAfter(8); document.add(links);
            }
        }
        document.close(); return output.toByteArray();
    }

    private static void artwork(Document document, Map<String,Object> asset, String scope, String orderUrl,
                                LongFunction<OrderDesignPreview.Preview> previews, int[] remaining) throws DocumentException {
        artwork(document, asset, scope, orderUrl, previews, remaining, null);
    }
    private static void artwork(Document document, Map<String,Object> asset, String scope, String orderUrl,
                                LongFunction<OrderDesignPreview.Preview> previews, int[] remaining, String section) throws DocumentException {
        String name = value(asset.get("originalFilename"));
        var block = table(1); block.setKeepTogether(true);
        if(section!=null)block.addCell(sectionHeading(section));
        block.addCell(cell(scope + " - " + name, WIDTH, 10, Font.BOLD, INK, PAPER));
        String kind = switch(String.valueOf(asset.get("assetKind"))) {case "DESIGN_DRAFT" -> "Design draft";case "PRINT_REFERENCE" -> "Print reference";default -> "Order artwork";};
        String action = kind + " - Open original file in portal";
        var link = new Anchor(text(action, 9, Font.NORMAL, INK)); link.setReference(orderUrl + "#design-asset-" + asset.get("id"));
        block.addCell(linkCell(action, link, WIDTH, 9));
        boolean raster = Set.of("image/png", "image/jpeg", "image/webp").contains(String.valueOf(asset.get("contentType")));
        if (raster) {
            var preview = remaining[0] > 0 ? previews.apply(((Number)asset.get("id")).longValue()) : null;
            if (preview != null && preview.bytes() != null && preview.bytes().length <= remaining[0]) {
                try {
                    var image = Image.getInstance(preview.bytes());
                    image.scaleToFit(Math.min(WIDTH-20,image.getWidth()), Math.min(230,image.getHeight())); image.setAlignment(Element.ALIGN_CENTER);
                    var imageCell = new PdfPCell(); imageCell.setPadding(10); imageCell.setBorderColor(LINE); imageCell.addElement(image); block.addCell(imageCell);
                    remaining[0] -= preview.bytes().length;
                } catch (java.io.IOException invalid) { block.addCell(cell(OrderDesignPreview.Preview.unavailable().note(), WIDTH, 9, Font.NORMAL, MUTED, null)); }
            } else {
                String note = remaining[0] <= 0 || preview != null && preview.bytes() != null
                    ? "Preview omitted to keep the PDF within size limits. Open the original file using the link."
                    : preview == null ? OrderDesignPreview.Preview.unavailable().note() : preview.note();
                block.addCell(cell(note, WIDTH, 9, Font.NORMAL, MUTED, null));
            }
        } else block.addCell(cell("Document design. Open the original file using the link.", WIDTH, 9, Font.NORMAL, MUTED, null));
        block.setSpacingAfter(12); document.add(block);
    }

    private static PdfPTable table(int columns) { var table = new PdfPTable(columns); table.setWidthPercentage(100); table.setSplitRows(false); return table; }
    private static PdfPCell sectionHeading(String title) throws DocumentException {
        var heading=cell(title,WIDTH,13,Font.BOLD,INK,null);heading.setBorder(Rectangle.NO_BORDER);return heading;
    }
    private static PdfPCell cell(String content, float width, float size, int style, Color colour, Color background) throws DocumentException {
        var cell = OrderExportFonts.cell(content, text(content, size, style, colour), width, size); cell.setBorderColor(LINE);
        if (background != null) cell.setBackgroundColor(background); return cell;
    }
    private static PdfPCell linkCell(String content, Phrase phrase, float width, float size) throws DocumentException {
        var cell = OrderExportFonts.cell(content, phrase, width, size); cell.setBorderColor(LINE); return cell;
    }
    private static Phrase text(String content, float size, int style, Color colour) {
        var phrase = OrderExportFonts.text(content, size, style);
        for (var element : phrase.getChunks()) if (element instanceof Chunk chunk) chunk.getFont().setColor(colour);
        return phrase;
    }
    private static String value(Object value) { return value == null || value.toString().isBlank() ? "Not provided" : value.toString(); }
    private static String date(Object value) {
        if (value == null) return "Not provided";
        try { return java.time.LocalDate.parse(value.toString()).format(java.time.format.DateTimeFormatter.ofPattern("dd MMM yyyy", java.util.Locale.ENGLISH)); }
        catch (java.time.format.DateTimeParseException invalid) { return value(value); }
    }
    private static String label(String original) {
        String result = original.toLowerCase(java.util.Locale.ENGLISH);
        return Character.toUpperCase(result.charAt(0)) + result.substring(1).replace("gsm", "GSM").replace("cdr", "CDR").replace("pdf", "PDF");
    }
}
