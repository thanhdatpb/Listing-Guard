package com.thanhdatpb.listingguard.api.workspace.asset;

import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/** The types of the image store of the listings (ADR-081 §1.4). */
public final class AssetModels {

    private AssetModels() {
    }

    /** What the image is for: the product photo or mockup, or the artwork it is printed from. */
    public enum Kind {
        MOCKUP, DESIGN
    }

    /** One image of a listing. Holds no file name (none is kept) and no bytes. */
    public record Asset(UUID id, UUID clientId, UUID listingId, Kind kind, String storage, String objectKey, String sha256, String mime, long bytes,
                        int width, int height, int position, String ocrStatus, UUID createdBy, Instant createdAt) {
    }

    /** What the check of an upload found: the type by content, the size in pixels and the hash of the bytes. */
    public record Inspected(String mime, int width, int height, String sha256, long bytes) {
    }

    /** Why an upload or a read is refused. {@code key()} is the end of the message key {@code workspace.asset.error.<key>}. */
    public enum Problem {
        EMPTY(HttpStatus.UNPROCESSABLE_ENTITY, "empty"),
        TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE, "too-large"),
        UNSUPPORTED(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported"),
        CORRUPT(HttpStatus.UNPROCESSABLE_ENTITY, "corrupt"),
        TOO_MANY_PIXELS(HttpStatus.UNPROCESSABLE_ENTITY, "too-many-pixels"),
        LIMIT_REACHED(HttpStatus.CONFLICT, "limit-reached"),
        BUSY(HttpStatus.SERVICE_UNAVAILABLE, "busy"),
        STORE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "store-failed");

        private final HttpStatus status;
        private final String key;

        Problem(HttpStatus status, String key) {
            this.status = status;
            this.key = key;
        }

        public HttpStatus status() {
            return status;
        }

        public String key() {
            return key;
        }
    }

    /** A refusal with a reason; the message holds no name and no byte of what was sent. */
    public static final class AssetException extends RuntimeException {
        private final Problem problem;

        public AssetException(Problem problem) {
            super(problem.key(), null, false, false);
            this.problem = problem;
        }

        public Problem problem() {
            return problem;
        }
    }
}
