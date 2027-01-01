package com.thanhdatpb.listingguard.rag.llm;

import java.time.Duration;

/** The model call failed or returned something unusable. Messages never carry keys or listing text. */
public class LlmException extends RuntimeException {

    public enum Kind {
        TIMEOUT,
        RATE_LIMIT,
        BAD_STATUS,
        INVALID_OUTPUT,
        REFUSED,
        /** The answer hit {@code maxOutputTokens}, so the JSON is incomplete. */
        TRUNCATED
    }

    private final Kind kind;
    private final int status;
    private final transient Duration retryAfter;

    public LlmException(Kind kind, String message) {
        this(kind, message, 0, null);
    }

    public LlmException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
        this.status = 0;
        this.retryAfter = null;
    }

    /**
     * @param status     the HTTP status behind the failure, or 0
     * @param retryAfter how long not to ask this provider again, or null for the default of the kind
     */
    public LlmException(Kind kind, String message, int status, Duration retryAfter) {
        super(message);
        this.kind = kind;
        this.status = status;
        this.retryAfter = retryAfter;
    }

    public Kind kind() {
        return kind;
    }

    public int status() {
        return status;
    }

    public Duration retryAfter() {
        return retryAfter;
    }

    /** The account, not one model, was refused: credentials, credit or quota. Every route of the account waits. */
    public boolean accountWide() {
        return status == 401 || status == 402 || status == 403 || status == 429;
    }
}
