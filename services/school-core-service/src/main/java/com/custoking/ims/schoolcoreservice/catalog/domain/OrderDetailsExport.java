package com.custoking.ims.schoolcoreservice.catalog.domain;

import com.lowagie.text.Document;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import org.apache.poi.common.usermodel.HyperlinkType;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Saved order facts only. Links open the authenticated portal; no asset bytes or external URLs are fetched. */
public final class OrderDetailsExport {
    private OrderDetailsExport() { }
    public record File(byte[] bytes, String filename, String contentType) { }
    private record Value(String text, String href, Double number) {
        static Value text(Object value) { return new Value(value == null || value.toString().isBlank() ? "Not provided" : value.toString(), null, null); }
    }

    public static File create(String format, Map<String,Object> summary, List<Map<String,Object>> assets, String portalOrigin) {
        if (!List.of("pdf","xlsx").contains(format)) throw new IllegalArgumentException("Choose Excel or PDF");
        String origin = origin(portalOrigin);
        String id = String.valueOf(summary.get("orderId"));
        String orderUrl = origin + "/dashboard?panel=nb-work&order=" + java.net.URLEncoder.encode(id, java.nio.charset.StandardCharsets.UTF_8);
        List<LinkedHashMap<String,Value>> rows = rows(summary,assets,orderUrl);
        String name = String.valueOf(summary.getOrDefault("orderNumber",id));
        if (name.equals("null") || name.isBlank()) name=id;
        name = "Order_Details_" + name.replaceAll("[^A-Za-z0-9_-]","_") + "." + format;
        try {
            return new File(format.equals("pdf") ? pdf(summary,rows,assets,orderUrl) : excel(rows,assets,orderUrl), name,
                    format.equals("pdf") ? "application/pdf" : "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        } catch (java.io.IOException | com.lowagie.text.DocumentException error) {
            throw new IllegalStateException("Order details could not be exported",error);
        }
    }

    private static String origin(String value) {
        if (value == null || value.isBlank()) return "";
        try {
            URI uri=URI.create(value);
            if (!List.of("https","http").contains(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null
                    || uri.getQuery()!=null || uri.getFragment()!=null || !(uri.getPath().isEmpty() || uri.getPath().equals("/"))) throw new IllegalArgumentException();
            return uri.getScheme()+"://"+uri.getRawAuthority();
        } catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("Use the portal origin for export links"); }
    }

    private static List<LinkedHashMap<String,Value>> rows(Map<String,Object> summary, List<Map<String,Object>> assets, String orderUrl) {
        var result=new ArrayList<LinkedHashMap<String,Value>>();
        Object detail=summary.get("productDetails");
        if (summary.get("billBookDetails") instanceof BillBookDetails bill) {
            detail=new ProductOrderDetails(bill.designFileLink(),bill.lines().stream().map(line->new ProductOrderDetails.ProductLine(line.lineNo(),line.bookCount(),List.of(
                    field("SIZE",line.size()),field("PAGES PER BOOK",line.pagesPerBook()),field("PAGE COPIES",line.pageCopies()),
                    field("PAPER COLOR FIRST PAGE",line.paperColorFirstPage()),field("PAPER COLOR FIRST COPY",line.paperColorFirstCopy()),field("PAPER COLOR SECOND COPY",line.paperColorSecondCopy()),
                    field("SLIPS PER PAGE",line.slipsPerPage()),field("PRINT COLOR FIRST PAGE",line.printColorFirstPage()),field("PRINT COLOR FIRST COPY",line.printColorFirstCopy()),field("PRINT COLOR SECOND COPY",line.printColorSecondCopy()),
                    field("NUMBERING REQUIRED",line.numberingRequired()==null?null:line.numberingRequired()?"Yes":"No"),field("NUMBERING START",line.numberingStart()),field("NUMBERING BASED ON",line.numberingBasedOn())))).toList());
        }
        List<?> lines=detail instanceof ProductOrderDetails product ? product.lines() : summary.get("lines") instanceof List<?> saved ? saved : List.of();
        String sharedLink=detail instanceof ProductOrderDetails product?product.designFileLink():null;
        for (Object saved : lines) {
            var row=new LinkedHashMap<String,Value>();
            int lineNo=saved instanceof ProductOrderDetails.ProductLine line ? line.lineNo() : ((Number)((Map<?,?>)saved).get("lineNo")).intValue();
            row.put("ORDER ID",Value.text(summary.get("orderNumber")==null ? summary.get("orderId") : summary.get("orderNumber")));
            row.put("SCHOOL NAME",Value.text(summary.get("schoolName")));
            row.put("ITEM NAME",Value.text(summary.get("itemLabel")));
            row.put("LINE",new Value(Integer.toString(lineNo),null,(double)lineNo));
            int quantity;
            if (saved instanceof ProductOrderDetails.ProductLine line) {
                for (var field:line.fields()) {
                    String label=switch(field.code()) { case "FLEX_TYPE" -> "TYPE"; case "LENGTH_FT" -> "LENGTH (FEET)"; case "BREADTH_FT" -> "BREADTH (FEET)"; default -> field.label().toUpperCase(java.util.Locale.ROOT)+(field.unit()==null ? "" : " ("+field.unit()+")"); };
                    row.put(label,Value.text(field.value()));
                }
                quantity=line.quantity();
            } else {
                Map<?,?> line=(Map<?,?>)saved;
                Map<?,?> selections=line.get("selections") instanceof Map<?,?> values?values:Map.of();
                String specifications=selections.entrySet().stream().map(entry->entry.getKey()+": "+(entry.getValue() instanceof Map<?,?> value?value.get("label"):entry.getValue())).collect(java.util.stream.Collectors.joining("; "));
                // The generic workflow table uses these saved label/details facts, including typed attributes.
                if(summary.get("quantities") instanceof Map<?,?> quantities && quantities.get("lines") instanceof List<?> quantityLines) {
                    for(Object candidate:quantityLines)if(candidate instanceof Map<?,?> quantityLine && quantityLine.get("lineNo") instanceof Number number && number.intValue()==lineNo) {
                        specifications=java.util.stream.Stream.of(quantityLine.get("label"),quantityLine.get("details")).filter(value->value!=null&&!value.toString().isBlank()).map(Object::toString).collect(java.util.stream.Collectors.joining(" · "));break;
                    }
                }
                row.put("SPECIFICATIONS",Value.text(specifications));
                if ("NOTEBOOKS".equals(summary.get("category"))) row.put("PAGES PER BOOK",Value.text(line.get("pageCount")));
                quantity=((Number)line.get("bookCount")).intValue();
            }
            row.put("QUANTITY",new Value(Integer.toString(quantity),null,(double)quantity));
            row.put("REQUIRED BY",Value.text(summary.get("requiredByDate")));
            var designs=artwork(assets).stream().filter(a->a.get("lineNo") instanceof Number n && n.intValue()==lineNo).toList();
            row.put("DESIGN FILE LINK",new Value(designs.isEmpty() ? "No line design uploaded" : designs.stream().map(a->String.valueOf(a.get("originalFilename"))).collect(java.util.stream.Collectors.joining("; ")), designs.isEmpty() ? null : orderUrl+"#design-asset-"+designs.getFirst().get("id"),null));
            if (sharedLink!=null && !sharedLink.isBlank()) row.put("SHARED DESIGN FILE LINK",new Value(sharedLink,safeLink(sharedLink),null));
            result.add(row);
        }
        return result;
    }

    private static ProductOrderDetails.ProductField field(String label,Object value) {
        return new ProductOrderDetails.ProductField(label,label,value==null?null:value.toString(),null);
    }
    private static String safeLink(String value) {
        try {var uri=URI.create(value);return List.of("http","https").contains(uri.getScheme()) && uri.getHost()!=null && uri.getUserInfo()==null?value:null;}
        catch(IllegalArgumentException invalid){return null;}
    }

    private static byte[] excel(List<LinkedHashMap<String,Value>> rows,List<Map<String,Object>> assets,String orderUrl) throws java.io.IOException {
        try (var book=new XSSFWorkbook(); var output=new ByteArrayOutputStream()) {
            var sheet=book.createSheet("Order Details");
            var headers=new java.util.LinkedHashSet<String>();rows.forEach(row->headers.addAll(row.keySet()));
            var head=sheet.createRow(0);int column=0;
            var bold=book.createFont();bold.setBold(true);var headStyle=book.createCellStyle();headStyle.setFont(bold);
            var wrapped=book.createCellStyle();wrapped.setWrapText(true);
            for (String label:headers) { var cell=head.createCell(column++);cell.setCellValue(label);cell.setCellStyle(headStyle); }
            int index=1;
            for (var values:rows) {
                var row=sheet.createRow(index++);column=0;
                for (String label:headers) {
                    Value value=values.getOrDefault(label,Value.text(null));var cell=row.createCell(column++,CellType.STRING);
                    if (value.number()!=null) cell.setCellValue(value.number());else cell.setCellValue(value.text());
                    cell.setCellStyle(wrapped);
                    if (value.href()!=null && value.href().startsWith("http")) {var link=book.getCreationHelper().createHyperlink(HyperlinkType.URL);link.setAddress(value.href());cell.setHyperlink(link);}
                }
                row.setHeightInPoints(38);
            }
            sheet.createFreezePane(0,1);
            if (!rows.isEmpty()) sheet.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(0,rows.size(),0,headers.size()-1));
            for (int col=0;col<headers.size();col++) sheet.setColumnWidth(col,Math.min(60, col==headers.size()-1 ? 55 : 25)*256);
            var files=book.createSheet("Uploaded Designs");
            String[] columns={"LINE","FILE NAME","KIND","OPEN IN PORTAL"};
            for (int col=0;col<columns.length;col++) {var cell=files.getRow(0)==null ? files.createRow(0).createCell(col) : files.getRow(0).createCell(col);cell.setCellValue(columns[col]);cell.setCellStyle(headStyle);files.setColumnWidth(col,(col==3 ? 70 : 30)*256);}
            index=1;
            for (var asset:artwork(assets)) {
                var row=files.createRow(index++);row.createCell(0).setCellValue(asset.get("lineNo")==null ? "Shared order artwork" : "Line "+asset.get("lineNo"));
                row.createCell(1).setCellValue(String.valueOf(asset.get("originalFilename")));row.createCell(2).setCellValue(String.valueOf(asset.get("assetKind")));
                var cell=row.createCell(3);String url=orderUrl+"#design-asset-"+asset.get("id");cell.setCellValue(url);
                if (url.startsWith("http")) {var link=book.getCreationHelper().createHyperlink(HyperlinkType.URL);link.setAddress(url);cell.setHyperlink(link);}
            }
            files.createRow(index+1).createCell(0).setCellValue("Design links require portal sign-in. Shared artwork is not assigned to a line.");
            book.write(output);return output.toByteArray();
        }
    }

