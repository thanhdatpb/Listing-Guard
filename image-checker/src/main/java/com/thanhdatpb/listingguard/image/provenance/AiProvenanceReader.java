package com.thanhdatpb.listingguard.image.provenance;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.Inflater;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * Reads XMP and notes a C2PA manifest from the raw bytes of a JPEG, PNG or WebP, before anything is decoded. Every size is bounded, the XML parser accepts no DTD
 * and no external entity, and a broken file or packet gives what could be read, never an exception.
 */
public final class AiProvenanceReader {

    /** Larger packets (standard, extended or inflated) are not read. */
    static final int MAX_XMP_BYTES = 1024 * 1024;
    private static final int MAX_SUBJECTS = 200;
    private static final int MAX_SUBJECT_CHARS = 256;

    private static final byte[] XMP_HEADER = ascii("http://ns.adobe.com/xap/1.0/\0");
    private static final byte[] EXTENDED_HEADER = ascii("http://ns.adobe.com/xmp/extension/\0");
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
    private static final String PNG_XMP_KEYWORD = "XML:com.adobe.xmp";
    private static final String DC = "http://purl.org/dc/elements/1.1/";
    private static final String IPTC_EXT = "http://iptc.org/std/Iptc4xmpExt/2008-02-29/";

    private AiProvenanceReader() {
    }

    public static AiProvenance read(byte[] bytes) {
        if (bytes == null) {
            return AiProvenance.NONE;
        }
        Found found = new Found();
        try {
            if (bytes.length > 3 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8) {
                jpeg(bytes, found);
            } else if (startsWith(bytes, 0, PNG_SIGNATURE)) {
                png(bytes, found);
            } else if (bytes.length > 12 && is(bytes, 0, "RIFF") && is(bytes, 8, "WEBP")) {
                webp(bytes, found);
            }
        } catch (RuntimeException e) {
            // a truncated or lying container: keep what was read before it broke
        }
        Set<String> subjects = new LinkedHashSet<>();
        String[] sourceType = {null};
        for (byte[] packet : found.packets) {
            parse(packet, subjects, sourceType);
        }
        return new AiProvenance(new ArrayList<>(subjects), sourceType[0], found.c2pa);
    }

    private static final class Found {
        private final List<byte[]> packets = new ArrayList<>();
        private boolean c2pa;
    }

    private static void jpeg(byte[] b, Found found) {
        TreeMap<Integer, byte[]> extended = new TreeMap<>();
        int extendedSize = 0;
        int at = 2;
        while (at + 4 <= b.length && (b[at] & 0xff) == 0xff) {
            int marker = b[at + 1] & 0xff;
            if (marker == 0xff) {
                at++;
                continue;
            }
            if (marker == 0x01 || (marker >= 0xd0 && marker <= 0xd8)) {
                at += 2;
                continue;
            }
            if (marker == 0xda || marker == 0xd9) {
                break;
            }
            int length = (b[at + 2] & 0xff) << 8 | (b[at + 3] & 0xff);
            int from = at + 4;
            int to = at + 2 + length;
            if (length < 2 || to > b.length) {
                break;
            }
            if (marker == 0xe1 && startsWith(b, from, XMP_HEADER)) {
                add(found, Arrays.copyOfRange(b, from + XMP_HEADER.length, to));
            } else if (marker == 0xe1 && startsWith(b, from, EXTENDED_HEADER)) {
                // header, 32 characters of GUID, full length (4), offset of this portion (4), then the portion
                int head = from + EXTENDED_HEADER.length + 32;
                if (head + 8 <= to) {
                    int offset = (int) u32(b, head + 4);
                    extendedSize += to - head - 8;
                    if (offset >= 0 && extendedSize <= MAX_XMP_BYTES) {
                        extended.put(offset, Arrays.copyOfRange(b, head + 8, to));
                    }
                }
            } else if (marker == 0xeb && contains(b, from, Math.min(to, from + 128), "c2pa")) {
                found.c2pa = true;
            }
            at = to;
        }
        if (!extended.isEmpty()) {
            ByteArrayOutputStream joined = new ByteArrayOutputStream();
            extended.values().forEach(portion -> joined.write(portion, 0, portion.length));
            add(found, joined.toByteArray());
        }
    }

    private static void png(byte[] b, Found found) {
        int at = PNG_SIGNATURE.length;
        while (at + 12 <= b.length) {
            long length = u32(b, at);
            if (length > b.length - at - 12) {
                break;
            }
            int from = at + 8;
            int to = from + (int) length;
            if (is(b, at + 4, "caBX")) {
                found.c2pa = true;
            } else if (is(b, at + 4, "iTXt")) {
                internationalText(b, from, to, found);
            } else if (is(b, at + 4, "IEND")) {
                break;
            }
            at = to + 4;
        }
    }

    /** keyword, NUL, compression flag, method, language, NUL, translated keyword, NUL, text. */
    private static void internationalText(byte[] b, int from, int to, Found found) {
        int end = indexOfNul(b, from, to);
        if (end < 0 || end + 3 > to || !new String(b, from, end - from, StandardCharsets.ISO_8859_1).equals(PNG_XMP_KEYWORD)) {
            return;
        }
        boolean compressed = b[end + 1] != 0;
        int language = indexOfNul(b, end + 3, to);
        int translated = language < 0 ? -1 : indexOfNul(b, language + 1, to);
        if (translated < 0) {
            return;
        }
        byte[] text = Arrays.copyOfRange(b, translated + 1, to);
        add(found, compressed ? inflate(text) : text);
    }

