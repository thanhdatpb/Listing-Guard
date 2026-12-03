package com.thanhdatpb.listingguard.image.ocr;

import com.thanhdatpb.listingguard.image.sidecar.SidecarState;

/** Reads the text on a design or mock-up picture (ADR-081, ADR-082). Neither method throws because a sidecar is missing. */
public interface OcrReader {

    SidecarState state();

    /** @param image the bytes of one JPEG or PNG */
    OcrReading read(byte[] image);

    /** The reader of an installation without a sidecar. */
    static OcrReader disabled() {
        return new OcrReader() {
            @Override
            public SidecarState state() {
                return SidecarState.NOT_ENABLED;
            }

            @Override
            public OcrReading read(byte[] image) {
                return OcrReading.without(OcrReading.Status.NOT_ENABLED);
            }
        };
    }
}
