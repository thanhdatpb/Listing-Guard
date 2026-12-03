package com.thanhdatpb.listingguard.api.workspace.asset;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;

/** Images made in memory for the tests of the image store: nothing is read from a file and no picture is a real person's or a real design. */
final class TestImages {

    private TestImages() {
    }

    static byte[] png(int width, int height) {
        return encode(width, height, "png", BufferedImage.TYPE_INT_ARGB);
    }

    static byte[] jpeg(int width, int height) {
        return encode(width, height, "jpg", BufferedImage.TYPE_INT_RGB);
    }

    private static byte[] encode(int width, int height, String format, int type) {
        BufferedImage image = new BufferedImage(width, height, type);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, new Color((x * 7) & 255, (y * 5) & 255, (x + y) & 255).getRGB());
            }
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (!ImageIO.write(image, format, out)) {
                throw new IllegalStateException("no writer for " + format);
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The same PNG with another width and height written in its header (and a fitting CRC): a few bytes that claim a huge picture. */
    static byte[] pngClaiming(byte[] png, int width, int height) {
        byte[] copy = png.clone();
        ByteBuffer.wrap(copy, 16, 8).order(ByteOrder.BIG_ENDIAN).putInt(width).putInt(height);
        CRC32 crc = new CRC32();
        crc.update(copy, 12, 17);
        ByteBuffer.wrap(copy, 29, 4).order(ByteOrder.BIG_ENDIAN).putInt((int) crc.getValue());
        return copy;
    }

    /** A lossless WebP container (RIFF, one VP8L chunk) with a header that says {@code width} x {@code height}; its pixel data is not real. */
    static byte[] webp(int width, int height) {
        ByteBuffer chunk = ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN);
        chunk.put((byte) 0x2F).putInt((width - 1) | ((height - 1) << 14));
        return riff(chunkOf("VP8L", chunk.array()));
    }

    /** An extended WebP (VP8X, then a VP8L chunk); {@code flags} bit 0x02 is the animation flag. */
    static byte[] webpExtended(int width, int height, int flags) {
        ByteBuffer x = ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN);
        x.put((byte) flags).put((byte) 0).put((byte) 0).put((byte) 0);
        x.put((byte) ((width - 1) & 255)).put((byte) (((width - 1) >> 8) & 255)).put((byte) (((width - 1) >> 16) & 255));
        x.put((byte) ((height - 1) & 255)).put((byte) (((height - 1) >> 8) & 255)).put((byte) (((height - 1) >> 16) & 255));
        ByteBuffer l = ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN);
        l.put((byte) 0x2F).putInt((width - 1) | ((height - 1) << 14));
        return riff(concat(chunkOf("VP8X", x.array()), chunkOf("VP8L", l.array())));
    }

    static byte[] riff(byte[] chunks) {
        ByteBuffer out = ByteBuffer.allocate(12 + chunks.length).order(ByteOrder.LITTLE_ENDIAN);
        out.put("RIFF".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt(4 + chunks.length).put("WEBP".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        out.put(chunks);
        return out.array();
    }

    static byte[] chunkOf(String id, byte[] data) {
        int padded = data.length + (data.length % 2);
        ByteBuffer out = ByteBuffer.allocate(8 + padded).order(ByteOrder.LITTLE_ENDIAN);
        out.put(id.getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt(data.length).put(data);
        return out.array();
    }

    static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