    private static byte[] pdf(Map<String,Object> summary,List<LinkedHashMap<String,Value>> rows,List<Map<String,Object>> assets,String orderUrl) throws com.lowagie.text.DocumentException {
        var output=new ByteArrayOutputStream();var document=new Document(PageSize.A4,36,36,36,36);PdfWriter.getInstance(document,output);document.open();
        float width=PageSize.A4.getWidth()-72;
        String title=Value.text(summary.get("itemLabel")).text()+" Order Details";
        var titleTable=new PdfPTable(1);titleTable.setWidthPercentage(100);titleTable.setSplitRows(false);
        var titleCell=OrderExportFonts.cell(title,OrderExportFonts.text(title,15,Font.BOLD),width,15);titleCell.setBorder(com.lowagie.text.Rectangle.NO_BORDER);titleTable.addCell(titleCell);document.add(titleTable);
        for (var row:rows) {
            var heading=new Paragraph(OrderExportFonts.text("Line "+row.get("LINE").text(),12,Font.BOLD));heading.setSpacingBefore(14);heading.setSpacingAfter(6);document.add(heading);
            var table=new PdfPTable(new float[]{1,2});table.setWidthPercentage(100);table.setSplitRows(false);
            for (var field:row.entrySet()) {
                var labelCell=OrderExportFonts.cell(field.getKey(),OrderExportFonts.text(field.getKey(),10,Font.BOLD),width/3,10);
                labelCell.setBackgroundColor(new java.awt.Color(247,249,252));table.addCell(labelCell);
                var phrase=OrderExportFonts.text(field.getValue().text(),10,Font.NORMAL);
                if (field.getValue().href()!=null) {var anchor=new com.lowagie.text.Anchor(phrase);anchor.setReference(field.getValue().href());phrase=anchor;}
                table.addCell(OrderExportFonts.cell(field.getValue().text(),phrase,width*2/3,10));
            }
            document.add(table);
        }
        document.add(new Paragraph(OrderExportFonts.text("Uploaded designs (portal sign-in required)",12,Font.BOLD)));
        var designs=new PdfPTable(1);designs.setWidthPercentage(100);designs.setSplitRows(false);
        for (var asset:artwork(assets)) {
            String label=(asset.get("lineNo")==null ? "Shared order artwork" : "Line "+asset.get("lineNo"))+": "+asset.get("originalFilename");
            var anchor=new com.lowagie.text.Anchor(OrderExportFonts.text(label,10,Font.NORMAL));anchor.setReference(orderUrl+"#design-asset-"+asset.get("id"));
            var designCell=OrderExportFonts.cell(label,anchor,width,10);designCell.setBorder(com.lowagie.text.Rectangle.NO_BORDER);designs.addCell(designCell);
        }
        if(!artwork(assets).isEmpty())document.add(designs);
        document.close();return output.toByteArray();
    }

    private static List<Map<String,Object>> artwork(List<Map<String,Object>> assets) {
        return assets.stream().filter(a->a.get("supersededAt")==null && List.of("DESIGN","PRINT_REFERENCE","DESIGN_DRAFT").contains(a.get("assetKind"))).toList();
    }
}
