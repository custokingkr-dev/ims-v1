package com.custoking.ims.schoolcoreservice.catalog.domain;


import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Saved order facts and scoped raster previews. Links open the authenticated portal; external URLs are never fetched. */
public final class OrderDetailsExport {
    private OrderDetailsExport() { }
    public record File(byte[] bytes, String filename, String contentType) { }
    record Value(String text, String href, Double number) {
        static Value text(Object value) { return new Value(value == null || value.toString().isBlank() ? "Not provided" : value.toString(), null, null); }
    }

    public static File create(String format, Map<String,Object> summary, List<Map<String,Object>> assets, String portalOrigin) {
        return create(format, summary, assets, portalOrigin, id -> OrderDesignPreview.Preview.unavailable());
    }

    public static File create(String format, Map<String,Object> summary, List<Map<String,Object>> assets, String portalOrigin,
                              java.util.function.LongFunction<OrderDesignPreview.Preview> previews) {
        if (!"pdf".equals(format)) throw new IllegalArgumentException("Only PDF export is available");
        String origin = origin(portalOrigin);
        String id = String.valueOf(summary.get("orderId"));
        String orderUrl = origin + "/dashboard?panel=nb-work&order=" + java.net.URLEncoder.encode(id, java.nio.charset.StandardCharsets.UTF_8);
        var rows = rows(summary, assets, orderUrl);
        String name = String.valueOf(summary.getOrDefault("orderNumber", id));
        if (name.equals("null") || name.isBlank()) name = id;
        name = "Order_Details_" + name.replaceAll("[^A-Za-z0-9_-]", "_") + ".pdf";
        try { return new File(OrderDetailsPdf.create(summary, rows, assets, orderUrl, previews), name, "application/pdf"); }
        catch (com.lowagie.text.DocumentException error) { throw new IllegalStateException("Order details could not be exported", error); }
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
            row.put("SUB ITEM",new Value(Integer.toString(lineNo),null,(double)lineNo));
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
            row.put("DESIGN FILE LINK",new Value(designs.isEmpty() ? "No design uploaded for this Sub Item" : designs.stream().map(a->String.valueOf(a.get("originalFilename"))).collect(java.util.stream.Collectors.joining("; ")), designs.isEmpty() ? null : orderUrl+"#design-asset-"+designs.getFirst().get("id"),null));
            if (sharedLink!=null && !sharedLink.isBlank()) row.put("SHARED DESIGN FILE LINK",new Value(sharedLink,safeLink(sharedLink),null));
            result.add(row);
        }
        return result;
    }

    private static ProductOrderDetails.ProductField field(String label,Object value) {
        return new ProductOrderDetails.ProductField(label,label,value==null?null:value.toString(),null);
    }
    static String safeLink(String value) {
        try {var uri=URI.create(value);return List.of("http","https").contains(uri.getScheme()) && uri.getHost()!=null && uri.getUserInfo()==null?value:null;}
        catch(IllegalArgumentException invalid){return null;}
    }

    static List<Map<String,Object>> artwork(List<Map<String,Object>> assets) {
        return assets.stream().filter(a->a.get("supersededAt")==null && List.of("DESIGN","PRINT_REFERENCE","DESIGN_DRAFT").contains(a.get("assetKind"))).toList();
    }
}
