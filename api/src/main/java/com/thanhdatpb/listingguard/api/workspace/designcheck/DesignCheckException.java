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
        NOTHING_TO_READ,
        /** a newer version of the design is there (ADR-124) */
        NOT_NEWEST,
        /** the design is with a seller: it is taken back first */
        WITH_SELLER,
        /** the seller gave this version back: a new one is sent, not the same again */
        GIVEN_BACK,
        /** the design was checked or read again since the person looked at it */
        CHANGED,
        /** nobody was chosen, or not a seller of the project */
        NO_SELLER,
        /** a listing uses the design, so it is not taken back */
        IN_USE,
        /** what the seller has now needs fixing: it is given back, not used */
        NEEDS_FIXING,
        /** a reason or a note without words, or a too long one */
        NOTE_MISSING,
        NOTE_TOO_LONG,
        /** the machine has read the whole picture: there is nothing a person has to vouch for */
        NOTHING_TO_CONFIRM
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
