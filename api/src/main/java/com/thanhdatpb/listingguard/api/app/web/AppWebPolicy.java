package com.thanhdatpb.listingguard.api.app.web;

/** The content security policy of every page that the bundle of {@code /app} draws. */
public final class AppWebPolicy {

    public static final String VALUE = "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data: blob:; "
            + "connect-src 'self'; font-src 'self'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'; object-src 'none'";

    private AppWebPolicy() {
    }
}
