package com.thanhdatpb.listingguard.image.sidecar;

/** A call to the AI sidecar gave no usable answer. The message holds no part of what was sent or received. */
public final class SidecarUnavailableException extends RuntimeException {

    public enum Reason {
        UNREACHABLE,
        TIMEOUT,
        /** HTTP 503: loading its models, or working on another request. */
        BUSY,
        /** The sidecar refused the input (HTTP 400, 413, 415 or 422). */
        REFUSED,
        /** Any other status, or a body that is not the expected one. */
        BAD_ANSWER
    }

    private final Reason reason;

    public SidecarUnavailableException(Reason reason) {
        super("The AI sidecar gave no usable answer: " + reason);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
