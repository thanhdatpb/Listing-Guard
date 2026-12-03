package com.thanhdatpb.listingguard.api.workspace.asset;

/**
 * The RIFF container of a WebP file, checked to its last byte without decoding the pixels (the JDK has no WebP reader). It accepts a still image in the three
 * forms of the format, lossy ({@code VP8 }), lossless ({@code VP8L}) and extended ({@code VP8X} with a still image chunk), reads the width and the height
 * from the bitstream header and refuses an animation, a size that does not match the file, a chunk that runs past the end and trailing bytes.
 */
final class WebpContainer {

    private WebpContainer() {
    }

    /** {width, height}, or null when the bytes are not a well-formed still WebP. */
    static int[] size(byte[] b) {
        if (b.length < 20 || le32(b, 4) + 8L != b.length) {
            return null;
        }
        int[] size = null;
        boolean image = false;
        int at = 12;
        boolean first = true;
        while (at < b.length) {
            if (b.length - at < 8) {
                return null;
            }
            String id = new String(b, at, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
            long length = le32(b, at + 4);
            long end = at + 8 + length;
            if (end > b.length || (length % 2 == 1 && end + 1 > b.length)) {
                return null;
            }
            int data = at + 8;
            int[] found = null;
            switch (id) {
                case "VP8 " -> found = lossy(b, data, (int) length);
                case "VP8L" -> found = lossless(b, data, (int) length);
                case "VP8X" -> {
                    if (!first || length != 10 || (b[data] & 0x02) != 0) {
                        return null;
                    }
                    size = new int[] {le24(b, data + 4) + 1, le24(b, data + 7) + 1};
                }
                case "ANMF", "ANIM" -> {
                    return null;
                }
                default -> {
                    if (first) {
                        return null;
                    }
                }
            }
            if (id.equals("VP8 ") || id.equals("VP8L")) {
                if (found == null || image) {
                    return null;
                }
                image = true;
                if (size == null) {
                    size = found;
                } else if (size[0] != found[0] || size[1] != found[1]) {
                    return null;
                }
            }
            first = false;
            at = (int) (end + (length % 2));
        }
        return image && at == b.length ? size : null;
    }

    private static int[] lossy(byte[] b, int at, int length) {
        if (length < 10 || (b[at] & 1) != 0 || (b[at + 3] & 0xFF) != 0x9D || (b[at + 4] & 0xFF) != 0x01 || (b[at + 5] & 0xFF) != 0x2A) {
            return null;
        }
        int width = le16(b, at + 6) & 0x3FFF;
        int height = le16(b, at + 8) & 0x3FFF;
        return width < 1 || height < 1 ? null : new int[] {width, height};
    }

    private static int[] lossless(byte[] b, int at, int length) {
        if (length < 5 || (b[at] & 0xFF) != 0x2F) {
            return null;
        }
        long bits = le32(b, at + 1);
        return new int[] {(int) (bits & 0x3FFF) + 1, (int) ((bits >> 14) & 0x3FFF) + 1};
    }

    private static int le16(byte[] b, int at) {
        return (b[at] & 0xFF) | (b[at + 1] & 0xFF) << 8;
    }

    private static int le24(byte[] b, int at) {
        return le16(b, at) | (b[at + 2] & 0xFF) << 16;
    }

    private static long le32(byte[] b, int at) {
        return (le24(b, at) | (long) (b[at + 3] & 0xFF) << 24) & 0xFFFFFFFFL;
    }
}
