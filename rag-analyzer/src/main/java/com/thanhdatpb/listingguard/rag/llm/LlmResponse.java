package com.thanhdatpb.listingguard.rag.llm;

import java.math.BigDecimal;

/**
 * @param text            the model's answer, unparsed
 * @param inputTokens     tokens the vendor counted for the request
 * @param outputTokens    tokens the vendor counted for the answer
 * @param reportedCost    optional provider-reported amount in its documented units, without inference or conversion
 * @param usageKnown      both token counters were present and valid
 * @param finishReason    why the model stopped, as the vendor reports it (for example {@code stop})
 * @param reasoningTokens tokens the vendor says the model spent reasoning; null when it does not say
 * @param servedModel     the model the vendor says answered; null when it does not say or the caller did not keep it
 */
public record LlmResponse(String text, int inputTokens, int outputTokens, String finishReason, BigDecimal reportedCost,
                          boolean usageKnown, Integer reasoningTokens, String servedModel) {

    public LlmResponse(String text, int inputTokens, int outputTokens, String finishReason, BigDecimal reportedCost,
                       boolean usageKnown, Integer reasoningTokens) {
        this(text, inputTokens, outputTokens, finishReason, reportedCost, usageKnown, reasoningTokens, null);
    }

    public LlmResponse(String text, int inputTokens, int outputTokens, String finishReason, BigDecimal reportedCost,
                       boolean usageKnown) {
        this(text, inputTokens, outputTokens, finishReason, reportedCost, usageKnown, null);
    }

    /** The same answer with the model the vendor says served it. */
    public LlmResponse servedBy(String model) {
        return new LlmResponse(text, inputTokens, outputTokens, finishReason, reportedCost, usageKnown, reasoningTokens, model);
    }

    public LlmResponse(String text, int inputTokens, int outputTokens, String finishReason, BigDecimal reportedCost) {
        this(text, inputTokens, outputTokens, finishReason, reportedCost, true);
    }

    public LlmResponse(String text, int inputTokens, int outputTokens, String finishReason) {
        this(text, inputTokens, outputTokens, finishReason, null);
    }

    public LlmResponse {
        if (text == null) {
            throw new IllegalArgumentException("text is required");
        }
    }
}
