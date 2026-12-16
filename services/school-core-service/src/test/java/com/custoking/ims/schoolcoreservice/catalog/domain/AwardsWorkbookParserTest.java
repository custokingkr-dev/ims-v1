package com.custoking.ims.schoolcoreservice.catalog.domain;
import org.junit.jupiter.api.Test;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import java.io.ByteArrayOutputStream;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AwardsWorkbookParserTest {
    private byte[] workbook(String[][] rows)throws Exception{
        try(var w=new XSSFWorkbook();var out=new ByteArrayOutputStream()){
            var sheet=w.createSheet("Order");for(int r=0;r<rows.length;r++){var row=sheet.createRow(r);for(int c=0;c<rows[r].length;c++)row.createCell(c).setCellValue(rows[r][c]);}
            w.write(out);return out.toByteArray();
        }
    }
    @Test void trophyHeaderWhitespaceAndSeparateAwardsSurvive()throws Exception{
        var bytes=workbook(new String[][]{{"CATEGORY","TOPHY CODE ","QUANTITY","ONLY STICKER NEEDED"},{"First\nPrize","9256- A","2","YES"},{"Second","9256-A","3","NO"}});
        var p=new AwardsWorkbookParser().parse(bytes,"order.xlsx",AwardsFormRulesTest.definition("TROPHIES"));
        assertTrue(p.errors().isEmpty(),p.errors().toString());assertEquals(2,p.lines().size());
        assertEquals("T_9256_A",p.lines().getFirst().selections().get("VARIANT"));
        assertEquals("First\nPrize",p.lines().getFirst().selections().get("AWARD_TEXT"));
        assertNotEquals(p.lines().get(0).lineKey(),p.lines().get(1).lineKey());
        assertEquals(p.lines().get(0).lineKey(),new AwardsWorkbookParser().parse(bytes,"order.xlsx",AwardsFormRulesTest.definition("TROPHIES")).lines().getFirst().lineKey());
    }
    @Test void tieClassDoesNotInventLengthAndBlankMedalFormCreatesNoLines()throws Exception{
        var tie=new AwardsWorkbookParser().parse(workbook(new String[][]{{"TIE TYPE","CATEGORY","QUANTITY"},{"Readymade Tie","Class 1-5 (Small)","120"}}),"tie.xlsx",AwardsFormRulesTest.definition("TIES"));
        assertEquals(1,tie.lines().size());assertFalse(tie.lines().getFirst().errors().isEmpty());assertFalse(tie.lines().getFirst().selections().containsKey("LENGTH"));
        var medal=new AwardsWorkbookParser().parse(workbook(new String[][]{{"MEDALS"},{"QUANTITY OF GOLD",""},{"QUANTITY OF SILVER",""},{"ONLY STICKERS NEEDED FOR GOLD","YES/NO"}}),"form.xlsx",AwardsFormRulesTest.definition("MEDALS"));
        assertTrue(medal.lines().isEmpty());assertTrue(medal.errors().stream().anyMatch(e->e.contains("template")));
    }
}
