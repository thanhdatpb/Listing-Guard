package com.thanhdatpb.listingguard.api.app.uspto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/** The view models of "Kiểm tra trạng thái USPTO" (ADR-113), the same on the trademark screen, on the findings of a listing and on a design check. */
public final class UsptoCheckView {

    private UsptoCheckView() {
    }

    /**
     * What is known at the USPTO of the filing a finding names. {@code status} is always a sentence: what the last answer said, or that nobody checked again;
     * {@code detail} gives the words of the USPTO, the date of the status and when it was checked. {@code note} says that a check is under way, or how the last
     * one ended when it brought no status. With {@code pending} the screen reads itself again and its button waits. None of it is a level.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "UsptoCheck")
    public record Check(String serial, String status, @Schema(nullable = true) String detail, @Schema(nullable = true) String note, boolean pending) {
    }

    /** The serial number of the finding a person asks about. */
    @Schema(name = "UsptoCheckRequest")
    public record Request(String serial) {
    }

    /**
     * What asking came to, said in {@code notice}: {@code QUEUED}, {@code PENDING} (asked already), {@code FRESH} (answered lately, nobody is asked),
     * {@code LIMITED} (too many in an hour) or {@code PAUSED} (the USPTO takes no call for now).
     */
    @Schema(name = "UsptoCheckAnswer")
    public record Answer(String outcome, String notice) {
    }
}
