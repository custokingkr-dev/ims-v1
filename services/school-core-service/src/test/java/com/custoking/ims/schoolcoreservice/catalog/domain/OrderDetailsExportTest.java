package com.custoking.ims.schoolcoreservice.catalog.domain;

import com.lowagie.text.pdf.*;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;

class OrderDetailsExportTest {
    private static final String ORIGIN="https://portal.example.test";
    private static Map<String,Object> summary() {
        return Map.of("orderId","CK-1","orderNumber","FX-TEST-2612140009","itemLabel","Flex","schoolName","Vidya Academy",
                "productDetails",new ProductOrderDetails(null,List.of(
                        new ProductOrderDetails.ProductLine(1,321,List.of(new ProductOrderDetails.ProductField("FLEX_TYPE","Type","Star flex",null),new ProductOrderDetails.ProductField("LENGTH_FT","Length","32","ft"),new ProductOrderDetails.ProductField("BREADTH_FT","Breadth","22","ft"))),
                        new ProductOrderDetails.ProductLine(2,11,List.of(new ProductOrderDetails.ProductField("FLEX_TYPE","Type","Star flex",null),new ProductOrderDetails.ProductField("LENGTH_FT","Length","3","ft"),new ProductOrderDetails.ProductField("BREADTH_FT","Breadth","2","ft"))))));
    }
    private static List<Map<String,Object>> assets() {
        return List.of(Map.of("id",11,"assetKind","DESIGN","lineNo",1,"originalFilename","sub-item-one.png","contentType","image/png"),
                Map.of("id",12,"assetKind","DESIGN","lineNo",2,"originalFilename","sub-item-two.png","contentType","image/png"),
                Map.of("id",13,"assetKind","DESIGN","originalFilename","shared.pdf","contentType","application/pdf"),
                Map.of("id",14,"assetKind","DESIGN","lineNo",1,"originalFilename","superseded.png","supersededAt","2026-12-14"),
                Map.of("id",15,"assetKind","PRE_DELIVERY_PHOTO","originalFilename","delivery.png"));
    }
    @Test void pdfHasOneOrderHeaderSeparateSubItemsAndOnlyCurrentArtwork() throws Exception {
        var file=OrderDetailsExport.create("pdf",summary(),assets(),ORIGIN);
        assertThat(file.contentType()).isEqualTo("application/pdf");assertThat(file.filename()).isEqualTo("Order_Details_FX-TEST-2612140009.pdf");
        try(var reader=new PdfReader(file.bytes())) {
            assertThat(actualText(reader)).contains("Sub Item 1","Sub Item 2","321","11","32","22","Length (feet)","sub-item-one.png","sub-item-two.png","shared.pdf","Not provided")
                    .containsOnlyOnce("Vidya Academy").doesNotContain("superseded.png","delivery.png","Line 1","Line 2");
        }
    }
    @Test void rejectsExcelAndOtherFormatsAndUnsafeOrigins() {
        for(String format:List.of("xlsx","csv","html"))
            assertThatThrownBy(()->OrderDetailsExport.create(format,summary(),assets(),ORIGIN)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Only PDF");
        for(String origin:List.of("javascript:alert(1)","https://user:password@host/","https://host/path","https://host/#token"))
            assertThatThrownBy(()->OrderDetailsExport.create("pdf",summary(),assets(),origin)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void embedsPngJpegAndWebpWithLinksAndKeepsDocumentsAsLinks() throws Exception {
        var files=List.<Map<String,Object>>of(
            Map.of("id",11,"assetKind","DESIGN","lineNo",1,"originalFilename","landscape.png","contentType","image/png"),
            Map.of("id",12,"assetKind","PRINT_REFERENCE","lineNo",2,"originalFilename","portrait.jpg","contentType","image/jpeg"),
            Map.of("id",13,"assetKind","PRINT_REFERENCE","originalFilename","reference.webp","contentType","image/webp"),
            Map.of("id",14,"assetKind","DESIGN_DRAFT","originalFilename","document.pdf","contentType","application/pdf"),
            Map.of("id",15,"assetKind","DESIGN_DRAFT","originalFilename","original.cdr","contentType","application/vnd.corel-draw"));
        var bytes=Map.of(11L, picture("png",640,220),12L,picture("jpeg",100,240),13L,java.util.Base64.getDecoder().decode("UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEADsD+JaQAA3AAAAAA"));
        var loaded=new java.util.ArrayList<Long>();
        byte[] pdf=OrderDetailsExport.create("pdf",summary(),files,ORIGIN,id->{loaded.add(id);return OrderDesignPreview.render(bytes.get(id));}).bytes();
        try(var reader=new PdfReader(pdf)) {
            assertThat(images(reader)).isEqualTo(3);assertThat(loaded).containsExactly(11L,12L,13L);
            assertThat(actualText(reader)).contains("landscape.png","portrait.jpg","reference.webp","document.pdf","original.cdr").doesNotContain("Preview unavailable");
            int links=0;for(int page=1;page<=reader.getNumberOfPages();page++) {
                var annotations=reader.getPageN(page).getAsArray(PdfName.ANNOTS);if(annotations==null)continue;
                for(int index=0;index<annotations.size();index++) {var action=annotations.getAsDict(index).getAsDict(PdfName.A);if(action!=null&&action.getAsString(PdfName.URI)!=null){assertThat(action.getAsString(PdfName.URI).toUnicodeString()).startsWith(ORIGIN+"/dashboard?panel=nb-work&order=CK-1#design-asset-");links++;}}
            }
            assertThat(links).isEqualTo(5);
        }
        sample("artwork-order-details.pdf",pdf);
    }
    @Test void unavailableOrOverBudgetImagesKeepTheirOriginalLinksAndExplicitNotes() throws Exception {
        byte[] pdf=OrderDetailsExport.create("pdf",summary(),assets(),ORIGIN,id->id==11?OrderDesignPreview.Preview.unavailable():new OrderDesignPreview.Preview(new byte[12*1024*1024+1],null)).bytes();
        try(var reader=new PdfReader(pdf)){assertThat(images(reader)).isZero();assertThat(actualText(reader)).contains("Preview unavailable","Preview omitted","sub-item-one.png","sub-item-two.png");}
    }
    @Test void pdfPreservesIndicSchoolNamesAndUploadedFilenames() throws Exception {
        var saved=new java.util.LinkedHashMap<>(summary());saved.put("schoolName","School \u0935\u093f\u0926\u094d\u092f\u093e \u0c35\u0c3f\u0c26\u0c4d\u0c2f");
        var files=List.<Map<String,Object>>of(Map.of("id",11,"assetKind","DESIGN","lineNo",1,"originalFilename","\u0c1a\u0c3f\u0c24\u0c4d\u0c30\u0c02.png"));
        byte[] pdf=OrderDetailsExport.create("pdf",saved,files,ORIGIN).bytes();sample("indic-order-details.pdf",pdf);
        try(var reader=new PdfReader(pdf)){assertThat(actualText(reader)).contains(saved.get("schoolName").toString(),files.getFirst().get("originalFilename").toString());}
    }
    @Test void everyDetailedProductUsesTheSameSubItemLayout() throws Exception {
        for(String category:List.of("FLIERS","FLEX","BELTS","TIES","FLUTE_BOARDS","CERTIFICATES","REPORT_CARDS","BROCHURES","STANDEES")) {
            var saved=new java.util.LinkedHashMap<>(summary());saved.put("category",category);saved.put("itemLabel",category);
            try(var reader=new PdfReader(OrderDetailsExport.create("pdf",saved,assets(),ORIGIN).bytes())){assertThat(actualText(reader)).contains(category,"Sub Item 1","Sub Item 2","Length (feet)","Shared order artwork");}
        }
    }
    @Test void notebookAndGenericOrdersRetainTypedSavedSpecifications() throws Exception {
        for(String category:List.of("NOTEBOOKS","CUSTOM_PRINTS")) {
            var saved=new java.util.LinkedHashMap<>(summary());saved.remove("productDetails");saved.put("category",category);saved.put("itemLabel",category);
            saved.put("lines",List.of(Map.of("lineNo",1,"selections",Map.of("VARIANT","Saved variant"),"bookCount",3,"pageCount",120)));
            saved.put("quantities",Map.of("lines",List.of(Map.of("lineNo",1,"label","Saved variant","details","Height: 2.5 ft; Width: 4 ft"))));
            byte[] pdf=OrderDetailsExport.create("pdf",saved,List.of(),ORIGIN).bytes();
            try(var reader=new PdfReader(pdf)){assertThat(actualText(reader)).contains("Sub Item 1","Saved variant","Height: 2.5 ft","Width: 4 ft");if(category.equals("NOTEBOOKS"))assertThat(actualText(reader)).contains("Pages per book","120");}
            sample(category.toLowerCase(java.util.Locale.ROOT)+"-order-details.pdf",pdf);
        }
    }
    @Test void billBooksKeepCopiesCustomPagesNumberingAndColoursInTheSameLayout() throws Exception {
        var saved=new java.util.LinkedHashMap<>(summary());saved.remove("productDetails");saved.put("itemLabel","Bill Books");saved.put("category","BILLBOOKS");
        saved.put("orderNumber","BB-TEST-2612140009");
        saved.put("billBookDetails",new BillBookDetails(null,List.of(new BillBookDetails.BillBookLine(1,"A5",75,3,"White","Pink","Yellow",2,"Blue","Black","Black",24,true,501,"Slips"))));
        byte[] logo=picture("png",640,220);
        byte[] pdf=OrderDetailsExport.create("pdf",saved,List.of(assets().get(0),assets().get(2)),ORIGIN,id->OrderDesignPreview.render(logo)).bytes();sample("bill-book-order-details.pdf",pdf);
        try(var reader=new PdfReader(pdf)){assertThat(actualText(reader)).contains("Bill Books","Sub Item 1","Pages per book","75","Page copies","3","Pink","501","Slips");}
    }
    @Test void currentDesignsWithoutMatchingSavedSpecificationsAreStillListedExplicitly() throws Exception {
        var saved=new java.util.LinkedHashMap<>(summary());var details=(ProductOrderDetails)saved.get("productDetails");
        saved.put("productDetails",new ProductOrderDetails(null,List.of(details.lines().getFirst())));
        try(var reader=new PdfReader(OrderDetailsExport.create("pdf",saved,assets(),ORIGIN).bytes())){
            assertThat(actualText(reader)).contains("sub-item-two.png","Sub Item 2 (not in saved details)","Shared order artwork");
        }
    }
    @Test void shapedLongFieldsRemainWholeAcrossPages() throws Exception {
        var saved=new java.util.LinkedHashMap<>(summary());var lines=new java.util.ArrayList<ProductOrderDetails.ProductLine>();
        for(int line=1;line<=25;line++)lines.add(new ProductOrderDetails.ProductLine(line,line,List.of(new ProductOrderDetails.ProductField("SPECIFICATION","Specification","Spec "+line+" \u0935\u093f\u0926\u094d\u092f\u093e "+"wrapped description ".repeat(18),null))));
        saved.put("productDetails",new ProductOrderDetails(null,lines));byte[] pdf=OrderDetailsExport.create("pdf",saved,List.of(),ORIGIN).bytes();sample("multipage-order-details.pdf",pdf);
        try(var reader=new PdfReader(pdf)){assertThat(reader.getNumberOfPages()).isGreaterThan(1);String text=actualText(reader);for(int line=1;line<=25;line++)assertThat(text).containsOnlyOnce("Spec "+line+" \u0935\u093f\u0926\u094d\u092f\u093e");}
    }
    @Test void oversizedFieldsAndUnsupportedGlyphsNeverDisappearSilentlyOrOfferRemovedExcel() {
        var saved=new java.util.LinkedHashMap<>(summary());saved.put("schoolName","School \ud83e\udd84");
        assertThatThrownBy(()->OrderDetailsExport.create("pdf",saved,assets(),ORIGIN)).isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("Excel");
        saved.put("schoolName","Saved school");saved.put("productDetails",new ProductOrderDetails(null,List.of(new ProductOrderDetails.ProductLine(1,1,List.of(new ProductOrderDetails.ProductField("TYPE","Type","long text ".repeat(1500),null))))));
        assertThatThrownBy(()->OrderDetailsExport.create("pdf",saved,List.of(),ORIGIN)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("too large").hasMessageNotContaining("Excel");
    }
    private static byte[] picture(String format,int width,int height)throws Exception {
        var image=new java.awt.image.BufferedImage(width,height,java.awt.image.BufferedImage.TYPE_INT_RGB);var graphics=image.createGraphics();
        try{graphics.setColor(new java.awt.Color(10,78,60));graphics.fillRect(0,0,width,height);graphics.setColor(java.awt.Color.WHITE);graphics.setFont(new java.awt.Font("Dialog",java.awt.Font.BOLD,Math.max(12,width/18)));graphics.drawString("VIDYA ACADEMY",Math.max(4,width/15),Math.max(16,height/2));}finally{graphics.dispose();}
        var out=new java.io.ByteArrayOutputStream();javax.imageio.ImageIO.write(image,format,out);return out.toByteArray();
    }
    static int images(PdfReader reader) {
        var seen=new java.util.HashSet<Integer>();
        for(int page=1;page<=reader.getNumberOfPages();page++) {
            var objects=reader.getPageN(page).getAsDict(PdfName.RESOURCES).getAsDict(PdfName.XOBJECT);if(objects==null)continue;
            for(var key:objects.getKeys()){var raw=objects.get(key);if(PdfReader.getPdfObject(raw) instanceof PdfDictionary item&&PdfName.IMAGE.equals(item.getAsName(PdfName.SUBTYPE)))seen.add(((PRIndirectReference)raw).getNumber());}
        }return seen.size();
    }
    private static void sample(String name,byte[] bytes)throws Exception {
        String folder=System.getProperty("ims.export.sampleDir");if(folder==null)return;var directory=java.nio.file.Path.of(folder);java.nio.file.Files.createDirectories(directory);java.nio.file.Files.write(directory.resolve(name),bytes);
    }
    private static String actualText(PdfReader reader) throws Exception {
        var text=new StringBuilder();
        for(int page=1;page<=reader.getNumberOfPages();page++) {
            var tokens=new com.lowagie.text.pdf.PRTokeniser(reader.getPageContent(page));
            try {
                var parser=new com.lowagie.text.pdf.PdfContentParser(tokens);
                while(true) {
                    var operands=parser.parse(null);if(operands.isEmpty())break;
                    for(var operand:operands)if(operand instanceof com.lowagie.text.pdf.PdfDictionary properties) {
                        var original=properties.getAsString(new com.lowagie.text.pdf.PdfName("ActualText"));
                        if(original!=null)text.append(original.toUnicodeString()).append('\n');
                    }
                }
            } finally {tokens.close();}
        }
        return text.toString();
    }
}
