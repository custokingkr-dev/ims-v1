package com.custoking.ims.schoolcoreservice.catalog.domain;

import org.junit.jupiter.api.Test;
import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import static org.assertj.core.api.Assertions.*;

class OrderDesignPreviewTest {
    @Test void transparentArtworkKeepsAspectAndWhiteBackgroundWithoutUpscaling() throws Exception {
        var source = new BufferedImage(400,200,BufferedImage.TYPE_INT_ARGB);
        source.setRGB(200,100,Color.RED.getRGB());
        var output = new ByteArrayOutputStream(); ImageIO.write(source,"png",output);
        var result = OrderDesignPreview.render(output.toByteArray());
        assertThat(result.note()).isNull(); var image = ImageIO.read(new ByteArrayInputStream(result.bytes()));
        assertThat(image.getWidth()).isEqualTo(400); assertThat(image.getHeight()).isEqualTo(200);
        assertThat(image.getRGB(0,0)).isEqualTo(Color.WHITE.getRGB());
        assertThat(image.getRGB(200,100)).isEqualTo(Color.RED.getRGB());
    }
    @Test void largeArtworkFitsBoundsWithoutCropping() throws Exception {
        var source = new BufferedImage(2400,800,BufferedImage.TYPE_INT_RGB);
        var output = new ByteArrayOutputStream(); ImageIO.write(source,"png",output);
        var result = OrderDesignPreview.render(output.toByteArray());
        var image = ImageIO.read(new ByteArrayInputStream(result.bytes()));
        assertThat(image.getWidth()).isLessThanOrEqualTo(1600); assertThat(image.getHeight()).isLessThanOrEqualTo(1200);
        assertThat((double)image.getWidth()/image.getHeight()).isCloseTo(3,within(0.01));
    }
    @Test void webpIsConvertedToAPdfCompatibleRaster() throws Exception {
        var original = java.util.Base64.getDecoder().decode("UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEADsD+JaQAA3AAAAAA");
        var result = OrderDesignPreview.render(original);
        assertThat(result.note()).isNull(); assertThat(ImageIO.read(new ByteArrayInputStream(result.bytes()))).isNotNull();
    }
    @Test void malformedAndOversizedInputIsExplicitlyUnavailable() {
        assertThat(OrderDesignPreview.render("not an image".getBytes()).bytes()).isNull();
        assertThat(OrderDesignPreview.render(new byte[25*1024*1024+1]).note()).contains("Preview unavailable");
    }
}
