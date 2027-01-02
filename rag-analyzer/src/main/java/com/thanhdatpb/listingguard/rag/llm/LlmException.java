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

    /**
     * What an answer that was refused still reported about itself: counts and a code, never text. A count the vendor did not report
     * as a non-negative number is null.
     *
     * @param anomaly what was wrong with the report or the answer, for example {@code OUTPUT_OVER_LIMIT}; null when nothing was
     */
    public record Usage(Integer inputTokens, Integer outputTokens, Integer reasoningTokens, String anomaly) {
    }

    private final Kind kind;
    private final int status;
    private final transient Duration retryAfter;
    private final transient Usage usage;

    public LlmException(Kind kind, String message) {
        this(kind, message, 0, null);
    }

    public LlmException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
        this.status = 0;
        this.retryAfter = null;
        this.usage = null;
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
        this.usage = null;
    }

    /** An answer that arrived and was refused, with what it reported. */
    public LlmException(Kind kind, String message, Usage usage) {
        super(message);
        this.kind = kind;
        this.status = 0;
        this.retryAfter = null;
        this.usage = usage;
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

    /** Null when no answer arrived or it reported nothing. */
    public Usage usage() {
        return usage;
    }

    /** The account, not one model, was refused: credentials, credit or quota. Every route of the account waits. */
    public boolean accountWide() {
        return status == 401 || status == 402 || status == 403 || status == 429;
    }
}
