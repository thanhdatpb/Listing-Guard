package com.thanhdatpb.listingguard.image;

import com.thanhdatpb.listingguard.image.upload.UploadedImage;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Optional;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/**
 * A small copy of a kept picture, for a list that shows many of them (ADR-123): upright as a person sees it, a PNG where the picture is see-through and a JPEG
 * otherwise. The picture is read at about twice the wanted size, so one of 25 megapixels needs little memory. Nothing is written to disk here.
 */
public final class SmallPicture {

    private SmallPicture() {
    }

    /** The copy, at most {@code side} pixels on its longer side and never larger than the picture; empty when the bytes cannot be decoded. */
    public static Optional<byte[]> of(byte[] picture, int side) {
        Optional<UploadedImage> found = UploadedImage.inspect(picture);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        try {
            BufferedImage small = scaled(decode(picture, side), side);
            int orientation = found.get().mime().equals("image/jpeg") ? ExifOrientation.read(picture) : 1;
            return Optional.of(write(orientation > 1 && orientation <= 8 ? ImageDecoder.orient(small, orientation) : small));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    /** The type of a copy made here, told from its first bytes. */
    public static String mime(byte[] small) {
        return small.length > 1 && (small[0] & 255) == 0x89 && small[1] == 'P' ? "image/png" : "image/jpeg";
    }

    private static BufferedImage decode(byte[] picture, int side) throws IOException {
        try (ImageInputStream stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(picture))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) {
                throw new IOException("no reader");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                int step = Math.max(1, Math.max(reader.getWidth(0), reader.getHeight(0)) / (2 * side));
                ImageReadParam every = reader.getDefaultReadParam();
                every.setSourceSubsampling(step, step, 0, 0);
                return reader.read(0, every);
            } finally {
                reader.dispose();
            }
        }
    }

    /** Halved while that is still larger than wanted, then drawn at the wanted size: every pixel counts, so thin letters do not break up. */
    private static BufferedImage scaled(BufferedImage read, int side) {
        double ratio = Math.min(1, (double) side / Math.max(read.getWidth(), read.getHeight()));
        int width = Math.max(1, (int) Math.round(read.getWidth() * ratio));
        int height = Math.max(1, (int) Math.round(read.getHeight() * ratio));
        BufferedImage image = read;
        while (image.getWidth() / 2 >= width && image.getHeight() / 2 >= height && image.getWidth() > width) {
            image = drawn(image, image.getWidth() / 2, image.getHeight() / 2);
        }
        return drawn(image, width, height);
    }

    private static BufferedImage drawn(BufferedImage image, int width, int height) {
        BufferedImage out = new BufferedImage(width, height, image.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = out.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(image, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return out;
    }

    private static byte[] write(BufferedImage image) throws IOException {
        boolean clear = seeThrough(image);
        BufferedImage kept = image;
        if (!clear && image.getColorModel().hasAlpha()) {
            kept = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
            kept.setRGB(0, 0, image.getWidth(), image.getHeight(), image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth()), 0,
                    image.getWidth());
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
            if (!ImageIO.write(kept, clear ? "png" : "jpg", out)) {
                throw new IOException("no writer");
            }
        }
        return bytes.toByteArray();
    }

    private static boolean seeThrough(BufferedImage image) {
        if (!image.getColorModel().hasAlpha()) {
            return false;
        }
        for (int pixel : image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth())) {
            if (pixel >>> 24 < 255) {
                return true;
            }
        }
        return false;
    }
}
