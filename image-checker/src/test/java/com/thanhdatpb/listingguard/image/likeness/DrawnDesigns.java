package com.thanhdatpb.listingguard.image.likeness;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.function.IntUnaryOperator;
import java.util.function.UnaryOperator;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/** Invented designs drawn from a number (lines of made-up letters, shapes, a printed panel in a scene) and the copies people make of a design. No font, no file. */
final class DrawnDesigns {

    private DrawnDesigns() {
    }

    /** Every third design is transparent, every fourth of the others lies on a panel in a scene, like a mock-up. */
    static BufferedImage design(int seed) {
        Random random = new Random(7919L * seed + 13);
        boolean transparent = seed % 3 == 0;
        boolean scene = !transparent && seed % 4 == 1;
        int width = 800 + random.nextInt(4) * 200;
        int height = 800 + random.nextInt(5) * 200;
        BufferedImage image = new BufferedImage(width, height, transparent ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        boolean dark = !scene && random.nextInt(4) == 0;
        if (scene) {
            g.setPaint(new GradientPaint(0, 0, some(random, 140, 100), width * random.nextFloat(), height, some(random, 60, 120)));
            g.fillRect(0, 0, width, height);
            g.setColor(new Color(235, 235, 230));
            g.fillRoundRect(width / 6, height / 8, width * 2 / 3, height * 3 / 4, 60, 60);
        } else if (!transparent) {
            g.setColor(dark ? some(random, 15, 35) : random.nextInt(3) == 0 ? some(random, 220, 35) : Color.WHITE);
            g.fillRect(0, 0, width, height);
        }
        double inset = scene ? 0.22 : 0.1;
        double left = width * inset;
        double across = width * (1 - 2 * inset);
        double top = height * (inset + random.nextDouble() * 0.06);
        double bottom = height * (1 - inset - random.nextDouble() * 0.06);
        int kind = random.nextInt(3);
        if (kind != 0) {
            double limit = kind == 1 ? top + (bottom - top) * 0.55 : bottom;
            int shapes = kind == 1 ? 1 + random.nextInt(3) : 3 + random.nextInt(6);
            for (int i = 0; i < shapes; i++) {
                double size = across * (0.15 + random.nextDouble() * 0.35);
                double x = left + random.nextDouble() * (across - size);
                double y = top + random.nextDouble() * Math.max(1, limit - top - size);
                g.setColor(some(random, 0, 230));
                shape(g, random, x, y, size);
            }
            top = limit + height * 0.02;
        }
        g.setColor(dark ? some(random, 200, 55) : some(random, 0, 120));
        int lines = kind == 2 ? 0 : 1 + random.nextInt(4);
        for (int line = 0; line < lines; line++) {
            letters(g, random, left, top + line * (bottom - top) / lines, across, (bottom - top) / lines * 0.75, 3 + random.nextInt(12));
        }
        g.dispose();
        return image;
    }

    private static Color some(Random random, int from, int range) {
        return new Color(from + random.nextInt(range + 1), from + random.nextInt(range + 1), from + random.nextInt(range + 1));
    }

    private static void shape(Graphics2D g, Random random, double x, double y, double size) {
        switch (random.nextInt(4)) {
            case 0 -> g.fill(new Ellipse2D.Double(x, y, size, size));
            case 1 -> g.fill(new Rectangle2D.Double(x, y, size, size * 0.7));
            case 2 -> {
                g.setStroke(new BasicStroke((float) (size * 0.08)));
                g.draw(new Ellipse2D.Double(x, y, size, size));
            }
            default -> {
                Path2D star = new Path2D.Double();
                int points = 3 + random.nextInt(5);
                for (int i = 0; i < 2 * points; i++) {
                    double angle = Math.PI * i / points;
                    double reach = (i % 2 == 0 ? 0.5 : 0.22) * size;
                    double px = x + size / 2 + reach * Math.sin(angle);
                    double py = y + size / 2 - reach * Math.cos(angle);
                    if (i == 0) {
                        star.moveTo(px, py);
                    } else {
                        star.lineTo(px, py);
                    }
                }
                star.closePath();
                g.fill(star);
            }
        }
    }

    /** One line of made-up letters: each of 26 letters is always the same few strokes; every sixth place or so is a space, never the first. */
    private static void letters(Graphics2D g, Random random, double x, double y, double width, double height, int count) {
        double cell = Math.min(width / count, height * 0.9);
        double from = x + (width - cell * count) / 2;
        g.setStroke(new BasicStroke((float) (cell * (0.08 + random.nextDouble() * 0.12)), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (int i = 0; i < count; i++) {
            if (i > 0 && random.nextInt(6) == 0) {
                continue;
            }
            Random letter = new Random(101L * random.nextInt(26) + 7);
            int strokes = 2 + letter.nextInt(3);
            for (int s = 0; s < strokes; s++) {
                g.draw(new Line2D.Double(from + cell * (i + 0.15 + 0.3 * letter.nextInt(3)), y + height * (0.05 + 0.45 * letter.nextInt(3)),
                        from + cell * (i + 0.15 + 0.3 * letter.nextInt(3)), y + height * (0.05 + 0.45 * letter.nextInt(3))));
            }
        }
    }

    /** The copies, by what was done; those of a transparent design only where the design is transparent. */
    static Map<String, UnaryOperator<BufferedImage>> copies(BufferedImage design) {
        Map<String, UnaryOperator<BufferedImage>> copies = new LinkedHashMap<>();
        copies.put("resized to 50%", image -> scaled(image, 0.5));
        copies.put("resized to 20%", image -> scaled(image, 0.2));
        copies.put("saved as JPEG, quality 0.5", image -> jpeg(image, 0.5f));
        copies.put("resized to 40%, JPEG, quality 0.2", image -> jpeg(scaled(image, 0.4), 0.2f));
        copies.put("other hue", image -> recoloured(image, DrawnDesigns::otherHue));
        copies.put("one tint for all colours", image -> recoloured(image, DrawnDesigns::tinted));
        copies.put("light and dark swapped", image -> recoloured(image, pixel -> pixel & 0xff000000 | ~pixel & 0xffffff));
        copies.put("cropped by 5% at two sides", image -> cropped(image, 0.05, 0));
        copies.put("cropped by 5% at every side", image -> cropped(image, 0.05, 0.05));
        copies.put("mirrored", DrawnDesigns::mirrored);
        if (design.getColorModel().hasAlpha()) {
            copies.put("transparent, saved on white", image -> flat(image, Color.WHITE));
        }
        return copies;
    }

    static byte[] png(BufferedImage image) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static BufferedImage scaled(BufferedImage image, double by) {
        BufferedImage out = new BufferedImage((int) (image.getWidth() * by), (int) (image.getHeight() * by), image.getType());
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(image, 0, 0, out.getWidth(), out.getHeight(), null);
        g.dispose();
        return out;
    }

    private static BufferedImage flat(BufferedImage image, Color under) {
        BufferedImage out = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(image, 0, 0, under, null);
        g.dispose();
        return out;
    }

    static byte[] jpegBytes(BufferedImage image, float quality) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (MemoryCacheImageOutputStream stream = new MemoryCacheImageOutputStream(out)) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.setOutput(stream);
            writer.write(null, new IIOImage(flat(image, Color.WHITE), null, null), param);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }

    private static BufferedImage jpeg(BufferedImage image, float quality) {
        try {
            return ImageIO.read(new ByteArrayInputStream(jpegBytes(image, quality)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static BufferedImage recoloured(BufferedImage image, IntUnaryOperator change) {
        BufferedImage out = new BufferedImage(image.getWidth(), image.getHeight(), image.getType());
        int[] pixels = image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = change.applyAsInt(pixels[i]);
        }
        out.setRGB(0, 0, image.getWidth(), image.getHeight(), pixels, 0, image.getWidth());
        return out;
    }

    private static int otherHue(int pixel) {
        float[] hsb = Color.RGBtoHSB(pixel >> 16 & 255, pixel >> 8 & 255, pixel & 255, null);
        return pixel & 0xff000000 | Color.HSBtoRGB(hsb[0] + 0.33f, hsb[1], hsb[2]) & 0xffffff;
    }

    private static int tinted(int pixel) {
        double light = (0.299 * (pixel >> 16 & 255) + 0.587 * (pixel >> 8 & 255) + 0.114 * (pixel & 255)) / 255;
        return pixel & 0xff000000 | (int) (30 + light * 225) << 16 | (int) (60 + light * 180) << 8 | (int) (110 + light * 100);
    }

    /** Cuts {@code first} of the width and height at the left and the top and {@code last} at the right and the bottom. */
    private static BufferedImage cropped(BufferedImage image, double first, double last) {
        int x = (int) (image.getWidth() * first);
        int y = (int) (image.getHeight() * first);
        return image.getSubimage(x, y, (int) (image.getWidth() * (1 - last)) - x, (int) (image.getHeight() * (1 - last)) - y);
    }

    private static BufferedImage mirrored(BufferedImage image) {
        BufferedImage out = new BufferedImage(image.getWidth(), image.getHeight(), image.getType());
        Graphics2D g = out.createGraphics();
        g.drawImage(image, image.getWidth(), 0, -image.getWidth(), image.getHeight(), null);
        g.dispose();
        return out;
    }
}
