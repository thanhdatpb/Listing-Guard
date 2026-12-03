package com.thanhdatpb.listingguard.image.ocr;

import java.util.List;

/**
 * The outcome of reading the text of one picture. Only {@link Status#DONE} and {@link Status#EMPTY} mean the picture was
 * read; every other status says nothing about what is on it.
 *
 * @param model     the engine's pinned model identifier; empty when the picture was not read
 * @param truncated the engine found more lines than it returns
 */
public record OcrReading(Status status, String model, List<Line> lines, boolean truncated) {

    public enum Status {
        DONE,
        /** Read, and no text found. Not the same as "the picture has no text". */
        EMPTY,
        /** Not a JPEG or PNG within the limits. */
        REFUSED,
        NOT_ENABLED,
        NOT_READY
    }

    /** One line as the engine saw it; the box is in pixels of the picture. */
    public record Line(String text, double confidence, int left, int top, int right, int bottom) {
        /** Without the text, so that logging a reading cannot write what is on a seller's design. */
        @Override
        public String toString() {
            return "Line[confidence=" + confidence + ", box=" + left + "," + top + "," + right + "," + bottom + "]";
        }
    }

    public OcrReading {
        lines = List.copyOf(lines);
    }

    static OcrReading without(Status status) {
        return new OcrReading(status, "", List.of(), false);
    }
}
