package com.thanhdatpb.listingguard.api.app.web;

/** The content security policy of every page that the bundle of {@code /app} draws. */
public final class AppWebPolicy {

    public static final String VALUE = "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data: blob:; "
            + "connect-src 'self'; font-src 'self'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'; object-src 'none'";

    /** The address of the page that draws the preview of a listing inside a page of the app (ADR-121). */
    public static final String FRAME_PATH = "/app/preview-frame";

    /** The policy of {@link #FRAME_PATH}: the same, except that a page of the application itself may hold it in a frame. */
    public static final String FRAME_VALUE = VALUE.replace("frame-ancestors 'none'", "frame-ancestors 'self'");

    private AppWebPolicy() {
    }
}
