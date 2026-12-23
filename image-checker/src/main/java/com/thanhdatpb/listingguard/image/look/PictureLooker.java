package com.thanhdatpb.listingguard.image.look;

import com.thanhdatpb.listingguard.image.sidecar.SidecarState;

/** Looks for the objects of the list in a design or mock-up picture (ADR-112). Neither method throws because a sidecar is missing. */
public interface PictureLooker {

    SidecarState state();

    /** @param image the bytes of one JPEG or PNG */
    LookReading look(byte[] image);

    /** As {@link #look}, with the image vector of every part of the picture, for the gallery of logos (ADR-118). */
    default LookReading lookWithVectors(byte[] image) {
        return look(image);
    }

    /** The image vector of one logo, without the empty paper around it (ADR-118). */
    default LogoVector logo(byte[] image) {
        return LogoVector.without(LookReading.Status.NOT_ENABLED);
    }

    /** The looker of an installation without a sidecar. */
    static PictureLooker disabled() {
        return new PictureLooker() {
            @Override
            public SidecarState state() {
                return SidecarState.NOT_ENABLED;
            }

            @Override
            public LookReading look(byte[] image) {
                return LookReading.without(LookReading.Status.NOT_ENABLED);
            }
        };
    }
}
