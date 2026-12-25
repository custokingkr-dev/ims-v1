package com.custoking.ims.schoolcoreservice.catalog.domain;

import com.lowagie.text.Font;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.FontSelector;
import com.lowagie.text.pdf.LayoutProcessor;
import java.util.List;

/** Embedded, pinned OFL fonts: exports never depend on host-installed fonts or runtime network access. */
final class OrderExportFonts {
    private OrderExportFonts() { }
    private static final class Fonts {
        private static final List<BaseFont> FACES=loadFaces();
        private static List<BaseFont> loadFaces() {
            // Registered export faces use Java's shaping engine; built-in report fonts remain unregistered.
            LayoutProcessor.enableKernLiga();
            return List.of("NotoSans","NotoSansDevanagari","NotoSansTelugu","NotoSansTamil",
                "NotoSansKannada","NotoSansMalayalam","NotoSansBengali","NotoSansGujarati","NotoSansGurmukhi","NotoSansOriya")
                .stream().map(OrderExportFonts::load).toList();
        }
    }
    private static BaseFont load(String name) {
        String file=name+"-Regular.ttf";
        try(var input=OrderExportFonts.class.getResourceAsStream("/fonts/order-details/"+file)) {
            if(input==null)throw new IllegalStateException("Order export font is unavailable");
            return BaseFont.createFont(OrderExportFonts.class.getResource("/fonts/order-details/"+file).toExternalForm(),BaseFont.IDENTITY_H,BaseFont.EMBEDDED,false,input.readAllBytes(),null);
        }catch(java.io.IOException|com.lowagie.text.DocumentException error){throw new IllegalStateException("Order export font is unavailable",error);}
    }
    static Phrase text(String text,float size,int style) {
        // FontSelector otherwise silently discards unsupported characters; refuse a misleading PDF.
        if(text.codePoints().anyMatch(code->!Character.isWhitespace(code)&&Fonts.FACES.stream().noneMatch(font->font.charExists(code))))
            throw new IllegalArgumentException("PDF cannot display a character in this order. Contact support for help with this text.");
        var selector=new FontSelector();for(var face:Fonts.FACES)selector.addFont(new Font(face,size,style));
        return selector.process(text);
    }

    /** Whole cells keep original semantic text even when shaping combines several characters into one glyph. */
    static com.lowagie.text.pdf.PdfPCell cell(String original,com.lowagie.text.Phrase phrase,float width,float size) throws com.lowagie.text.DocumentException {
        return cell(original,phrase,width,size,com.lowagie.text.Element.ALIGN_LEFT);
    }

    /** As above, with the text aligned within the cell (money columns align right). */
    static com.lowagie.text.pdf.PdfPCell cell(String original,com.lowagie.text.Phrase phrase,float width,float size,int alignment) throws com.lowagie.text.DocumentException {
        float leading=size*1.3f,padding=4;
        var measure=new com.lowagie.text.pdf.ColumnText(null);measure.addText(phrase);
        measure.setSimpleColumn(0,-100000,width-2*padding,0);measure.setLeading(leading);measure.go(true);
        float height=(float)Math.ceil(-measure.getYLine()+2*padding);
        if(height>com.lowagie.text.PageSize.A4.getHeight()-144)
            throw new IllegalArgumentException("A saved field is too large for the PDF page. Contact support to export this order.");
        var cell=new com.lowagie.text.pdf.PdfPCell();cell.setPadding(padding);cell.setFixedHeight(height);
        cell.setCellEvent((saved,position,canvases)->{
            var canvas=canvases[com.lowagie.text.pdf.PdfPTable.TEXTCANVAS];
            var properties=new com.lowagie.text.pdf.PdfDictionary();properties.put(new com.lowagie.text.pdf.PdfName("ActualText"),new com.lowagie.text.pdf.PdfString(original,com.lowagie.text.pdf.PdfObject.TEXT_UNICODE));
            canvas.beginMarkedContentSequence(com.lowagie.text.pdf.PdfName.SPAN,properties,true);
            try {
                var column=new com.lowagie.text.pdf.ColumnText(canvas);column.addText(phrase);column.setLeading(leading);column.setAlignment(alignment);
                column.setSimpleColumn(position.getLeft()+padding,position.getBottom()+padding,position.getRight()-padding,position.getTop()-padding);
                column.go();
            } catch(com.lowagie.text.DocumentException invalid){throw new IllegalStateException("Order field could not be rendered",invalid);}
            finally {canvas.endMarkedContentSequence();}
        });
        return cell;
    }
}
