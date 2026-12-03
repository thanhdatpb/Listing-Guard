package com.thanhdatpb.listingguard.image.upload;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Locale;
import java.util.Optional;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;

/**
 * What an uploaded picture is, told from its content and its header (ADR-008, ADR-081 §1.4): a JPEG or PNG of at most
 * {@link #MAX_BYTES} and {@link #MAX_PIXELS}. No pixel is decoded and nothing is written to disk, so a huge picture is
 * refused before it costs memory.
 */
public record UploadedImage(String mime, String extension, int width, int height) {

    public static final int MAX_BYTES = 10 * 1024 * 1024;
    public static final long MAX_PIXELS = 25_000_000L;

    /** @return empty when the bytes are not an acceptable picture */
    public static Optional<UploadedImage> inspect(byte[] image) {
        if (image == null || image.length == 0 || image.length > MAX_BYTES) {
            return Optional.empty();
        }
        try (ImageInputStream stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(image))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) {
                return Optional.empty();
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                String format = reader.getFormatName().toUpperCase(Locale.ROOT);
                boolean png = format.equals("PNG");
                if (!png && !format.equals("JPEG")) {
                    return Optional.empty();
                }
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || (long) width * height > MAX_PIXELS) {
                    return Optional.empty();
                }
                return Optional.of(new UploadedImage(png ? "image/png" : "image/jpeg", png ? "png" : "jpg", width, height));
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }
}
