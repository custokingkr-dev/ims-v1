package com.custoking.ims.schoolcoreservice.catalog.domain;

import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;

class OrderDetailsExportTest {
    private static final String ORIGIN="https://portal.example.test";
    private static Map<String,Object> summary() {
        return Map.of("orderId","CK-1","orderNumber","FX-TEST-2612140009","itemLabel","Flex","schoolName","=HYPERLINK(\"bad\")",
                "productDetails",new ProductOrderDetails(null,List.of(
                        new ProductOrderDetails.ProductLine(1,321,List.of(new ProductOrderDetails.ProductField("FLEX_TYPE","Type","Star flex",null),new ProductOrderDetails.ProductField("LENGTH_FT","Length","32","ft"),new ProductOrderDetails.ProductField("BREADTH_FT","Breadth","22","ft"))),
                        new ProductOrderDetails.ProductLine(2,11,List.of(new ProductOrderDetails.ProductField("FLEX_TYPE","Type","Star flex",null),new ProductOrderDetails.ProductField("LENGTH_FT","Length","3","ft"),new ProductOrderDetails.ProductField("BREADTH_FT","Breadth","2","ft"))))));
    }
    private static List<Map<String,Object>> assets() {
        return List.of(Map.of("id",11,"assetKind","DESIGN","lineNo",1,"originalFilename","line-one.png"),
                Map.of("id",12,"assetKind","DESIGN","lineNo",2,"originalFilename","line-two.png"),
                Map.of("id",13,"assetKind","DESIGN","originalFilename","shared.pdf"),
                Map.of("id",14,"assetKind","DESIGN","lineNo",1,"originalFilename","superseded.png","supersededAt","2026-12-14"),
                Map.of("id",15,"assetKind","PRE_DELIVERY_PHOTO","originalFilename","delivery.png"));
    }
    @Test void excelKeepsBothLinesNumericQuantitiesSafeTextAndEveryCurrentDesign() throws Exception {
        var file=OrderDetailsExport.create("xlsx",summary(),assets(),ORIGIN);
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(file.bytes()))) {
            var sheet=book.getSheet("Order Details");assertThat(sheet.getLastRowNum()).isEqualTo(2);
            assertThat(sheet.getRow(1).getCell(1).getCellType()).isEqualTo(CellType.STRING);
            assertThat(sheet.getRow(1).getCell(1).getStringCellValue()).startsWith("=HYPERLINK");
            assertThat(sheet.getRow(0).getCell(5).getStringCellValue()).isEqualTo("LENGTH (FEET)");
            assertThat(sheet.getRow(1).getCell(5).getStringCellValue()).isEqualTo("32");
            assertThat(sheet.getRow(2).getCell(5).getStringCellValue()).isEqualTo("3");
            assertThat(sheet.getRow(1).getCell(7).getNumericCellValue()).isEqualTo(321);
            assertThat(sheet.getRow(2).getCell(7).getNumericCellValue()).isEqualTo(11);
            assertThat(sheet.getRow(1).getCell(8).getStringCellValue()).isEqualTo("Not provided");
            assertThat(sheet.getRow(1).getCell(9).getStringCellValue()).isEqualTo("line-one.png");
            assertThat(sheet.getRow(2).getCell(9).getStringCellValue()).isEqualTo("line-two.png");
            assertThat(sheet.getRow(2).getCell(9).getHyperlink().getAddress()).isEqualTo(ORIGIN+"/dashboard?panel=nb-work&order=CK-1#design-asset-12");
            var designs=book.getSheet("Uploaded Designs");assertThat(designs.getRow(3).getCell(0).getStringCellValue()).isEqualTo("Shared order artwork");
            assertThat((Object)designs.getRow(4)).isNull();
        }
    }
    @Test void pdfContainsBothLinesAndSharedArtworkWithoutDeliveryOrSupersededFiles() throws Exception {
        var file=OrderDetailsExport.create("pdf",summary(),assets(),ORIGIN);
        assertThat(file.contentType()).isEqualTo("application/pdf");assertThat(file.filename()).isEqualTo("Order_Details_FX-TEST-2612140009.pdf");
        try(var reader=new PdfReader(file.bytes())) {
            String text=actualText(reader);
            assertThat(text).contains("Line 1","Line 2","321","11","32","22","LENGTH (FEET)","line-one.png","line-two.png","shared.pdf","Not provided")
                    .doesNotContain("superseded.png","delivery.png");
        }
    }
    @Test void rejectsUnsafeOriginsAndUnknownFormatsWithoutFetchingAnything() {
        for(String origin:List.of("javascript:alert(1)","https://user:password@host/","https://host/path","https://host/#token"))
            assertThatThrownBy(()->OrderDetailsExport.create("xlsx",summary(),assets(),origin)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->OrderDetailsExport.create("csv",summary(),assets(),ORIGIN)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void pdfPreservesIndicSchoolNamesAndUploadedFilenames() throws Exception {
        var saved=new java.util.LinkedHashMap<>(summary());saved.put("schoolName","School \u0935\u093f\u0926\u094d\u092f\u093e \u0c35\u0c3f\u0c26\u0c4d\u0c2f");
        var files=List.<Map<String,Object>>of(Map.of("id",11,"assetKind","DESIGN","lineNo",1,"originalFilename","\u0c1a\u0c3f\u0c24\u0c4d\u0c30\u0c02.png"));
        byte[] pdf=OrderDetailsExport.create("pdf",saved,files,ORIGIN).bytes();
        String sampleDir=System.getProperty("ims.export.sampleDir");
        if(sampleDir!=null){var directory=java.nio.file.Path.of(sampleDir);java.nio.file.Files.createDirectories(directory);java.nio.file.Files.write(directory.resolve("indic-order-details.pdf"),pdf);}
        try(var reader=new PdfReader(pdf)) {
            String text=actualText(reader);
            assertThat(text).contains("School \u0935\u093f\u0926\u094d\u092f\u093e \u0c35\u0c3f\u0c26\u0c4d\u0c2f","\u0c1a\u0c3f\u0c24\u0c4d\u0c30\u0c02.png");
        }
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
    @Test void shapedLongFieldsRemainWholeAcrossPageBoundaries() throws Exception {
        var saved=new java.util.LinkedHashMap<>(summary());var lines=new java.util.ArrayList<ProductOrderDetails.ProductLine>();
        for(int line=1;line<=25;line++)lines.add(new ProductOrderDetails.ProductLine(line,line,List.of(new ProductOrderDetails.ProductField("FLEX_TYPE","Type","Line "+line+" \u0935\u093f\u0926\u094d\u092f\u093e "+"wrapped description ".repeat(18),null))));
        saved.put("productDetails",new ProductOrderDetails(null,lines));byte[] pdf=OrderDetailsExport.create("pdf",saved,List.of(),ORIGIN).bytes();
        try(var reader=new PdfReader(pdf)) {
            assertThat(reader.getNumberOfPages()).isGreaterThan(1);String text=actualText(reader);
            for(int line=1;line<=25;line++)assertThat(text).containsOnlyOnce("Line "+line+" \u0935\u093f\u0926\u094d\u092f\u093e");
        }
    }
    @Test void oversizedPdfCellsOfferExcelRatherThanSplittingOrTruncatingTheField() throws Exception {
        var saved=new java.util.LinkedHashMap<>(summary());String longText="long text ".repeat(1500);
        saved.put("productDetails",new ProductOrderDetails(null,List.of(new ProductOrderDetails.ProductLine(1,1,List.of(new ProductOrderDetails.ProductField("FLEX_TYPE","Type",longText,null))))));
        assertThatThrownBy(()->OrderDetailsExport.create("pdf",saved,List.of(),ORIGIN)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Choose Excel");
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(OrderDetailsExport.create("xlsx",saved,List.of(),ORIGIN).bytes()))) {
            assertThat(book.getSheet("Order Details").getRow(1).getCell(4).getStringCellValue()).isEqualTo(longText);
        }
    }
    @Test void genericOrdersKeepTheSameTypedSpecificationsAsTheirWorkflowTable() throws Exception {
        var saved=new java.util.LinkedHashMap<>(summary());saved.remove("productDetails");saved.put("category","CUSTOM_PRINTS");
        saved.put("lines",List.of(Map.of("lineNo",1,"selections",Map.of("VARIANT","Saved variant"),"bookCount",3,"pageCount",1)));
        saved.put("quantities",Map.of("lines",List.of(Map.of("lineNo",1,"label","Saved variant","details","Height: 2.5 ft; Width: 4 ft"))));
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(OrderDetailsExport.create("xlsx",saved,List.of(),ORIGIN).bytes()))) {
            assertThat(book.getSheet("Order Details").getRow(1).getCell(4).getStringCellValue()).contains("Saved variant","Height: 2.5 ft","Width: 4 ft");
        }
    }
    @Test void unsupportedPdfGlyphsNeverDisappearSilentlyAndExcelRemainsAvailable() throws Exception {
        var saved=new java.util.LinkedHashMap<>(summary());saved.put("schoolName","School \ud83e\udd84");
        assertThatThrownBy(()->OrderDetailsExport.create("pdf",saved,assets(),ORIGIN)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Choose Excel");
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(OrderDetailsExport.create("xlsx",saved,assets(),ORIGIN).bytes()))) {
            assertThat(book.getSheet("Order Details").getRow(1).getCell(1).getStringCellValue()).isEqualTo("School \ud83e\udd84");
        }
    }
}
