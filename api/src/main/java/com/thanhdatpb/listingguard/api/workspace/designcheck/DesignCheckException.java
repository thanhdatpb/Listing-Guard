package com.thanhdatpb.listingguard.api.workspace.designcheck;

/** Why a design check did nothing (ADR-111); {@link #reason()} names it, the screen says it in the person's words. Nothing of a picture or a text is in it. */
public final class DesignCheckException extends RuntimeException {

    public enum Reason {
        /** the check, its project or the listing is not one the person sees */
        NOT_FOUND,
        /** the person sees it and may not do this */
        FORBIDDEN,
        /** no file, or an empty one */
        EMPTY,
        /** larger than a picture may be */
        TOO_LARGE,
        /** not a PNG or a JPEG that can be read, or too many pixels */
        NOT_A_PICTURE,
        /** too many pictures are being kept at this moment */
        BUSY,
        NAME_MISSING,
        NAME_TOO_LONG,
        TEXT_TOO_LONG,
        /** the project is switched off: nothing new is made in it */
        PROJECT_OFF,
        /** the listing is not in the project of the design */
        OTHER_PROJECT,
        /** the listing already has as many pictures as it may */
        LISTING_FULL,
        /** the picture was read in full, or is waiting to be read: there is nothing to read again */
        NOTHING_TO_READ
    }

    private final Reason reason;

    public DesignCheckException(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