    private static void webp(byte[] b, Found found) {
        int at = 12;
        while (at + 8 <= b.length) {
            long length = u32le(b, at + 4);
            if (length > b.length - at - 8) {
                break;
            }
            int from = at + 8;
            if (is(b, at, "XMP ")) {
                add(found, Arrays.copyOfRange(b, from, from + (int) length));
            } else if (is(b, at, "C2PA")) {
                found.c2pa = true;
            }
            at = from + (int) length + (int) (length & 1);
        }
    }

    private static void add(Found found, byte[] packet) {
        if (packet != null && packet.length > 0 && packet.length <= MAX_XMP_BYTES) {
            found.packets.add(packet);
        }
    }

    private static byte[] inflate(byte[] compressed) {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(compressed);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            while (!inflater.finished()) {
                int n = inflater.inflate(buffer);
                if (n == 0 || out.size() + n > MAX_XMP_BYTES) {
                    return null;
                }
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        } catch (java.util.zip.DataFormatException e) {
            return null;
        } finally {
            inflater.end();
        }
    }

    private static void parse(byte[] packet, Set<String> subjects, String[] sourceType) {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        try {
            XMLStreamReader xml = factory.createXMLStreamReader(new ByteArrayInputStream(packet));
            int depth = 0;
            int subjectDepth = 0;
            int sourceDepth = 0;
            StringBuilder text = new StringBuilder();
            while (xml.hasNext()) {
                int event = xml.next();
                if (event == XMLStreamConstants.DTD) {
                    return;
                }
                if (event == XMLStreamConstants.START_ELEMENT) {
                    depth++;
                    text.setLength(0);
                    String space = xml.getNamespaceURI();
                    if (DC.equals(space) && xml.getLocalName().equals("subject")) {
                        subjectDepth = depth;
                    } else if (IPTC_EXT.equals(space) && xml.getLocalName().equals("DigitalSourceType")) {
                        sourceDepth = depth;
                        keep(sourceType, xml.getAttributeValue("http://www.w3.org/1999/02/22-rdf-syntax-ns#", "resource"));
                    }
                    // the short RDF form: an attribute of rdf:Description
                    keep(sourceType, xml.getAttributeValue(IPTC_EXT, "DigitalSourceType"));
                } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
                    if ((subjectDepth > 0 || sourceDepth > 0) && text.length() <= MAX_SUBJECT_CHARS) {
                        text.append(xml.getText());
                    }
                } else if (event == XMLStreamConstants.END_ELEMENT) {
                    String value = text.toString().strip();
                    // a keyword is an rdf:li inside dc:subject, or the text of dc:subject itself
                    boolean item = subjectDepth > 0 && (xml.getLocalName().equals("li") || depth == subjectDepth);
                    if (item && !value.isEmpty() && value.length() <= MAX_SUBJECT_CHARS && subjects.size() < MAX_SUBJECTS) {
                        subjects.add(value);
                    }
                    if (sourceDepth > 0) {
                        keep(sourceType, value);
                    }
                    text.setLength(0);
                    if (depth == subjectDepth) {
                        subjectDepth = 0;
                    }
                    if (depth == sourceDepth) {
                        sourceDepth = 0;
                    }
                    depth--;
                }
            }
        } catch (XMLStreamException | RuntimeException e) {
            // malformed XMP: what was read before the fault stays
        }
    }

    private static void keep(String[] sourceType, String value) {
        if (sourceType[0] != null || value == null || value.isBlank()) {
            return;
        }
        String trimmed = value.strip();
        String last = trimmed.substring(trimmed.lastIndexOf('/') + 1);
        if (!last.isEmpty() && last.length() <= 64 && last.chars().allMatch(Character::isLetterOrDigit)) {
            sourceType[0] = last;
        }
    }

    private static int indexOfNul(byte[] b, int from, int to) {
        for (int i = from; i < to; i++) {
            if (b[i] == 0) {
                return i;
            }
        }
        return -1;
    }

    private static boolean startsWith(byte[] b, int at, byte[] prefix) {
        return at + prefix.length <= b.length && Arrays.equals(b, at, at + prefix.length, prefix, 0, prefix.length);
    }

    private static boolean is(byte[] b, int at, String tag) {
        return startsWith(b, at, ascii(tag));
    }

    private static boolean contains(byte[] b, int from, int to, String tag) {
        for (int i = from; i + tag.length() <= to; i++) {
            if (is(b, i, tag)) {
                return true;
            }
        }
        return false;
    }

    private static long u32(byte[] b, int at) {
        return (b[at] & 0xffL) << 24 | (b[at + 1] & 0xffL) << 16 | (b[at + 2] & 0xffL) << 8 | (b[at + 3] & 0xffL);
    }

    private static long u32le(byte[] b, int at) {
        return (b[at] & 0xffL) | (b[at + 1] & 0xffL) << 8 | (b[at + 2] & 0xffL) << 16 | (b[at + 3] & 0xffL) << 24;
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }
}
