package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.app.Coded;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * The view model of the printed design of a listing (ADR-107): what was typed, what the last approval held, what changed since, and whether a person has
 * confirmed the design as it is now. It says nothing about trademark risk. The pictures themselves and the text read from them come from the pictures of
 * the listing ({@code /app-api/listings/{id}/images}), with the same rights.
 */
public final class DesignView {

    private DesignView() {
    }

    /**
     * {@code rows} are the listings reviewed together (one, or a family) and {@code selected} the one the rest is about. {@code required} says the project
     * asks for a human confirmation before approval and export.
     */
    @Schema(name = "Design")
    public record Design(boolean required, List<Row> rows, Detail selected) {
    }

    /** A listing of the unit with its design state. */
    @Schema(name = "DesignRow")
    public record Row(String id, String sku, Coded state) {
    }

    /**
     * {@code text} is null when none was typed; {@code noText} is the statement that there is none. {@code previousKnown} is false when the approved version
     * is no longer kept, and {@code previousText} then says nothing. {@code identity} is what a confirmation is of; {@code whyNot} says why the person cannot
     * confirm, when they cannot. {@code textConfirmed} says who typed the text and confirmed it as all there is on the picture (ADR-128): that is no confirmation
     * of the design.
     */
    @Schema(name = "DesignDetail")
    public record Detail(String id, String sku, Coded textState, Coded state, @Schema(nullable = true) String text,
                         @Schema(nullable = true) String textConfirmed, boolean noText,
                         boolean approved, @Schema(nullable = true) String approvedAt, boolean previousKnown,
                         @Schema(nullable = true) String previousText, List<Line> diff, Pictures pictures, List<Coded> warnings,
                         boolean canDeclare, boolean canConfirm, boolean canRevoke, @Schema(nullable = true) String whyNot, String identity,
                         List<Decision> history) {
    }

    /** A line of the text: {@code kind} is SAME, ADDED or REMOVED against the approved text. */
    @Schema(name = "DesignLine")
    public record Line(String kind, String text) {
    }

    /**
     * The live pictures and what happened to them. {@code addedSinceApproval} and {@code addedSinceReview} are ids of live pictures; the removed ones are
     * only counted: a removed picture is not served.
     */
    @Schema(name = "DesignPictures")
    public record Pictures(int count, List<String> addedSinceApproval, int removedSinceApproval, List<String> addedSinceReview, int removedSinceReview) {
    }

    /** A confirmation or its taking back, kept as it was made. */
    @Schema(name = "DesignDecision")
    public record Decision(Coded outcome, String by, String at, @Schema(nullable = true) String text, boolean noText, int pictures) {
    }

    /** {@code DONE} or {@code REJECTED}, and {@code notice} says it in words. */
    @Schema(name = "DesignAnswer")
    public record Answer(String outcome, String notice) {
    }
}
