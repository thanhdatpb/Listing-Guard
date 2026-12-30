package com.thanhdatpb.listingguard.api.workspace.audit;

import com.thanhdatpb.listingguard.image.ocr.OcrReading;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

/** Pictures drawn here and readings made up here, for the tests of the text on pictures (ADR-104). */
final class ImageTextFixtures {

    private ImageTextFixtures() {
    }

    static String folder() {
        try {
            return Files.createTempDirectory("lg-image-text").toString();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static byte[] picture(Color color) {
        BufferedImage image = new BufferedImage(60, 40, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(color);
        graphics.fillRect(0, 0, 60, 40);
        graphics.dispose();
        return png(image);
    }

    static byte[] lightPrint() {
        BufferedImage image = new BufferedImage(240, 80, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.WHITE);
        graphics.setFont(new java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.BOLD, 28));
        graphics.drawString("MOONLIT OTTER", 10, 45);
        graphics.dispose();
        return png(image);
    }

    private static byte[] png(BufferedImage image) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static OcrReading reading(String... lines) {
        List<OcrReading.Line> read = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) {
            read.add(new OcrReading.Line(lines[i], 0.98, 0, i * 20, 100, i * 20 + 10));
        }
        return new OcrReading(lines.length == 0 ? OcrReading.Status.EMPTY : OcrReading.Status.DONE, "fake", read, false);
    }
}
