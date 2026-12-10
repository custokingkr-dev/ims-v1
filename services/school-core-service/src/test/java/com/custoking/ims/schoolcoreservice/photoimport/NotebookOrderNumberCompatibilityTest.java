package com.custoking.ims.schoolcoreservice.photoimport;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayOutputStream;
import static org.assertj.core.api.Assertions.*;

class NotebookOrderNumberCompatibilityTest {
    private final NotebookOrderWorkbookParser parser = new NotebookOrderWorkbookParser();

    @Test void aHistoricalWorkbookStillNamesTheCompactOpenOrder() throws Exception {
        assertThat(parser.parse(workbook("NB-DPS_GUR-26-11-13-0042"), "order.xlsx", "CK-42", "NB-DPS_GUR-2611130042").total()).isEqualTo(10);
        assertThat(parser.parse(workbook("NB-DPS_GUR-2611130042"), "order.xlsx", "CK-42", "NB-DPS_GUR-26-11-13-0042").orderId()).isEqualTo("CK-42");
    }

    @Test void twoSpellingsOfTheSameNumberAreNotConflictingOrderIdentifiers() throws Exception {
        assertThat(parser.parse(workbook("NB-DPS_GUR-26-11-13-0042", "NB-DPS_GUR-2611130042"), "order.xlsx", "CK-42", "NB-DPS_GUR-2611130042").total()).isEqualTo(10);
        assertThatThrownBy(() -> parser.parse(workbook("NB-DPS_GUR-26-11-13-0042", "NB-DPS_GUR-2611130043"), "order.xlsx", "CK-42", "NB-DPS_GUR-2611130042"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> parser.parse(workbook("NB-DPS_GUR-2602300042"), "order.xlsx", "CK-42", "NB-DPS_GUR-2611130042"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(parser.parse(workbook("CK-42"), "order.xlsx", "CK-42", "NB-DPS_GUR-2611130042").total()).isEqualTo(10);
    }

    private byte[] workbook(String... identifiers) throws Exception {
        try (var book = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            var sheet = book.createSheet("Order");
            for (int i = 0; i < identifiers.length; i++) {
                var row = sheet.createRow(i);
                row.createCell(0).setCellValue("Order Number");
                row.createCell(1).setCellValue(identifiers[i]);
            }
            var header = sheet.createRow(4);
            header.createCell(0).setCellValue("Notebook Type"); header.createCell(1).setCellValue("Qty");
            var line = sheet.createRow(5);
            line.createCell(0).setCellValue("Long"); line.createCell(1).setCellValue(10);
            book.write(out); return out.toByteArray();
        }
    }
}
