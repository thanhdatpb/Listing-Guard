package com.thanhdatpb.listingguard.image.look;

import java.util.List;

/**
 * The outcome of looking for the listed objects in one picture (ADR-112). Only {@link Status#DONE} says anything about the picture: every other status means it
 * was not looked at.
 *
 * @param model the engine's pinned model identifier; empty when the picture was not looked at
 * @param found the best score of every object of the list, whether or not it reaches its threshold
 */
public record LookReading(Status status, String model, List<Found> found) {

    public enum Status {
        DONE,
        /** Not a JPEG or PNG within the limits. */
        REFUSED,
        NOT_ENABLED,
        NOT_READY
    }

    /** How sure the model is (0 to 1) and the part of the picture where it scored highest, in pixels. */
    public record Found(String code, double score, int left, int top, int right, int bottom) {
    }

    public LookReading {
        found = List.copyOf(found);
    }

    public static LookReading without(Status status) {
        return new LookReading(status, "", List.of());
    }
}
