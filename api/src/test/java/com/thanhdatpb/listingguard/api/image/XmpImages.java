package com.thanhdatpb.listingguard.api.image;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;

/** A tiny drawn JPEG with an XMP packet: keywords and a DigitalSourceType. Synthetic only. */
public final class XmpImages {

    private XmpImages() {
    }

    public static byte[] jpeg(int shade, String sourceType, String... keywords) {
        StringBuilder items = new StringBuilder();
        for (String keyword : keywords) {
            items.append("<rdf:li>").append(keyword).append("</rdf:li>");
        }
        String xmp = "http://ns.adobe.com/xap/1.0/\0<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">"
                + "<rdf:Description rdf:about=\"\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:Iptc4xmpExt=\"http://iptc.org/std/Iptc4xmpExt/2008-02-29/\">"
                + (sourceType == null ? "" : "<Iptc4xmpExt:DigitalSourceType>" + sourceType + "</Iptc4xmpExt:DigitalSourceType>")
                + (keywords.length == 0 ? "" : "<dc:subject><rdf:Bag>" + items + "</rdf:Bag></dc:subject>")
                + "</rdf:Description></rdf:RDF></x:xmpmeta>";
        byte[] payload = xmp.getBytes(StandardCharsets.UTF_8);
        BufferedImage image = new BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 40; x++) {
            image.setRGB(x, 0, shade * 0x010101);
        }
        try {
            ByteArrayOutputStream plain = new ByteArrayOutputStream();
            ImageIO.write(image, "jpg", plain);
            byte[] jpeg = plain.toByteArray();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(jpeg, 0, 2);
            out.writeBytes(ByteBuffer.allocate(4).put((byte) 0xff).put((byte) 0xe1).putShort((short) (payload.length + 2)).array());
            out.writeBytes(payload);
            out.write(jpeg, 2, jpeg.length - 2);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
