package com.custoking.ims.schoolcoreservice.catalog.domain;

import com.custoking.ims.schoolcoreservice.infrastructure.CatalogOrderAssetStorage;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.ZipInputStream;
import static com.custoking.ims.schoolcoreservice.catalog.domain.ProductFormRuleEngine.*;

/** Bounded, explicit intake. Workbook identity never selects a school or creates an order. */
public final class AwardsWorkbookParser {
    public static final long MAX_BYTES=10L*1024*1024;
    public record Preview(String fileName,String sha256,String categoryCode,Map<String,Object> orderSelections,List<Line> lines,List<String> errors,List<String> warnings,List<Image> images) { }
    public record Line(String sourceSheet,int sourceRow,String lineKey,Map<String,Object> selections,Integer bookCount,int pageCount,List<String> errors) { }
    public record Image(String lineKey,String name,String contentType,String base64) { }
    private final CatalogOrderAssetStorage storage;
    public AwardsWorkbookParser(){this(new CatalogOrderAssetStorage("","local",".data/catalog-assets"));}
    public AwardsWorkbookParser(CatalogOrderAssetStorage storage){this.storage=storage;}

    public Preview parse(byte[] bytes,String fileName,Map<String,Object> definition) {
        if(bytes==null||bytes.length==0||bytes.length>MAX_BYTES)throw new IllegalArgumentException("Upload a nonempty .xlsx workbook of 10 MB or smaller");
        String name=fileName==null?"":fileName.replace('\\','/');name=name.substring(name.lastIndexOf('/')+1);
        if(!name.toLowerCase(Locale.ROOT).endsWith(".xlsx")||name.length()>255)throw new IllegalArgumentException("Upload an .xlsx workbook");
        if(!AwardsOrderPolicy.applies(definition))throw new IllegalArgumentException("This form snapshot does not support awards workbook import");
        String category=String.valueOf(map(definition.get("category")).get("code"));String hash=sha(bytes);
        var errors=new ArrayList<String>();var warnings=new ArrayList<String>();var lines=new ArrayList<Line>();var images=new ArrayList<Image>();var order=new LinkedHashMap<String,Object>();
        zipBudget(bytes);
        try(var workbook=new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            if(workbook.getNumberOfSheets()>10)throw new IllegalArgumentException("The workbook has too many sheets (maximum 10)");
            for(int n=0;n<workbook.getNumberOfSheets();n++) {
                if(workbook.isSheetHidden(n)||workbook.isSheetVeryHidden(n))continue;
                var sheet=workbook.getSheetAt(n);
                if(sheet.getLastRowNum()>1000)throw new IllegalArgumentException("The workbook has too many rows (maximum 1000 per sheet)");
                Map<String,Integer> columns=null;int header=-1;
                for(var row:sheet) {
                    if(row.getLastCellNum()>80)throw new IllegalArgumentException("The workbook has too many columns (maximum 80)");
                    for(var cell:row) {
                        String key=canonical(text(cell),category);if(Set.of("RIBBON_SOURCE","HOOK_SOURCE").contains(key)) {
                            String answer=text(row.getCell(cell.getColumnIndex()+1)).strip().toUpperCase(Locale.ROOT);
                            if(!answer.isBlank())order.put(key,answer);
                        }
                    }
                    var candidate=new LinkedHashMap<String,Integer>();for(var cell:row){String key=canonical(text(cell),category);if(!key.isEmpty())candidate.put(key,cell.getColumnIndex());}
                    boolean match=category.equals("TROPHIES")?candidate.containsKey("VARIANT")&&candidate.containsKey("COUNT"):
                        category.equals("TIES")?candidate.containsKey("TIE_TYPE")&&candidate.containsKey("COUNT"):candidate.containsKey("GOLD_QTY")&&(candidate.containsKey("SILVER_QTY")||candidate.containsKey("BRONZE_QTY"));
                    if(match){columns=candidate;header=row.getRowNum();break;}
                }
                if(columns==null)continue;
                var sheetLines=new LinkedHashMap<Integer,Line>();
                for(int r=header+1;r<=sheet.getLastRowNum();r++) {
                    var row=sheet.getRow(r);if(row==null)continue;
                    var selections=new LinkedHashMap<String,Object>();var rowErrors=new ArrayList<String>();String count=null;
                    boolean nonempty=false;
                    for(var column:columns.entrySet()) {
                        var cell=row.getCell(column.getValue());String value=text(cell).strip();if(!value.isBlank())nonempty=true;
                        if(cell!=null&&(cell.getCellType()==CellType.FORMULA||cell.getCellType()==CellType.ERROR))rowErrors.add("Formulas and error cells are not accepted: "+cell.getAddress());
                        if(column.getKey().equals("COUNT"))count=value;
                        else if(column.getKey().equals("IMAGE")){if(!value.isBlank())warnings.add(sheet.getSheetName()+" row "+(r+1)+": image links are not fetched; upload the original image explicitly");}
                        else if(!value.isBlank())selections.put(column.getKey(),normalize(column.getKey(),value,definition));
                    }
                    if(!nonempty)continue;
                    if(selections.values().stream().anyMatch(v->Set.of("TOTAL","GRAND TOTAL").contains(v.toString().toUpperCase(Locale.ROOT)))){warnings.add(sheet.getSheetName()+" row "+(r+1)+": excluded labelled total row");continue;}
                    // Skip repeated header rows, never real rows with unknown options.
                    if(List.of("VARIANT","TIE_TYPE","GOLD_QTY").stream().anyMatch(k->selections.containsKey(k)&&canonical(String.valueOf(selections.get(k)),category).equals(k)))continue;
                    Integer books=null;
                    try {if(!category.equals("MEDALS"))books=positiveInt(new java.math.BigDecimal(count==null?"":count),"quantity");
                        else {long total=0;for(String color:List.of("GOLD","SILVER","BRONZE"))total+=AwardsOrderPolicy.quantity(selections.getOrDefault(color+"_QTY",0),color);if(total<1||total>Integer.MAX_VALUE)throw new IllegalArgumentException("Medal total must be a positive whole number up to 2147483647");books=(int)total;}
                    }catch(RuntimeException invalid){rowErrors.add(invalid.getMessage());}
                    String key=UUID.nameUUIDFromBytes((hash+"|"+sheet.getSheetName()+"|"+(r+1)).getBytes(StandardCharsets.UTF_8)).toString();
                    var raw=row("selections",selections,"bookCount",books,"pageCount",1);
                    try{new ProductFormRuleEngine().normalise(definition,order,List.of(raw));}
                    catch(ProductFormValidationException invalid){rowErrors.addAll(invalid.fieldErrors().values());}
                    var line=new Line(sheet.getSheetName(),r+1,key,selections,books,1,rowErrors);lines.add(line);sheetLines.put(r,line);
                    if(lines.size()>500)throw new IllegalArgumentException("The workbook has too many product lines (maximum 500)");
                }
                var drawing=sheet.getDrawingPatriarch();
                if(drawing!=null)for(var shape:drawing.getShapes())if(shape instanceof XSSFPicture picture) {
                    var anchor=picture.getClientAnchor();var line=anchor==null?null:sheetLines.get(anchor.getRow1());
                    if(line==null){warnings.add("An image on "+sheet.getSheetName()+" is not anchored to a product row; upload it explicitly");continue;}
                    try {
                        if(images.size()>=100)throw new IllegalArgumentException("Too many embedded images (maximum 100)");
                        var data=picture.getPictureData();byte[] content=data.getData();
                        var asset=storage.validate(content,"workbook-row-"+line.sourceRow()+"."+data.suggestFileExtension(),"DESIGN",CatalogOrderAssetStorage.MAX_BYTES);
                        long total=images.stream().mapToLong(i->(long)i.base64().length()*3/4).sum()+content.length;
                        if(total>12L*1024*1024)throw new IllegalArgumentException("Embedded image total exceeds 12 MB");
                        images.add(new Image(line.lineKey(),asset.filename(),asset.contentType(),Base64.getEncoder().encodeToString(content)));
                    }catch(RuntimeException invalid){line.errors().add("Embedded image: "+invalid.getMessage());}
                }
            }
        } catch(IllegalArgumentException invalid){throw invalid;}catch(Exception invalid){throw new IllegalArgumentException("Could not read a valid .xlsx workbook",invalid);}
        if(lines.isEmpty())errors.add(category.equals("MEDALS")?"This Medal specification is a blank template or has no completed quantity table. Enter award wording, quantities, ribbon and explicit YES/NO choices before importing.":"No product table found. Include the type / code and quantity columns.");
        for(var line:lines)for(String error:line.errors())errors.add(line.sourceSheet()+" row "+line.sourceRow()+": "+error);
        return new Preview(name,hash,category,order,lines,errors,warnings,images);
    }
    private static String normalize(String key,String value,Map<String,Object> definition) {
        String clean=value.strip();String upper=clean.toUpperCase(Locale.ROOT).replaceAll("\\s+"," ");
        if(key.equals("VARIANT")) {
            String code=upper.replaceAll("\\s","");if(!code.startsWith("T_"))code="T_"+code.replace('-','_');return code;
        }
        if(key.equals("TIE_TYPE"))return switch(upper){case "COTTON STITCHED TIE","COTTON","CLOTH","CLOTH TIE"->"CLOTH";case "SATIN TIE","SATIN"->"SATIN";case "SATIN TIE WITH LOGO","SATIN WITH LOGO"->"SATIN_WITH_LOGO";case "READYMADE TIE","READYMADE TIES","READYMADE"->"READYMADE";default->upper;};
        if(key.equals("LENGTH")){String length=upper.replaceAll("\\s*(INCHES|INCH|IN|\"|')$","").strip();if(length.equals("48")||upper.equals("LONG TIE"))return "LONG_TIE";if(length.matches("10|11|12|14|16"))return "LEN_"+length;}
        if(key.equals("RIBBON_TYPE")){String ribbon=upper.replace("SARTIN","SATIN");return switch(ribbon){case "SATIN 0.5 INCH","SATIN HALF INCH"->"SATIN_HALF_INCH";case "SATIN 1 INCH"->"SATIN_1_INCH";case "SATIN 2 INCH"->"SATIN_2_INCH";case "MULTICOLOR 12 MM"->"MULTICOLOR_12_MM";case "MULTICOLOR 16 MM"->"MULTICOLOR_16_MM";case "MULTICOLOR 20 MM"->"MULTICOLOR_20_MM";default->upper;};}
        if(key.endsWith("STICKER_ONLY")||key.equals("HOOK_NEEDED"))return upper;
        return clean;
    }
    private static String canonical(String value,String category) {
        String key=value.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]","");
        return switch(key){
            case "CATEGORY","AWARD","AWARDTEXT","CATEGORYTEXT","DESCRIPTION"->category.equals("TIES")?"CATEGORY_TEXT":"AWARD_TEXT";
            case "TROPHYCODE","TOPHYCODE","CODE","VARIANT","MODELSIZE"->"VARIANT";
            case "QUANTITY","QTY","COUNT"->"COUNT";case "TIETYPE","TYPEOFTIE"->"TIE_TYPE";case "LENGTH","TIELENGTH","LENGTHINCH"->"LENGTH";
            case "ONLYSTICKERNEEDED","ONLYSTICKERSNEEDED","STICKERONLY"->"STICKER_ONLY";
            case "GOLD","GOLDQTY","QUANTITYOFGOLD"->"GOLD_QTY";case "SILVER","SILVERQTY","QUANTITYOFSILVER"->"SILVER_QTY";case "BRONZE","BRONZEQTY","QUANTITYOFBRONZE"->"BRONZE_QTY";
            case "GOLDSTICKERONLY","ONLYSTICKERSNEEDEDFORGOLD"->"GOLD_STICKER_ONLY";case "SILVERSTICKERONLY","ONLYSTICKERSNEEDEDFORSILVER"->"SILVER_STICKER_ONLY";case "BRONZESTICKERONLY","ONLYSTICKERSNEEDEDFORBRONZE"->"BRONZE_STICKER_ONLY";
            case "RIBBON","RIBBONTYPE"->"RIBBON_TYPE";case "HOOKNEEDED","RIBBONHOOKNEEDED"->"HOOK_NEEDED";
            case "RIBBONSOURCE","RIBBONSSUPPLIEDBY"->"RIBBON_SOURCE";case "HOOKSOURCE","HOOKSSUPPLIEDBY"->"HOOK_SOURCE";
            case "MEDALIMAGE","IMAGE","SAMPLEIMAGE","DESIGNIMAGE"->"IMAGE";default->"";
        };
    }
    private static String text(Cell cell){return cell==null?"":new DataFormatter(Locale.ROOT).formatCellValue(cell);}
    private static String sha(byte[] bytes){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(Exception e){throw new IllegalStateException(e);}}
    private static void zipBudget(byte[] bytes){try(var zip=new ZipInputStream(new ByteArrayInputStream(bytes))){int entries=0;long total=0;byte[] buffer=new byte[8192];while(zip.getNextEntry()!=null){if(++entries>500)throw new IllegalArgumentException("Workbook ZIP contains too many parts");int count;while((count=zip.read(buffer))!=-1){total+=count;if(total>40L*1024*1024)throw new IllegalArgumentException("Expanded workbook exceeds 40 MB");}}if(entries==0)throw new IllegalArgumentException("Upload an .xlsx workbook");}catch(IOException e){throw new IllegalArgumentException("Invalid workbook ZIP",e);}}
}
