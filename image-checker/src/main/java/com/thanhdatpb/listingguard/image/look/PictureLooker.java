package com.thanhdatpb.listingguard.image.look;

import com.thanhdatpb.listingguard.image.sidecar.SidecarState;

/** Looks for the objects of the list in a design or mock-up picture (ADR-112). Neither method throws because a sidecar is missing. */
public interface PictureLooker {

    SidecarState state();

    /** @param image the bytes of one JPEG or PNG */
    LookReading look(byte[] image);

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
