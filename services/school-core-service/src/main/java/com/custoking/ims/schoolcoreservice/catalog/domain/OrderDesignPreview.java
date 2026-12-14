package com.custoking.ims.schoolcoreservice.catalog.domain;

import net.coobird.thumbnailator.Thumbnails;
import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

/** Bounded, aspect-preserving raster copies. Never interprets document links, PDFs or CDR files. */
public final class OrderDesignPreview {
    private OrderDesignPreview() { }
    public record Preview(byte[] bytes, String note) {
        public static Preview unavailable() { return new Preview(null, "Preview unavailable. Open the original file using the link."); }
    }

    /** Caller admits decoder work through the shared media budget, after releasing SQL connections. */
    public static Preview render(byte[] source) {
        if (source == null || source.length == 0 || source.length > 25 * 1024 * 1024) return Preview.unavailable();
        try (var input = ImageIO.createImageInputStream(new ByteArrayInputStream(source))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return Preview.unavailable();
            var reader = readers.next();
            BufferedImage scaled;
            boolean jpeg;
            try {
                reader.setInput(input, true, true);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width < 1 || height < 1 || (long) width * height > 40_000_000L) return Preview.unavailable();
                jpeg = reader.getFormatName().equalsIgnoreCase("JPEG") || reader.getFormatName().equalsIgnoreCase("JPG");
                if (jpeg) {
                    // Thumbnailator's installed EXIF support matches the portal's browser orientation.
                    var oriented = Thumbnails.of(new ByteArrayInputStream(source)).useExifOrientation(true).scale(1).asBufferedImage();
                    scaled = Thumbnails.of(oriented).size(Math.min(1600, oriented.getWidth()), Math.min(1200, oriented.getHeight())).asBufferedImage();
                } else {
                    var parameter = reader.getDefaultReadParam();
                    int sample = Math.max(1, Math.min(width / 1600, height / 1200));
                    parameter.setSourceSubsampling(sample, sample, 0, 0);
                    var decoded = reader.read(0, parameter);
                    if (decoded == null) return Preview.unavailable();
                    scaled = Thumbnails.of(decoded).size(Math.min(1600, decoded.getWidth()), Math.min(1200, decoded.getHeight())).asBufferedImage();
                }
            } finally { reader.dispose(); }
            var white = new BufferedImage(scaled.getWidth(), scaled.getHeight(), BufferedImage.TYPE_INT_RGB);
            var graphics = white.createGraphics();
            try { graphics.setColor(Color.WHITE); graphics.fillRect(0, 0, white.getWidth(), white.getHeight()); graphics.drawImage(scaled, 0, 0, null); }
            finally { graphics.dispose(); }
            var output = new ByteArrayOutputStream();
            if (!ImageIO.write(white, jpeg ? "jpeg" : "png", output)) return Preview.unavailable();
            return new Preview(output.toByteArray(), null);
        } catch (java.io.IOException | IllegalArgumentException invalid) { return Preview.unavailable(); }
    }
}
