package com.thanhdatpb.listingguard.api.app.api;

/** The envelope of every answer of {@code /app-api} (ADR-080 §1.2.3). */
public record AppResponse<T>(T data, Meta meta) {

    /** {@code generatedAt} is ISO-8601 with the offset of the console's zone. */
    public record Meta(String requestId, String locale, String timeZone, String zoneLabel, String generatedAt) {
    }
}
