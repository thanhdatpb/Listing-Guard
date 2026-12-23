package com.thanhdatpb.listingguard.image.look;

/**
 * The image vector of one logo (ADR-118), of length one. Vectors are compared only when they come from the same {@code model}.
 *
 * @param model the engine's pinned model identifier; empty when there is no vector
 */
public record LogoVector(LookReading.Status status, String model, float[] vector) {

    public static LogoVector without(LookReading.Status status) {
        return new LogoVector(status, "", new float[0]);
    }
}
