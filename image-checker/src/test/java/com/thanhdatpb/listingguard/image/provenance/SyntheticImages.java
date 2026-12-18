package com.thanhdatpb.listingguard.image.provenance;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;
import javax.imageio.ImageIO;

/** Pictures built in memory: a tiny JPEG, PNG or WebP container with the metadata a test asks for. No real image is used. */
final class SyntheticImages {

    static final String TRAINED = "http://cv.iptc.org/newscodes/digitalsourcetype/trainedAlgorithmicMedia";

    private SyntheticImages() {
    }

    static String xmp(String sourceType, String... keywords) {
        StringBuilder items = new StringBuilder();
        for (String keyword : keywords) {
            items.append("<rdf:li>").append(keyword).append("</rdf:li>");
        }
        return "<?xpacket begin=\"\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?><x:xmpmeta xmlns:x=\"adobe:ns:meta/\">"
                + "<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\"><rdf:Description rdf:about=\"\" "
                + "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:Iptc4xmpExt=\"http://iptc.org/std/Iptc4xmpExt/2008-02-29/\">"
                + (sourceType == null ? "" : "<Iptc4xmpExt:DigitalSourceType>" + sourceType + "</Iptc4xmpExt:DigitalSourceType>")
                + (keywords.length == 0 ? "" : "<dc:subject><rdf:Bag>" + items + "</rdf:Bag></dc:subject>")
                + "</rdf:Description></rdf:RDF></x:xmpmeta><?xpacket end=\"w\"?>";
    }

    private static byte[] base(String format) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), format, out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static byte[] jpeg(byte[]... segments) {
        byte[] plain = base("jpg");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(plain, 0, 2);
        for (byte[] segment : segments) {
            out.writeBytes(segment);
        }
        out.write(plain, 2, plain.length - 2);
        return out.toByteArray();
    }

    static byte[] app(int marker, byte[] payload) {
        return ByteBuffer.allocate(payload.length + 4).put((byte) 0xff).put((byte) marker).putShort((short) (payload.length + 2)).put(payload).array();
    }

    static byte[] xmpSegment(String xmp) {
        return app(0xe1, join(utf8("http://ns.adobe.com/xap/1.0/\0"), utf8(xmp)));
    }

    static byte[] extendedSegment(byte[] portion, int fullLength, int offset) {
        return app(0xe1, join(utf8("http://ns.adobe.com/xmp/extension/\0"), utf8("0123456789ABCDEF0123456789ABCDEF"),
                ByteBuffer.allocate(8).putInt(fullLength).putInt(offset).array(), portion));
    }

    static byte[] png(byte[]... chunks) {
        byte[] plain = base("png");
        // after the signature (8) and IHDR (25)
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(plain, 0, 33);
        for (byte[] chunk : chunks) {
            out.writeBytes(chunk);
        }
        out.write(plain, 33, plain.length - 33);
        return out.toByteArray();
    }

    static byte[] chunk(String type, byte[] data) {
        byte[] body = join(utf8(type), data);
        CRC32 crc = new CRC32();
        crc.update(body);
        return ByteBuffer.allocate(body.length + 8).putInt(data.length).put(body).putInt((int) crc.getValue()).array();
    }

    static byte[] xmpChunk(String xmp, boolean compressed) {
        byte[] text = utf8(xmp);
        if (compressed) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (DeflaterOutputStream deflate = new DeflaterOutputStream(out)) {
                deflate.write(text);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            text = out.toByteArray();
        }
        return chunk("iTXt", join(utf8("XML:com.adobe.xmp\0"), new byte[] {(byte) (compressed ? 1 : 0), 0, 0, 0}, text));
    }

    static byte[] webp(byte[]... chunks) {
        byte[] body = join(utf8("WEBP"), join(chunks));
        return join(utf8("RIFF"), ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(body.length).array(), body);
    }

    static byte[] riff(String type, byte[] data) {
        return join(utf8(type), ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(data.length).array(), data, new byte[data.length & 1]);
    }

    static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    static byte[] join(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }
}
